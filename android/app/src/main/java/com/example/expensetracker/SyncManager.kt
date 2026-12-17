package com.example.expensetracker

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.Executors

data class SyncResult(
    val pushed: Int,
    val pulled: Int,
    val error: String? = null
)

data class CloudStorageStats(
    val myTransactionsCount: Long = 0,
    val myRulesCount: Long = 0,
    val myEstimatedBytes: Long = 0,
    val dbTotalBytes: Long = 0,
    val dbQuotaBytes: Long = 524_288_000L,
    val error: String? = null
)

object SyncManager {
    private val executor = Executors.newSingleThreadExecutor()

    fun getUrl(context: Context): String {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        val overrideUrl = prefs.getString("supabase_url_override", null)?.trim().orEmpty()
        return if (overrideUrl.isNotBlank()) overrideUrl.trimEnd('/')
        else context.getString(R.string.supabase_url).trim().trimEnd('/')
    }

    fun getAnonKey(context: Context): String {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        val overrideKey = prefs.getString("supabase_anon_key_override", null)?.trim().orEmpty()
        return if (overrideKey.isNotBlank()) overrideKey
        else context.getString(R.string.supabase_anon_key).trim()
    }

    fun saveConfig(context: Context, url: String, anonKey: String) {
        context.getSharedPreferences("expense", Context.MODE_PRIVATE).edit()
            .putString("supabase_url_override", url.trim().trimEnd('/'))
            .putString("supabase_anon_key_override", anonKey.trim())
            .apply()
    }

    fun isConfigured(context: Context): Boolean {
        val url = getUrl(context)
        val key = getAnonKey(context)
        return url.startsWith("https://") &&
            !url.contains("YOUR_PROJECT") &&
            key.isNotBlank() &&
            !key.contains("YOUR_SUPABASE")
    }

    fun isLocalOnly(context: Context): Boolean {
        return context.getSharedPreferences("expense", Context.MODE_PRIVATE)
            .getBoolean("local_only_mode", false)
    }

    fun setLocalOnly(context: Context, enabled: Boolean) {
        context.getSharedPreferences("expense", Context.MODE_PRIVATE).edit()
            .putBoolean("local_only_mode", enabled)
            .apply()
        ExpenseEvents.notifyChanged()
    }

    fun isSignedIn(context: Context): Boolean {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        return !prefs.getString("access_token", null).isNullOrBlank()
    }

    fun syncAsync(context: Context) {
        if (isLocalOnly(context) || !isConfigured(context) || !isSignedIn(context)) return
        executor.execute {
            syncBlocking(context)
        }
    }

    fun syncBlocking(context: Context, pullRemote: Boolean = false): SyncResult {
        if (isLocalOnly(context)) return SyncResult(0, 0, "Local-only mode is enabled")
        if (!isConfigured(context)) return SyncResult(0, 0, "Supabase URL/Key not configured")
        val token = Capture.tokenFor(context) ?: return SyncResult(0, 0, "Not signed in")
        val baseUrl = getUrl(context)
        val anonKey = getAnonKey(context)
        val db = ExpenseDatabase.get(context)

        var pushed = 0
        var pulled = 0

        try {
            scrubRemotePrivacyOnce(context, baseUrl, anonKey, token)
            while (true) {
                val pending = db.getPendingSyncRecords()
                if (pending.isEmpty()) break
                var batchProgress = false
                for (record in pending) {
                    if (record.deleted) {
                        val deletedOk = deleteRemote(baseUrl, anonKey, token, record)
                        if (deletedOk) {
                            db.hardDelete(record.id)
                            pushed++
                            batchProgress = true
                        }
                    } else {
                        val upsertOk = upsertRemote(baseUrl, anonKey, token, record)
                        if (upsertOk) {
                            db.markSynced(record.id)
                            pushed++
                            batchProgress = true
                        }
                    }
                }
                if (!batchProgress) break
            }

            if (pullRemote) {
                pulled = pullRecentRemote(baseUrl, anonKey, token, db)
            }
        } catch (e: Exception) {
            Log.e("SyncManager", "Sync error", e)
            return SyncResult(pushed, pulled, e.message ?: "Sync error")
        }

        if (pushed > 0 || pulled > 0) {
            ExpenseEvents.notifyChanged()
        }
        return SyncResult(pushed, pulled, null)
    }

    private fun upsertRemote(
        baseUrl: String,
        anonKey: String,
        token: String,
        record: ExpenseRecord,
        includeExtendedCols: Boolean = true
    ): Boolean {
        val body = JSONObject().apply {
            put("id", record.id)
            put("amount", record.amount)
            put("currency", record.currency)
            put("merchant", record.merchant)
            put("category", record.category)
            put("source", record.source)
            put("note", record.note)
            put("occurred_at", record.occurredAtIso)
            put("fingerprint", record.fingerprint)
            put("status", record.status)
            // Never upload raw SMS/notification messages (card digits, account numbers, balances) to cloud
            put("raw_text", JSONObject.NULL)
            if (includeExtendedCols) {
                put("app_name", PrivacyRedactor.stripCardSuffix(record.appName))
                put("upi_id", record.upiId)
                put("payment_method", record.paymentMethod)
                put("trashed", record.trashed)
                put("trashed_at", if (record.trashed && record.trashedAtMs > 0L) Instant.ofEpochMilli(record.trashedAtMs).toString() else JSONObject.NULL)
            }
        }

        val conn = (URL("$baseUrl/rest/v1/transactions?on_conflict=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
        }

        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val errorBody = if (code !in 200..299) conn.errorStream?.bufferedReader()?.readText().orEmpty() else ""
        conn.disconnect()

        if (code in 200..299) return true

        // Fallback if Supabase schema hasn't run the extended columns migration yet
        if (code == 400 && includeExtendedCols && errorBody.contains("column", ignoreCase = true)) {
            return upsertRemote(baseUrl, anonKey, token, record, includeExtendedCols = false)
        }

        // Duplicate fingerprint conflict on another row id -> treat as synced
        if (code == 409) return true

        Log.w("SyncManager", "Upsert failed ($code): $errorBody")
        return false
    }

    private fun scrubRemotePrivacyOnce(
        context: Context,
        baseUrl: String,
        anonKey: String,
        token: String
    ) {
        val prefs = context.getSharedPreferences("expense", Context.MODE_PRIVATE)
        if (prefs.getBoolean("cloud_privacy_scrub_v4", false)) return
        try {
            val conn = (URL("$baseUrl/rest/v1/transactions?raw_text=not.is.null").openConnection() as HttpURLConnection).apply {
                requestMethod = "PATCH"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("apikey", anonKey)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "return=minimal")
            }
            conn.outputStream.use { it.write("{\"raw_text\":null}".toByteArray()) }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                prefs.edit().putBoolean("cloud_privacy_scrub_v4", true).apply()
            }
        } catch (_: Exception) {
        }
    }

    private fun deleteRemote(
        baseUrl: String,
        anonKey: String,
        token: String,
        record: ExpenseRecord
    ): Boolean {
        val conn = (URL("$baseUrl/rest/v1/transactions?id=eq.${record.id}").openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $token")
        }
        val code = conn.responseCode
        conn.disconnect()
        return code in 200..299
    }

    private fun pullRecentRemote(
        baseUrl: String,
        anonKey: String,
        token: String,
        db: ExpenseDatabase
    ): Int {
        val conn = (URL("$baseUrl/rest/v1/transactions?select=*&order=occurred_at.desc&limit=200").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $token")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            return 0
        }
        val text = conn.inputStream.bufferedReader().readText()
        conn.disconnect()

        val arr = JSONArray(text)
        var count = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val iso = o.safeString("occurred_at", Instant.now().toString())
            val ms = try {
                Instant.parse(iso).toEpochMilli()
            } catch (_: Exception) {
                System.currentTimeMillis()
            }
            val trashedAtIso = o.safeString("trashed_at")
            val trashedAtMs = if (trashedAtIso.isNotBlank()) {
                try { Instant.parse(trashedAtIso).toEpochMilli() } catch (_: Exception) { 0L }
            } else 0L
            val record = ExpenseRecord(
                id = o.getString("id"),
                amount = o.getDouble("amount"),
                currency = o.safeString("currency", "INR"),
                merchant = o.safeString("merchant", "Expense"),
                upiId = o.safeString("upi_id"),
                category = o.safeString("category", "Other"),
                source = o.safeString("source", "manual"),
                appName = PrivacyRedactor.stripCardSuffix(o.safeString("app_name")),
                paymentMethod = o.safeString("payment_method", "UPI"),
                note = o.safeString("note"),
                occurredAtMs = ms,
                occurredAtIso = iso,
                fingerprint = o.safeString("fingerprint", o.getString("id")),
                status = o.safeString("status", "confirmed"),
                rawText = PrivacyRedactor.redact(o.safeString("raw_text")).take(600),
                synced = true,
                deleted = false,
                trashed = o.optBoolean("trashed", false),
                trashedAtMs = trashedAtMs
            )
            db.upsertFromRemote(record)
            count++
        }
        return count
    }

    fun fetchCloudStorageStats(context: Context): CloudStorageStats {
        if (!isConfigured(context)) return CloudStorageStats(error = "Cloud sync not configured")
        val token = Capture.tokenFor(context) ?: return CloudStorageStats(error = "Not signed in")
        val baseUrl = getUrl(context)
        val anonKey = getAnonKey(context)
        return try {
            val conn = (URL("$baseUrl/rest/v1/rpc/get_storage_stats").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("apikey", anonKey)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write("{}".toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (code !in 200..299) {
                return CloudStorageStats(error = "Run updated schema.sql in Supabase to enable live DB size ($code)")
            }
            val obj = JSONObject(body)
            CloudStorageStats(
                myTransactionsCount = obj.optLong("my_transactions_count", 0),
                myRulesCount = obj.optLong("my_rules_count", 0),
                myEstimatedBytes = obj.optLong("my_estimated_bytes", 0),
                dbTotalBytes = obj.optLong("db_total_bytes", 0),
                dbQuotaBytes = obj.optLong("db_quota_bytes", 524_288_000L)
            )
        } catch (e: Exception) {
            CloudStorageStats(error = e.message ?: "Failed to load cloud storage stats")
        }
    }

    private fun JSONObject.safeString(key: String, fallback: String = ""): String {
        if (isNull(key)) return fallback
        val value = optString(key, fallback)
        return if (value.isBlank() || value == "null") fallback else value
    }
}
