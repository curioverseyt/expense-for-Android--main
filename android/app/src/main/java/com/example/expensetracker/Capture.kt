package com.example.expensetracker

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.regex.Pattern

object Capture {
    private val executor = Executors.newSingleThreadExecutor()
    fun tokenFor(context: Context): String? {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        val current = prefs.getString("access_token", null)
        val refresh = prefs.getString("refresh_token", null)
        if (refresh.isNullOrBlank()) return current
        return try {
            val base = context.getString(R.string.supabase_url).trimEnd('/')
            val key = context.getString(R.string.supabase_anon_key)
            val c = (URL("$base/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true; connectTimeout = 10000; readTimeout = 10000
                setRequestProperty("apikey", key); setRequestProperty("Content-Type", "application/json")
            }
            c.outputStream.use { it.write(JSONObject().put("refresh_token", refresh).toString().toByteArray()) }
            if (c.responseCode !in 200..299) { c.disconnect(); return current }
            val obj = JSONObject(c.inputStream.bufferedReader().readText()); c.disconnect()
            val access = obj.optString("access_token", current ?: return null)
            prefs.edit().putString("access_token", access).putString("refresh_token", obj.optString("refresh_token", refresh)).apply()
            access
        } catch (_: Exception) { current }
    }
    fun submit(context: Context, raw: String, source: String, packageName: String = "") {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        val token = tokenFor(context) ?: return
        val url = context.getString(R.string.supabase_url).trimEnd('/')
        val key = context.getString(R.string.supabase_anon_key)
        val parsed = parse(raw) ?: return
        val fingerprint = sha256("${parsed.first}|${parsed.second.lowercase()}|${source}|${raw.lowercase().replace(Regex("\\s+")," ").trim()}")
        executor.execute {
            try {
                val body = JSONObject().apply {
                    put("amount", parsed.first); put("merchant", parsed.second.ifBlank { packageName.ifBlank { "Unknown merchant" } })
                    put("category", "Other"); put("source", source); put("note", "Automatically captured; please review")
                    put("occurred_at", java.time.Instant.now().toString()); put("fingerprint", fingerprint)
                    put("status", "needs_review"); put("raw_text", raw.take(1000))
                }
                val conn = (URL("$url/rest/v1/transactions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true; connectTimeout = 12000; readTimeout = 12000
                    setRequestProperty("apikey", key); setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json"); setRequestProperty("Prefer", "resolution=ignore-duplicates,return=minimal")
                }
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                if (code !in 200..299) Log.w("ExpenseCapture", "Supabase insert failed: $code")
                conn.disconnect()
            } catch (e: Exception) { Log.e("ExpenseCapture", "Capture failed", e) }
        }
    }
    fun parse(text: String): Pair<Double,String>? {
        val t = text.replace(',', ' ')
        if (!Regex("(?i)(debited|paid|payment|spent|purchase|sent|withdrawn|txn|transaction)").containsMatchIn(t)) return null
        val match = Regex("(?i)(?:₹|INR\\s*|Rs\\.?\\s*)([0-9]+(?:\\.[0-9]{1,2})?)").find(t)
            ?: Regex("(?i)(?:debited|paid|payment of|spent|sent)\\D{0,15}([0-9]+(?:\\.[0-9]{1,2})?)").find(t) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        if (amount <= 0 || amount > 10_000_000) return null
        val merchant = Regex("(?i)(?:to|at|merchant)\\s+([A-Za-z0-9 .&_-]{2,40})").find(t)?.groupValues?.get(1)?.trim()?.take(40) ?: ""
        return amount to merchant
    }
    private fun sha256(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
