package com.example.rush_hz_plus.service.emergency

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import com.example.rush_hz_plus.R
import com.example.rush_hz_plus.domain.usecase.UserIdProvider
import com.example.rush_hz_plus.service.system.PermissionManager
import com.example.rush_hz_plus.ui.main.DashboardFragment
import com.example.rush_hz_plus.ui.main.MainActivity
import com.google.firebase.database.*
import dagger.hilt.android.AndroidEntryPoint
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

@AndroidEntryPoint
class GuardianAlertListenerService : Service() {

    @Inject
    lateinit var database: DatabaseReference

    @Inject
    lateinit var userIdProvider: UserIdProvider

    @Inject
    lateinit var permissionManager: PermissionManager

    private var guardianUid: String = ""
    private var guardianAlertsRef: DatabaseReference? = null
    private var childEventListener: ChildEventListener? = null

    private val notificationIdCounter = AtomicInteger(1)

    companion object {
        private const val TAG = "GuardianAlertListener"
        private const val CHANNEL_ID = "guardian_alerts_channel"
        private const val CHANNEL_NAME = "Guardian Alerts"
        private const val FOREGROUND_NOTIFICATION_ID = 1002
    }

    override fun onCreate() {
        super.onCreate()

        // FGS 시작을 위해 알림 채널 생성
        createNotificationChannel()
        // FGS 시작
        startForeground(FOREGROUND_NOTIFICATION_ID, createForegroundNotification())

        guardianUid = userIdProvider.getCurrentUserId()

        if (guardianUid == "anonymous") {
            Timber.w(TAG, "익명 사용자 — GuardianAlertListenerService 중단")
            stopSelf()
            return
        }

        startListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // FGS로 시작됨
        return START_STICKY // 시스템이 강제 종료 후 재시작 시도
    }

    override fun onBind(intent: Intent?): IBinder? = null // bind 필요 없음

    @SuppressLint("ObsoleteSdkInt")
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "보호자용 긴급 알림 채널"
                enableVibration(true)
                enableLights(true)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    /**
     * FGS 시작 시 표시할 알림 생성
     */
    private fun createForegroundNotification(): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java) // 앱으로 돌아가기
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Rush Hz+ 보호자 모드")
            .setContentText("보호자 알림을 수신 대기 중입니다.")
            .setSmallIcon(R.drawable.alarm) // 알림 아이콘 설정
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW) // 사용자 방해 최소화
            .setOngoing(true) // 사용자가 스와이프로 제거 불가
            .build()
    }

    private fun startListening() {
        guardianAlertsRef = database.child("guardian_alerts").child(guardianUid)
        childEventListener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                try {
                    val title = snapshot.child("title").getValue(String::class.java) ?: "긴급 알림"
                    val body = snapshot.child("body").getValue(String::class.java) ?: ""

                    showNotification(title, body)

                    snapshot.ref.child("status").setValue("delivered")
                        .addOnFailureListener { e ->
                            Timber.e(e, "GuardianAlertListener: status 업데이트 실패")
                        }

                } catch (e: Exception) {
                    Timber.e(e, "GuardianAlertListener: 알림 처리 중 오류")
                }
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) {
                Timber.e(error.toException(), "GuardianAlertListener: DB 연결 취소됨")
            }
        }

        guardianAlertsRef?.addChildEventListener(childEventListener!!)
    }

    private fun stopListening() {
        childEventListener?.let { listener ->
            guardianAlertsRef?.removeEventListener(listener)
        }
        childEventListener = null
        guardianAlertsRef = null
    }

    private fun showNotification(title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!permissionManager.hasNotificationPermission(this)) {
                Timber.w(TAG, "알림 권한 없음 — 알림 표시 생략")
                return
            }
        }

        // 알림 클릭 시 DashboardActivity로 이동
        val intent = Intent(this, DashboardFragment::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(R.drawable.alarm)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        val notificationId = notificationIdCounter.getAndIncrement()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        stopListening()
    }
}