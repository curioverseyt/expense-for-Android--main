package com.example.expensetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import java.util.concurrent.Executors

class BankSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isEmpty()) return

        // Concatenate multi-part SMS from the same sender in one broadcast; stamp with arrival time so carrier clock skew never breaks SMS+notification merging
        val nowMs = System.currentTimeMillis()
        val grouped = linkedMapOf<String, Pair<StringBuilder, Long>>()
        for (sms in messages) {
            val body = sms.messageBody ?: continue
            val sender = sms.originatingAddress.orEmpty()
            val entry = grouped.getOrPut(sender) { StringBuilder() to nowMs }
            entry.first.append(body)
        }

        val pending = goAsync()
        val appContext = context.applicationContext
        EXECUTOR.execute {
            try {
                for ((sender, pair) in grouped) {
                    val body = pair.first.toString()
                    if (TransactionParser.looksLikeExpenseAlert(body)) {
                        Capture.captureAndStore(
                            context = appContext,
                            text = body,
                            source = "sms",
                            sender = sender,
                            occurredAtMs = pair.second
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val EXECUTOR = Executors.newSingleThreadExecutor()
    }
}
