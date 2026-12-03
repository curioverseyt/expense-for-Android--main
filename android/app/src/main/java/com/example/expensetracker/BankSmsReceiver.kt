package com.example.expensetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class BankSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        Telephony.Sms.Intents.getMessagesFromIntent(intent).forEach { sms ->
            val body = sms.messageBody ?: return@forEach
            if (Regex("(?i)(debited|spent|purchase|payment|transaction|INR|Rs\\.?|₹)").containsMatchIn(body)) Capture.submit(context, body, "sms", sms.originatingAddress.orEmpty())
        }
    }
}
