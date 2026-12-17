package com.example.expensetracker

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

sealed class CaptureOutcome {
    data class Saved(val merchant: String, val amount: Double, val category: String, val merged: Boolean) : CaptureOutcome()
    data object Duplicate : CaptureOutcome()
    data object Ignored : CaptureOutcome()
}

object Capture {

    private fun isJwtValid(jwt: String?): Boolean {
        if (jwt.isNullOrBlank()) return false
        return try {
            val parts = jwt.split('.')
            if (parts.size != 3) return false
            val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            val exp = JSONObject(payload).optLong("exp", 0L)
            val nowSec = System.currentTimeMillis() / 1000L
            exp > nowSec + 120L
        } catch (_: Exception) {
            false
        }
    }

    fun tokenFor(context: Context): String? {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        val current = prefs.getString("access_token", null)
        if (isJwtValid(current)) return current
        val refresh = prefs.getString("refresh_token", null)
        if (refresh.isNullOrBlank()) return null
        return try {
            val base = SyncManager.getUrl(context)
            val key = SyncManager.getAnonKey(context)
            val c = (URL("$base/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("apikey", key)
                setRequestProperty("Content-Type", "application/json")
            }
            c.outputStream.use { it.write(JSONObject().put("refresh_token", refresh).toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                c.disconnect()
                return if (code in 400..403) null else current
            }
            val obj = JSONObject(c.inputStream.bufferedReader().readText())
            c.disconnect()
            val access = obj.optString("access_token", "")
            if (access.isBlank()) return null
            prefs.edit()
                .putString("access_token", access)
                .putString("refresh_token", obj.optString("refresh_token", refresh))
                .apply()
            access
        } catch (_: Exception) {
            current
        }
    }

    fun captureAndStore(
        context: Context,
        title: String = "",
        text: String = "",
        bigText: String = "",
        source: String,
        packageName: String = "",
        sender: String = "",
        occurredAtMs: Long = System.currentTimeMillis()
    ): CaptureOutcome {
        val db = ExpenseDatabase.get(context)
        val preview = PrivacyRedactor.redact(listOf(title, text, bigText).filter { it.isNotBlank() }.joinToString(" ").trim()).take(400)
        val origin = TransactionParser.SUPPORTED_PAYMENT_PACKAGES[packageName]
            ?: sender.ifBlank { packageName.ifBlank { source } }

        val attempt = TransactionParser.parseDetailed(
            title = title,
            text = text,
            bigText = bigText,
            packageName = packageName,
            sender = sender,
            occurredAtMs = occurredAtMs
        )
        val parsed = attempt.expense
        if (parsed == null) {
            if (preview.isNotBlank()) {
                db.logCaptureAttempt(
                    source,
                    origin,
                    attempt.ignoreReason.ifBlank { "Ignored (non-debit)" },
                    preview
                )
            }
            return CaptureOutcome.Ignored
        }

        val rules = db.getRulesMap()
        val classification = CategoryClassifier.classify(
            merchant = parsed.merchant,
            upiId = parsed.upiId,
            rawText = parsed.rawText,
            learnedRules = rules
        )

        val bucketMinute = occurredAtMs / 60_000L
        val fingerprint = sha256(
            "${parsed.amount}|${parsed.merchant.lowercase(Locale.ROOT)}|$source|$bucketMinute|${parsed.rawText.lowercase(Locale.ROOT)}"
        )

        val outcome = when (val result = db.insertOrMergeCaptured(parsed, classification, source, fingerprint)) {
            is CaptureSaveResult.Inserted -> {
                Log.i("ExpenseCapture", "Saved ₹${parsed.amount} at ${parsed.merchant} -> ${classification.category}")
                db.logCaptureAttempt(source, origin, "Saved ₹${parsed.amount} (${classification.category})", parsed.rawText)
                CaptureOutcome.Saved(parsed.merchant, parsed.amount, classification.category, merged = false)
            }
            is CaptureSaveResult.Merged -> {
                Log.i("ExpenseCapture", "Merged ₹${parsed.amount} (${result.id}) -> ${classification.category}")
                db.logCaptureAttempt(source, origin, "Merged duplicate ₹${parsed.amount}", parsed.rawText)
                CaptureOutcome.Saved(parsed.merchant, parsed.amount, classification.category, merged = true)
            }
            CaptureSaveResult.Duplicate -> {
                db.logCaptureAttempt(source, origin, "Duplicate skipped", parsed.rawText)
                CaptureOutcome.Duplicate
            }
        }

        if (outcome is CaptureOutcome.Saved) {
            SyncManager.syncAsync(context)
        }
        return outcome
    }

    private fun sha256(s: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
