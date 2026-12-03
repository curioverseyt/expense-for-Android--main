package com.example.expensetracker

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class PaymentNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val big = extras.getCharSequence("android.bigText")?.toString().orEmpty()
        val combined = listOf(title, text, big).filter { it.isNotBlank() }.joinToString(" ")
        if (combined.isBlank()) return
        val paymentApp = pkg in setOf("com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm")
        val looksLikeBankAlert = Regex("(?i)(debited|credited|spent|purchase|transaction|INR|Rs\\.?|₹)").containsMatchIn(combined)
        if (paymentApp || looksLikeBankAlert) Capture.submit(this, combined, "notification", pkg)
    }
}
