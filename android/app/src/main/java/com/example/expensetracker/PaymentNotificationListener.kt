package com.example.expensetracker

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.Executors

class PaymentNotificationListener : NotificationListenerService() {

    private val worker = Executors.newSingleThreadExecutor()

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i("PaymentNotifListener", "Notification listener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w("PaymentNotifListener", "Notification listener disconnected, requesting rebind")
        try {
            requestRebind(ComponentName(applicationContext, PaymentNotificationListener::class.java))
        } catch (e: Exception) {
            Log.w("PaymentNotifListener", "requestRebind failed", e)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == applicationContext.packageName) return

        val flags = sbn.notification.flags
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim() }
            ?.filter { it.isNotBlank() }
            ?.joinToString(" ")
            .orEmpty()

        val combined = listOf(title, text, big, sub, lines)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
        if (combined.isBlank()) return

        val shouldInspect = TransactionParser.isSupportedPaymentPackage(pkg) ||
            TransactionParser.looksLikeExpenseAlert(combined)
        if (!shouldInspect) return

        val timestamp = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
        val appContext = applicationContext
        worker.execute {
            Capture.captureAndStore(
                context = appContext,
                title = title,
                text = text,
                bigText = listOf(big, sub, lines).filter { it.isNotBlank() }.joinToString(" "),
                source = "notification",
                packageName = pkg,
                occurredAtMs = timestamp
            )
        }
    }
}
