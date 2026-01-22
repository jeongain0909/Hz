// service/emergency/SMSHelper.kt
package com.example.rush_hz_plus.service.emergency

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.rush_hz_plus.core.utils.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SMSHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        private const val TAG = "SMSHelper"
        const val ACTION_SMS_SENT = "com.example.rush_hz_plus.SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.rush_hz_plus.SMS_DELIVERED"
    }

    // 고유 요청 코드 생성기 (동시성 안전)
    private val requestCounter = AtomicInteger(0)

    // 콜백 저장: 요청 코드 → 콜백
    private val sentCallbacks = mutableMapOf<Int, () -> Unit>()
    private val deliveredCallbacks = mutableMapOf<Int, () -> Unit>()

    // 리시버 인스턴스 (단일 수명주기 내 재사용)
    private var sentReceiver: BroadcastReceiver? = null
    private var deliveredReceiver: BroadcastReceiver? = null

    fun sendSms(
        phoneNumber: String,
        message: String,
        onSent: (() -> Unit)? = null,
        onDelivered: (() -> Unit)? = null
    ) {
        if (!hasSmsPermission()) {
            Logger.e(TAG, "SMS 권한 없음. 발송 실패.")
            onSent?.invoke()
            return
        }

        val formattedNumber = formatPhoneNumber(phoneNumber)
        val smsManager = SmsManager.getDefault()

        val requestCode = requestCounter.getAndIncrement()
        val sentIntent = Intent(ACTION_SMS_SENT).putExtra("requestCode", requestCode)
        val deliveredIntent = Intent(ACTION_SMS_DELIVERED).putExtra("requestCode", requestCode)

        val sentPI = PendingIntent.getBroadcast(
            context,
            requestCode,
            sentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deliveredPI = if (onDelivered != null) {
            PendingIntent.getBroadcast(
                context,
                requestCode,
                deliveredIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else null

        // 콜백 저장
        onSent?.let { sentCallbacks[requestCode] = it }
        onDelivered?.let { deliveredCallbacks[requestCode] = it }

        // 리시버 등록 (최초 1회)
        registerReceiversIfNeeded()

        try {
            if (message.length <= 160) {
                smsManager.sendTextMessage(formattedNumber, null, message, sentPI, deliveredPI)
                Logger.d(TAG, "SMS 발송 요청: $formattedNumber (req=$requestCode)")
            } else {
                val parts = smsManager.divideMessage(message)
                val sentIntents = ArrayList<PendingIntent>().apply {
                    repeat(parts.size) { add(sentPI) }
                }
                val deliveryIntents = if (deliveredPI != null) {
                    ArrayList<PendingIntent>().apply {
                        repeat(parts.size) { add(deliveredPI) }
                    }
                } else null

                smsManager.sendMultipartTextMessage(
                    formattedNumber,
                    null,
                    parts,
                    sentIntents,
                    deliveryIntents
                )
                Logger.d(TAG, "긴 SMS 분할 발송: ${parts.size} 부분 (req=$requestCode)")
            }
        } catch (e: Exception) {
            Logger.e(TAG, "SMS 발송 예외", e)
            sentCallbacks.remove(requestCode)?.invoke()
            cleanupCallback(requestCode)
        }
    }

    private fun registerReceiversIfNeeded() {
        if (sentReceiver != null) return // 이미 등록됨

        try {
            sentReceiver = SentReceiver()
            context.registerReceiver(
                sentReceiver!!,
                IntentFilter(ACTION_SMS_SENT),
                Context.RECEIVER_NOT_EXPORTED
            )

            deliveredReceiver = DeliveredReceiver()
            context.registerReceiver(
                deliveredReceiver!!,
                IntentFilter(ACTION_SMS_DELIVERED),
                Context.RECEIVER_NOT_EXPORTED
            )
        } catch (e: Exception) {
            Logger.e(TAG, "Receiver 등록 실패", e)
        }
    }

    private fun cleanupCallback(requestCode: Int) {
        sentCallbacks.remove(requestCode)
        deliveredCallbacks.remove(requestCode)
    }

    private fun unregisterReceivers() {
        sentReceiver?.let { context.unregisterReceiver(it) }
        deliveredReceiver?.let { context.unregisterReceiver(it) }
        sentReceiver = null
        deliveredReceiver = null
        sentCallbacks.clear()
        deliveredCallbacks.clear()
    }

    fun hasSmsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun formatPhoneNumber(phone: String): String {
        val clean = phone.replace(Regex("[^0-9+]"), "")
        if (clean.isEmpty()) throw IllegalArgumentException("Empty phone number")

        return when {
            clean.startsWith("+") -> clean
            clean.startsWith("82") && clean.length >= 11 -> "+$clean"
            clean.startsWith("0") && (clean.length == 10 || clean.length == 11) -> "+82${clean.substring(1)}"
            clean.length >= 9 -> "+82$clean"
            else -> throw IllegalArgumentException("Invalid phone number: $phone")
        }
    }

    private inner class SentReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val requestCode = intent.getIntExtra("requestCode", -1)
            if (requestCode == -1) return

            val callback = sentCallbacks[requestCode]
            when (resultCode) {
                android.app.Activity.RESULT_OK -> {
                    Logger.d(TAG, "SMS 발송 성공 (req=$requestCode)")
                }
                else -> {
                    Logger.e(TAG, "SMS 발송 실패: $resultCode (req=$requestCode)")
                }
            }
            callback?.invoke()
            cleanupCallback(requestCode)
        }
    }

    private inner class DeliveredReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val requestCode = intent.getIntExtra("requestCode", -1)
            if (requestCode == -1) return

            val callback = deliveredCallbacks[requestCode]
            when (resultCode) {
                android.app.Activity.RESULT_OK -> {
                    Logger.d(TAG, "SMS 수신 확인됨 (req=$requestCode)")
                }
                else -> {
                    Logger.w(TAG, "SMS 수신 미확인 (req=$requestCode)")
                }
            }
            callback?.invoke()
            cleanupCallback(requestCode)
        }
    }
}