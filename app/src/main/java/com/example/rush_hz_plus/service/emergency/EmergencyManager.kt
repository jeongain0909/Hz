package com.example.rush_hz_plus.service.emergency

import android.content.Context
import com.example.rush_hz_plus.data.repository.DetectionRepositoryInterface
import com.example.rush_hz_plus.domain.entity.DetectionResult
import com.example.rush_hz_plus.domain.usecase.LocationProvider
import com.example.rush_hz_plus.domain.usecase.UserIdProvider
import com.example.rush_hz_plus.service.alert.AlertManager
import com.example.rush_hz_plus.service.alert.TTSManager
import com.example.rush_hz_plus.service.system.ForegroundServiceManager
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ktx.getValue
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EmergencyManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: DatabaseReference,
    private val contactManager: EmergencyContactManager,
    private val smsHelper: SMSHelper,
    private val locationProvider: LocationProvider,
    private val userIdProvider: UserIdProvider,
    private val alertManager: AlertManager,
    private val foregroundServiceManager: ForegroundServiceManager,
    private val ttsManager: TTSManager,
    private val appScope: CoroutineScope,
    private val detectionRepository: DetectionRepositoryInterface
) {

    companion object {
        private const val TAG = "EmergencyManager"
        private const val EMERGENCY_TIMEOUT = 5000L
        private const val L3_COOLDOWN_MS = 10_000L
    }

    private val cooldownMutex = Mutex()
    private var lastEmergencyTime = 0L

    /**
     * 긴급(L3) 알림 트리거
     * 1️⃣ Firebase에서 커스텀 구조요청 메시지 불러옴
     * 2️⃣ 커스텀 메시지 → 시스템 메시지 순으로 재생
     * 3️⃣ FullScreenAlarmActivity 및 보호자 알림 실행
     */
    suspend fun triggerEmergency(detectionResult: DetectionResult) {
        val now = System.currentTimeMillis()
        cooldownMutex.withLock {
            if (now - lastEmergencyTime < L3_COOLDOWN_MS) {
                Timber.w("⚠️ L3 중복 감지 — ${L3_COOLDOWN_MS}ms 내 재호출 무시")
                return
            }
            lastEmergencyTime = now
        }

        val userId = userIdProvider.getCurrentUserId()
        if (userId == "알 수 없는 사용자") {
            Timber.w("익명 사용자 — 긴급 알림 생략")
            return
        }

        val score = detectionResult.hazardScore
        if (!score.isL3()) return

        val nickname = getUserNickname(userId)
        val systemMessage = "${nickname}님, ${detectionResult.soundLabel} 소리가 감지되었습니다. 즉시 주변을 확인하세요."

        // 1️⃣ 커스텀 메시지 Firebase에서 비동기로 불러오기
        val customMessage = withTimeoutOrNull(2000L) {
            getLatestAutoMessage(userId)
        }

        // 2️⃣ 음성 재생 (커스텀 → 시스템 순)
        appScope.launch {
            try {
                if (!customMessage.isNullOrBlank()) {
                    ttsManager.speakCustomMessage(customMessage)
                    Timber.d("사용자 커스텀 메시지 발화: $customMessage")
                }
                delay(3000L)
                ttsManager.speakCustomMessage(systemMessage)
                Timber.d("시스템 메시지 발화: $systemMessage")
            } catch (e: Exception) {
                Timber.e(e, "긴급 TTS 발화 실패")
            }
        }

        // 3️⃣ FullScreenAlarmActivity 실행
        try {
            foregroundServiceManager.showFullScreenAlarm(systemMessage)
        } catch (e: Exception) {
            Timber.e(e, "FullScreenAlarmActivity 실행 실패")
            alertManager.executeAlert(score, detectionResult.soundLabel) // fallback
        }

        // L3 알림 상태 업데이트
        detectionRepository.updateAlertStatus(
            id = detectionResult.id,
            status = "SHOWN",
            type = "L3",
            timestamp = System.currentTimeMillis(),
            message = "긴급: ${detectionResult.soundLabel} 감지"
        )

        // 4️⃣ 위치 / 보호자 알림
        val location = withTimeoutOrNull(EMERGENCY_TIMEOUT) {
            locationProvider.getLastKnownLocation()
        }

        val guardians = try {
            contactManager.getGuardiansOfCurrentUser()
        } catch (e: Exception) {
            Timber.e(e, "보호자 조회 실패")
            emptyList()
        }

        // 사용자 닉네임은 여기서 한 번만 계산
        val userNickname = getUserNickname(userId)

        guardians.forEach { guardian ->
            val guardianId = guardian.uid ?: guardian.phoneNumber // 고유 식별자

            if (guardian.isAppUser) {
                sendLocalAlertToGuardian(guardian, detectionResult, location, userNickname)
                // 앱 사용자 알림 성공 여부는 현재 로직상 확인 불가 (RTDB 기반), notified = true로 가정
                detectionRepository.updateGuardianNotification(
                    id = detectionResult.id,
                    guardianId = guardianId,
                    notified = true,
                    type = "APP"
                )
            } else {
                // 🔥 SMS 전송 전 권한 확인
                if (smsHelper.hasSmsPermission()) {
                    sendSmsToGuardian(guardian, detectionResult, location, userNickname)
                    // SMS 발송 요청 성공 시 notified = true, type = "SMS"
                    detectionRepository.updateGuardianNotification(
                        id = detectionResult.id,
                        guardianId = guardianId,
                        notified = true, // 발송 요청 성공
                        type = "SMS"
                    )
                } else {
                    // 🔥 권한 없음 - notified = false, type = "SMS_FAILED_PERMISSION"
                    Timber.e("SMS 권한 없음 — DB에 실패로 기록: ${guardian.phoneNumber}")
                    detectionRepository.updateGuardianNotification(
                        id = detectionResult.id,
                        guardianId = guardianId,
                        notified = false, // 실패
                        type = "SMS_FAILED_PERMISSION"
                    )
                }
            }
        }
    }


    /**
     * Firebase에서 사용자의 가장 최근 커스텀 구조요청 메시지를 가져옴
     */
    private suspend fun getLatestAutoMessage(userId: String): String? {
        return try {
            val snapshot = database.child("users").child(userId).child("auto_messages").get().await()
            val messages = snapshot.children.mapNotNull { it.child("content").getValue<String>() }
            if (messages.isNotEmpty()) messages.last() else null
        } catch (e: Exception) {
            Timber.e(e, "커스텀 자동 메시지 불러오기 실패")
            null
        }
    }

    private suspend fun getUserNickname(userId: String): String {
        return try {
            val snapshot = database.child("users").child(userId).child("nickname").get().await()
            snapshot.value?.toString() ?: "사용자"
        } catch (e: Exception) {
            Timber.e(e, "닉네임 조회 실패")
            "사용자"
        }
    }

    // 파라미터로 userNickname 받음 + non-suspending
    private fun sendLocalAlertToGuardian(
        guardian: GuardianInfo,
        detectionResult: DetectionResult,
        location: Pair<Double, Double>?,
        userNickname: String
    ) {
        val guardianUid = guardian.uid ?: return
        val alertId = database.child("guardian_alerts").child(guardianUid).push().key ?: return

        val title = "긴급: ${detectionResult.soundLabel} 감지"
        val body = "${userNickname}님의 위치에서 긴급 상황이 감지되었습니다."

        val alertData = mapOf(
            "timestamp" to ServerValue.TIMESTAMP,
            "userId" to userIdProvider.getCurrentUserId(),
            "userNickname" to userNickname,
            "title" to title,
            "body" to body,
            "soundLabel" to detectionResult.soundLabel,
            "latitude" to (location?.first ?: ""),
            "longitude" to (location?.second ?: ""),
            "status" to "pending"
        )

        database.child("guardian_alerts")
            .child(guardianUid)
            .child(alertId)
            .setValue(alertData)
            .addOnSuccessListener { Timber.d("앱 보호자 알림 저장 완료: ${guardian.phoneNumber}") }
            .addOnFailureListener { e -> Timber.e(e, "앱 보호자 알림 저장 실패") }
    }

    // 파라미터로 userNickname 받음 + non-suspending
    private fun sendSmsToGuardian(
        guardian: GuardianInfo,
        detectionResult: DetectionResult,
        location: Pair<Double, Double>?,
        userNickname: String
    ) {
        val message = buildString {
            append("긴급상황: ${userNickname}님의 위치에서 ${detectionResult.soundLabel} 감지됨.\n")
            if (location != null) append("위도: ${location.first}, 경도: ${location.second}\n")
            append("Rush Hz+ 앱으로 즉시 확인 바랍니다.")
        }

        // 예외 처리는 SMSHelper 내부에서 처리됨
        smsHelper.sendSms(guardian.phoneNumber, message)
        Timber.d("비앱 보호자 SMS 전송 요청: ${guardian.phoneNumber}")
    }
}
