package com.example.ruby

import android.telephony.SmsManager

object RubySmsHelper {
    fun sendReply(phoneNumber: String, message: String) {
        val smsManager = SmsManager.getDefault()
        smsManager.sendTextMessage(phoneNumber, null, message, null, null)
    }
}
