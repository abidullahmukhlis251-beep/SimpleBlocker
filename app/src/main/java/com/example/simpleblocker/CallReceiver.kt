package com.example.simpleblocker

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.telecom.TelecomManager
import android.telephony.TelephonyManager

class CallReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (!BlockerPrefs.isEnabled(context)) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state != TelephonyManager.EXTRA_STATE_RINGING) return

        // در اندروید رویداد اول بدون شماره می‌آید؛ منتظر رویداد دوم که شماره دارد می‌مانیم
        val rawNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: return

        val normalizedIncoming = BlockerPrefs.normalizeNumber(rawNumber)
        val allowedNumbers = BlockerPrefs.getAllowedNormalizedNumbers(context)

        val isAllowed = normalizedIncoming.isNotEmpty() && normalizedIncoming in allowedNumbers
        if (isAllowed) return

        val hasAnswerPermission = context.checkSelfPermission(
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED

        if (hasAnswerPermission) {
            val telecomManager = context.getSystemService(TelecomManager::class.java)
            try {
                telecomManager?.endCall()
            } catch (_: Exception) {
            }
            BlockerPrefs.addBlockedLog(context, rawNumber)
        }
    }
}
