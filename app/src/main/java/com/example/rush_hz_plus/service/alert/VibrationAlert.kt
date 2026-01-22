package com.example.rush_hz_plus.service.alert

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.rush_hz_plus.service.system.PermissionManager
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.atomic.AtomicBoolean

@Singleton
class VibrationAlert @Inject constructor(
    @ApplicationContext private val context: Context,
    private val permissionManager: PermissionManager
) {

    companion object {
        private const val TAG = "VibrationAlert"
    }

    // Android 12(S) 이상 대응
    private val vibrator: Vibrator by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    /**
     * 현재 진동이 실행 중인지 상태를 추적
     * - 중복 vibrate() 호출 방지
     */
    private val isVibrating = AtomicBoolean(false)

    /**
     * 패턴별 진동 실행 (중복 방지 및 권한 체크 포함)
     */
    @Synchronized
    fun vibratePattern(pattern: VibrationPattern) {
        if (isVibrating.get()) {
            Timber.tag(TAG).d("이미 진동 중이므로 새 진동 명령을 무시합니다.")
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!permissionManager.hasVibrationCapability(context)) {
                Timber.tag(TAG).w("VIBRATE 권한 없음 — 진동 생략")
                return
            }
        }

        isVibrating.set(true)
        Timber.tag(TAG).i("진동 시작: $pattern")

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = when (pattern) {
                    VibrationPattern.LOW -> VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE)
                    VibrationPattern.MEDIUM -> VibrationEffect.createWaveform(longArrayOf(0, 300, 100, 300), -1)
                    VibrationPattern.HIGH -> VibrationEffect.createWaveform(longArrayOf(0, 200, 50, 200, 50, 200), -1)
                }
                vibrator.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                when (pattern) {
                    VibrationPattern.LOW -> vibrator.vibrate(500)
                    VibrationPattern.MEDIUM -> vibrator.vibrate(longArrayOf(0, 300, 100, 300), -1)
                    VibrationPattern.HIGH -> vibrator.vibrate(longArrayOf(0, 200, 50, 200, 50, 200), -1)
                }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "진동 실행 실패")
            isVibrating.set(false)
        }
    }

    /**
     * 진동 중지 (idempotent)
     */
    @Synchronized
    fun stopVibration() {
        if (!isVibrating.get()) {
            Timber.tag(TAG).d("진동 중이 아니므로 stop 호출을 무시합니다.")
            return
        }

        try {
            vibrator.cancel()
            Timber.tag(TAG).i("진동 중지 완료")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "진동 중지 실패")
        } finally {
            isVibrating.set(false)
        }
    }
}

enum class VibrationPattern {
    LOW, MEDIUM, HIGH
}
