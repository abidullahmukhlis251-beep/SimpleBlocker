package com.example.simpleblocker

import android.telecom.Call
import android.telecom.CallScreeningService

class MyCallBlockerService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            return
        }

        if (!BlockerPrefs.isEnabled(this)) {
            respondToCall(callDetails, CallResponse.Builder().setDisallowCall(false).build())
            return
        }

        val rawNumber = callDetails.handle?.schemeSpecificPart ?: ""
        val normalizedIncoming = BlockerPrefs.normalizeNumber(rawNumber)
        val allowedNumbers = BlockerPrefs.getAllowedNormalizedNumbers(this)

        val isAllowed = normalizedIncoming.isNotEmpty() && normalizedIncoming in allowedNumbers

        val response = CallResponse.Builder()
            .setDisallowCall(!isAllowed)
            .setRejectCall(!isAllowed)
            .setSkipCallLog(false)
            .setSkipNotification(!isAllowed)
            .build()

        respondToCall(callDetails, response)

        if (!isAllowed) {
            BlockerPrefs.addBlockedLog(this, rawNumber)
        }
    }
}
