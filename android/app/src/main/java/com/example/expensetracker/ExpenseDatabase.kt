package com.example.expensetracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

data class ExpenseRecord(
    val id: String,
    val amount: Double,
    val currency: String,
    val merchant: String,
    val upiId: String,
    val category: String,
    val source: String,
    val appName: String,
    val paymentMethod: String,
    val note: String,
    val occurredAtMs: Long,
    val occurredAtIso: String,
    val fingerprint: String,
    val status: String,
    val rawText: String,
    val synced: Boolean,
    val deleted: Boolean,
    val trashed: Boolean = false,
    val trashedAtMs: Long = 0L
)

data class MerchantRule(
    val pattern: String,
    val category: String,
    val updatedAtMs: Long
)

data class CaptureLogEntry(
    val id: Long,
    val source: String,
    val origin: String,
    val outcome: String,
    val preview: String,
    val createdAtMs: Long
)

data class LocalStorageStats(
    val dbBytes: Long,
    val transactionsCount: Int,
    val trashedCount: Int,
    val rulesCount: Int,
    val logsCount: Int,
    val pendingSyncCount: Int
)

sealed class CaptureSaveResult {
    data class Inserted(val id: String) : CaptureSaveResult()
    data class Merged(val id: String) : CaptureSaveResult()
    data object Duplicate : CaptureSaveResult()
}

object ExpenseEvents {
    private val _updates = MutableSharedFlow<Long>(extraBufferCapacity = 32)
    val updates = _updates.asSharedFlow()

    fun notifyChanged() {
        _updates.tryEmit(System.currentTimeMillis())
    }
}

class ExpenseDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "expenses.db", null, 4) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS transactions (
                id TEXT PRIMARY KEY,
                amount REAL NOT NULL,
                currency TEXT NOT NULL DEFAULT 'INR',
                merchant TEXT NOT NULL,
                upi_id TEXT NOT NULL DEFAULT '',
                utr TEXT NOT NULL DEFAULT '',
                category TEXT NOT NULL DEFAULT 'Other',
                source TEXT NOT NULL,
                app_name TEXT NOT NULL DEFAULT '',
                payment_method TEXT NOT NULL DEFAULT 'UPI',
                note TEXT NOT NULL DEFAULT '',
                occurred_at_ms INTEGER NOT NULL,
                occurred_at_iso TEXT NOT NULL,
                fingerprint TEXT NOT NULL UNIQUE,
                status TEXT NOT NULL DEFAULT 'needs_review',
                raw_text TEXT NOT NULL DEFAULT '',
                synced INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0,
                trashed INTEGER NOT NULL DEFAULT 0,
                trashed_at_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_occurred ON transactions(occurred_at_ms DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_status ON transactions(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_utr ON transactions(utr)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS merchant_rules (
                pattern TEXT PRIMARY KEY,
                category TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS capture_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source TEXT NOT NULL,
                origin TEXT NOT NULL,
                outcome TEXT NOT NULL,
                preview TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE transactions ADD COLUMN utr TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_utr ON transactions(utr)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS capture_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    source TEXT NOT NULL,
                    origin TEXT NOT NULL,
                    outcome TEXT NOT NULL,
                    preview TEXT NOT NULL,
                    created_at_ms INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE transactions ADD COLUMN trashed INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE transactions ADD COLUMN trashed_at_ms INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 4) {
            scrubLegacySensitiveDataLocked(db)
        }
    }

    private fun scrubLegacySensitiveDataLocked(db: SQLiteDatabase) {
        val updates = mutableListOf<Triple<String, ContentValues, Boolean>>()
        db.rawQuery("SELECT id, app_name, raw_text, utr FROM transactions", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val cleanApp = PrivacyRedactor.stripCardSuffix(c.getString(1).orEmpty())
                val cleanRaw = PrivacyRedactor.redact(c.getString(2).orEmpty()).take(600)
                val cleanUtr = PrivacyRedactor.hashUtr(c.getString(3).orEmpty())
                val appChanged = cleanApp != c.getString(1).orEmpty()
                val cv = ContentValues().apply {
                    put("app_name", cleanApp)
                    put("raw_text", cleanRaw)
                    put("utr", cleanUtr)
                    if (appChanged) put("synced", 0)
                }
                updates.add(Triple(id, cv, appChanged))
            }
        }
        for ((id, cv, _) in updates) {
            db.update("transactions", cv, "id = ?", arrayOf(id))
        }

        val logUpdates = mutableListOf<Pair<Long, String>>()
        db.rawQuery("SELECT id, preview FROM capture_logs", null).use { c ->
            while (c.moveToNext()) {
                logUpdates.add(c.getLong(0) to PrivacyRedactor.redact(c.getString(1).orEmpty()).take(220))
            }
        }
        for ((logId, cleanPreview) in logUpdates) {
            val cv = ContentValues().apply { put("preview", cleanPreview) }
            db.update("capture_logs", cv, "id = ?", arrayOf(logId.toString()))
        }
    }

    @Synchronized
    fun insertOrMergeCaptured(
        parsed: ParsedExpense,
        classification: ClassificationResult,
        source: String,
        fingerprint: String
    ): CaptureSaveResult {
        val db = writableDatabase

        val hashedUtr = PrivacyRedactor.hashUtr(parsed.utr)
        val safeRawText = PrivacyRedactor.redact(parsed.rawText).take(600)
        val safeAppName = PrivacyRedactor.stripCardSuffix(parsed.appName)

        // 1. Exact fingerprint check
        db.rawQuery("SELECT id FROM transactions WHERE fingerprint = ? LIMIT 1", arrayOf(fingerprint)).use { c ->
            if (c.moveToFirst()) return CaptureSaveResult.Duplicate
        }

        // 2. UTR / UPI Reference deduplication
        if (hashedUtr.isNotBlank()) {
            db.rawQuery(
                """
                SELECT id, merchant, upi_id, category, app_name, status, utr, payment_method
                FROM transactions
                WHERE deleted = 0 AND trashed = 0 AND utr = ?
                LIMIT 1
                """.trimIndent(),
                arrayOf(hashedUtr)
            ).use { c ->
                if (c.moveToFirst()) {
                    return mergeIntoExisting(
                        db = db,
                        existingId = c.getString(0),
                        existingMerchant = c.getString(1),
                        existingUpi = c.getString(2),
                        existingCategory = c.getString(3),
                        existingApp = c.getString(4),
                        existingStatus = c.getString(5),
                        existingUtr = c.getString(6),
                        existingMethod = c.getString(7),
                        parsed = parsed.copy(utr = hashedUtr, appName = safeAppName, rawText = safeRawText),
                        classification = classification
                    )
                }
            }
        }

        // 3. Cross-source, content-prefix (24h), and delayed Autopay/bill-settlement deduplication
        val windowStart = parsed.occurredAtMs - 86_400_000L
        val windowEnd = parsed.occurredAtMs + 86_400_000L
        db.rawQuery(
            """
            SELECT id, amount, merchant, upi_id, category, app_name, status, utr, payment_method, source, occurred_at_ms, raw_text
            FROM transactions
            WHERE deleted = 0 AND trashed = 0
              AND source IN ('notification', 'sms', 'bank_alert')
              AND occurred_at_ms BETWEEN ? AND ?
            ORDER BY occurred_at_ms DESC
            """.trimIndent(),
            arrayOf(windowStart.toString(), windowEnd.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val existingAmount = c.getDouble(1)
                val existingMerchant = c.getString(2)
                val existingUtr = c.getString(7)
                val existingSource = c.getString(9)
                val existingTime = c.getLong(10)
                val existingRawText = c.getString(11)
                if (DuplicateMatcher.shouldMergeSameAmount(
                        existingAmount = existingAmount,
                        existingMerchant = existingMerchant,
                        existingUtr = existingUtr,
                        existingSource = existingSource,
                        existingOccurredAtMs = existingTime,
                        existingRawText = existingRawText,
                        incomingAmount = parsed.amount,
                        incomingMerchant = parsed.merchant,
                        incomingUtr = hashedUtr,
                        incomingSource = source,
                        incomingOccurredAtMs = parsed.occurredAtMs,
                        incomingRawText = safeRawText
                    )
                ) {
                    return mergeIntoExisting(
                        db = db,
                        existingId = c.getString(0),
                        existingMerchant = existingMerchant,
                        existingUtr = existingUtr,
                        existingUpi = c.getString(3),
                        existingCategory = c.getString(4),
                        existingApp = c.getString(5),
                        existingStatus = c.getString(6),
                        existingMethod = c.getString(8),
                        parsed = parsed.copy(utr = hashedUtr, appName = safeAppName, rawText = safeRawText),
                        classification = classification
                    )
                }
            }
        }

        // 4. Insert new transaction
        val id = UUID.randomUUID().toString()
        val iso = Instant.ofEpochMilli(parsed.occurredAtMs).toString()
        val cv = ContentValues().apply {
            put("id", id)
            put("amount", parsed.amount)
            put("currency", "INR")
            put("merchant", parsed.merchant)
            put("upi_id", parsed.upiId)
            put("utr", hashedUtr)
            put("category", classification.category)
            put("source", source)
            put("app_name", safeAppName)
            put("payment_method", parsed.paymentMethod)
            put("note", classification.reason)
            put("occurred_at_ms", parsed.occurredAtMs)
            put("occurred_at_iso", iso)
            put("fingerprint", fingerprint)
            put("status", classification.status)
            put("raw_text", safeRawText)
            put("synced", 0)
            put("deleted", 0)
            put("trashed", 0)
            put("trashed_at_ms", 0L)
        }
        db.insertOrThrow("transactions", null, cv)
        ExpenseEvents.notifyChanged()
        return CaptureSaveResult.Inserted(id)
    }

    @Synchronized
    fun insertManual(
        amount: Double,
        merchant: String,
        category: String,
        note: String = "",
        source: String = "cash",
        paymentMethod: String = "Cash",
        occurredAtMs: Long = System.currentTimeMillis()
    ): String {
        val id = UUID.randomUUID().toString()
        val iso = Instant.ofEpochMilli(occurredAtMs).toString()
        val fp = "manual|$id"
        val cv = ContentValues().apply {
            put("id", id)
            put("amount", amount)
            put("currency", "INR")
            put("merchant", merchant.ifBlank { "Cash expense" })
            put("upi_id", "")
            put("utr", "")
            put("category", category.ifBlank { "Other" })
            put("source", source)
            put("app_name", if (source == "cash") "Cash" else "Manual")
            put("payment_method", paymentMethod)
            put("note", note.ifBlank { "Manual entry" })
            put("occurred_at_ms", occurredAtMs)
            put("occurred_at_iso", iso)
            put("fingerprint", fp)
            put("status", "confirmed")
            put("raw_text", "")
            put("synced", 0)
            put("deleted", 0)
            put("trashed", 0)
            put("trashed_at_ms", 0L)
        }
        writableDatabase.insertOrThrow("transactions", null, cv)
        ExpenseEvents.notifyChanged()
        return id
    }

    @Synchronized
    fun updateTransaction(
        id: String,
        amount: Double,
        merchant: String,
        category: String,
        note: String,
        occurredAtMs: Long? = null,
        status: String = "confirmed"
    ) {
        val cv = ContentValues().apply {
            put("amount", amount)
            put("merchant", merchant.trim().ifBlank { "Expense" })
            put("category", category.ifBlank { "Other" })
            put("note", note.trim())
            if (occurredAtMs != null && occurredAtMs > 0L) {
                put("occurred_at_ms", occurredAtMs)
                put("occurred_at_iso", Instant.ofEpochMilli(occurredAtMs).toString())
            }
            put("status", status)
            put("synced", 0)
        }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id))
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun moveToTrash(id: String) {
        val cv = ContentValues().apply {
            put("trashed", 1)
            put("trashed_at_ms", System.currentTimeMillis())
            put("synced", 0)
        }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id))
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun restoreFromTrash(id: String) {
        val cv = ContentValues().apply {
            put("trashed", 0)
            put("trashed_at_ms", 0L)
            put("synced", 0)
        }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id))
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun emptyTrash() {
        for (tx in getTrashedTransactions()) {
            markDeleted(tx.id)
        }
    }

    @Synchronized
    fun getTrashedTransactions(): List<ExpenseRecord> {
        val list = mutableListOf<ExpenseRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM transactions WHERE deleted = 0 AND trashed = 1 ORDER BY trashed_at_ms DESC",
            null
        ).use { c ->
            while (c.moveToNext()) list.add(readRow(c))
        }
        return list
    }

    @Synchronized
    fun markDeleted(id: String) {
        val db = writableDatabase
        db.rawQuery("SELECT synced FROM transactions WHERE id = ? LIMIT 1", arrayOf(id)).use { c ->
            if (c.moveToFirst()) {
                val synced = c.getInt(0) == 1
                if (synced) {
                    val cv = ContentValues().apply {
                        put("deleted", 1)
                        put("synced", 0)
                    }
                    db.update("transactions", cv, "id = ?", arrayOf(id))
                } else {
                    db.delete("transactions", "id = ?", arrayOf(id))
                }
            }
        }
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun upsertRule(pattern: String, category: String, applyToPending: Boolean = true) {
        val norm = CategoryClassifier.normalizePattern(pattern)
        val blockedPatterns = setOf(
            "upi", "bank", "upi / bank", "payment", "expense", "transfer", "other",
            "federal bank", "axis bank", "hdfc bank", "icici bank", "sbi", "idfc first",
            "bank of baroda", "kotak bank", "yes bank", "exclusive", "airtel-s"
        )
        if (norm.length < 3 || norm in blockedPatterns) return
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("pattern", norm)
            put("category", category)
            put("updated_at_ms", now)
        }
        writableDatabase.insertWithOnConflict("merchant_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

        if (applyToPending) {
            val pending = getTransactions(status = "needs_review")
            for (tx in pending) {
                val m = CategoryClassifier.normalizePattern(tx.merchant)
                val u = CategoryClassifier.normalizePattern(tx.upiId)
                if (m == norm || u == norm || (norm.length >= 3 && (m.contains(norm) || u.contains(norm)))) {
                    val update = ContentValues().apply {
                        put("category", category)
                        put("status", "confirmed")
                        put("note", "Auto-classified by rule \"$norm\"")
                        put("synced", 0)
                    }
                    writableDatabase.update("transactions", update, "id = ?", arrayOf(tx.id))
                }
            }
        }
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun deleteRule(pattern: String) {
        writableDatabase.delete("merchant_rules", "pattern = ?", arrayOf(pattern))
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun getRules(): List<MerchantRule> {
        val list = mutableListOf<MerchantRule>()
        readableDatabase.rawQuery(
            "SELECT pattern, category, updated_at_ms FROM merchant_rules ORDER BY updated_at_ms DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(MerchantRule(c.getString(0), c.getString(1), c.getLong(2)))
            }
        }
        return list
    }

    @Synchronized
    fun getRulesMap(): Map<String, String> {
        val map = linkedMapOf<String, String>()
        readableDatabase.rawQuery(
            "SELECT pattern, category FROM merchant_rules ORDER BY LENGTH(pattern) DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = c.getString(1)
            }
        }
        return map
    }

    @Synchronized
    fun getTransactions(
        sinceMs: Long = 0L,
        category: String? = null,
        status: String? = null,
        query: String? = null,
        limit: Int = 500
    ): List<ExpenseRecord> {
        val where = mutableListOf("deleted = 0", "trashed = 0")
        val args = mutableListOf<String>()

        if (sinceMs > 0L) {
            where.add("occurred_at_ms >= ?")
            args.add(sinceMs.toString())
        }
        if (!category.isNullOrBlank() && category != "All") {
            where.add("category = ?")
            args.add(category)
        }
        if (!status.isNullOrBlank() && status != "all") {
            where.add("status = ?")
            args.add(status)
        }
        if (!query.isNullOrBlank()) {
            val like = "%${query.trim()}%"
            where.add("(merchant LIKE ? OR category LIKE ? OR upi_id LIKE ? OR app_name LIKE ? OR note LIKE ?)")
            repeat(5) { args.add(like) }
        }

        val sql = "SELECT * FROM transactions WHERE ${where.joinToString(" AND ")} ORDER BY occurred_at_ms DESC LIMIT $limit"
        val list = mutableListOf<ExpenseRecord>()
        readableDatabase.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                list.add(readRow(c))
            }
        }
        return list
    }

    @Synchronized
    fun getPendingSyncCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM transactions WHERE synced = 0", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    @Synchronized
    fun getPendingSyncRecords(): List<ExpenseRecord> {
        val list = mutableListOf<ExpenseRecord>()
        readableDatabase.rawQuery(
            "SELECT * FROM transactions WHERE synced = 0 ORDER BY occurred_at_ms ASC LIMIT 100",
            null
        ).use { c ->
            while (c.moveToNext()) list.add(readRow(c))
        }
        return list
    }

    @Synchronized
    fun markSynced(id: String) {
        val cv = ContentValues().apply { put("synced", 1) }
        writableDatabase.update("transactions", cv, "id = ?", arrayOf(id))
    }

    @Synchronized
    fun hardDelete(id: String) {
        writableDatabase.delete("transactions", "id = ?", arrayOf(id))
    }

    @Synchronized
    fun upsertFromRemote(record: ExpenseRecord) {
        val db = writableDatabase
        var existingUtr = ""
        db.rawQuery("SELECT synced, deleted, utr FROM transactions WHERE id = ? OR fingerprint = ? LIMIT 1", arrayOf(record.id, record.fingerprint)).use { c ->
            if (c.moveToFirst()) {
                val synced = c.getInt(0) == 1
                val deleted = c.getInt(1) == 1
                existingUtr = c.getString(2).orEmpty()
                if (!synced || deleted) return
            }
        }
        val cv = ContentValues().apply {
            put("id", record.id)
            put("amount", record.amount)
            put("currency", record.currency)
            put("merchant", record.merchant)
            put("upi_id", record.upiId)
            put("utr", existingUtr)
            put("category", record.category)
            put("source", record.source)
            put("app_name", record.appName)
            put("payment_method", record.paymentMethod)
            put("note", record.note)
            put("occurred_at_ms", record.occurredAtMs)
            put("occurred_at_iso", record.occurredAtIso)
            put("fingerprint", record.fingerprint)
            put("status", record.status)
            put("raw_text", record.rawText)
            put("synced", 1)
            put("deleted", 0)
            put("trashed", if (record.trashed) 1 else 0)
            put("trashed_at_ms", record.trashedAtMs)
        }
        db.insertWithOnConflict("transactions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun mergeIntoExisting(
        db: SQLiteDatabase,
        existingId: String,
        existingMerchant: String,
        existingUpi: String,
        existingCategory: String,
        existingApp: String,
        existingStatus: String,
        existingUtr: String,
        existingMethod: String,
        parsed: ParsedExpense,
        classification: ClassificationResult
    ): CaptureSaveResult {
        val betterMerchant = pickBetterMerchant(existingMerchant, existingApp, parsed.merchant, parsed.appName)
        val betterUpi = existingUpi.ifBlank { parsed.upiId }
        val betterUtr = existingUtr.ifBlank { parsed.utr }
        val betterCategory = if (existingCategory == "Other" && classification.category != "Other") {
            classification.category
        } else {
            existingCategory
        }
        val betterStatus = if (existingStatus == "confirmed" || classification.status == "confirmed") {
            "confirmed"
        } else {
            "needs_review"
        }
        val newIsCard = parsed.paymentMethod.contains("Card", ignoreCase = true)
        val oldIsCard = existingMethod.contains("Card", ignoreCase = true)
        val betterMethod = when {
            newIsCard && !oldIsCard -> parsed.paymentMethod
            parsed.paymentMethod == "Credit Card" || parsed.paymentMethod == "Debit Card" -> parsed.paymentMethod
            else -> existingMethod.ifBlank { parsed.paymentMethod }
        }
        val newIsUpiApp = parsed.appName in TransactionParser.KNOWN_UPI_APP_NAMES
        val oldIsUpiApp = existingApp in TransactionParser.KNOWN_UPI_APP_NAMES
        val betterApp = when {
            existingApp.isBlank() || existingApp == "UPI / Bank" -> parsed.appName
            parsed.appName.isBlank() || parsed.appName == "UPI / Bank" -> existingApp
            existingApp.equals(parsed.appName, ignoreCase = true) -> existingApp
            existingApp.contains(parsed.appName, ignoreCase = true) -> existingApp
            parsed.appName.contains(existingApp, ignoreCase = true) -> parsed.appName
            newIsCard && !oldIsCard -> "$existingApp · ${parsed.appName}"
            !newIsCard && oldIsCard -> "${parsed.appName} · $existingApp"
            newIsUpiApp && !oldIsUpiApp -> "${parsed.appName} · $existingApp"
            !newIsUpiApp && oldIsUpiApp -> "$existingApp · ${parsed.appName}"
            else -> existingApp
        }

        val updates = ContentValues().apply {
            put("merchant", betterMerchant)
            put("upi_id", betterUpi)
            put("utr", betterUtr)
            put("category", betterCategory)
            put("status", betterStatus)
            put("payment_method", betterMethod)
            put("app_name", betterApp)
            put("synced", 0)
        }
        db.update("transactions", updates, "id = ?", arrayOf(existingId))
        ExpenseEvents.notifyChanged()
        return CaptureSaveResult.Merged(existingId)
    }

    private fun pickBetterMerchant(
        existingMerchant: String,
        existingApp: String,
        newMerchant: String,
        newApp: String
    ): String {
        val existingGeneric = existingMerchant.isBlank() || existingMerchant.equals(existingApp, ignoreCase = true) || existingMerchant == "UPI / Bank"
        val newGeneric = newMerchant.isBlank() || newMerchant.equals(newApp, ignoreCase = true) || newMerchant == "UPI / Bank"
        return when {
            existingGeneric && !newGeneric -> newMerchant
            !existingGeneric && newGeneric -> existingMerchant
            newMerchant.length > existingMerchant.length && !newMerchant.contains("@") -> newMerchant
            else -> existingMerchant.ifBlank { newMerchant }
        }
    }

    private fun readRow(c: android.database.Cursor): ExpenseRecord {
        return ExpenseRecord(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            amount = c.getDouble(c.getColumnIndexOrThrow("amount")),
            currency = c.getString(c.getColumnIndexOrThrow("currency")),
            merchant = c.getString(c.getColumnIndexOrThrow("merchant")),
            upiId = c.getString(c.getColumnIndexOrThrow("upi_id")),
            category = c.getString(c.getColumnIndexOrThrow("category")),
            source = c.getString(c.getColumnIndexOrThrow("source")),
            appName = c.getString(c.getColumnIndexOrThrow("app_name")),
            paymentMethod = c.getString(c.getColumnIndexOrThrow("payment_method")),
            note = c.getString(c.getColumnIndexOrThrow("note")),
            occurredAtMs = c.getLong(c.getColumnIndexOrThrow("occurred_at_ms")),
            occurredAtIso = c.getString(c.getColumnIndexOrThrow("occurred_at_iso")),
            fingerprint = c.getString(c.getColumnIndexOrThrow("fingerprint")),
            status = c.getString(c.getColumnIndexOrThrow("status")),
            rawText = c.getString(c.getColumnIndexOrThrow("raw_text")),
            synced = c.getInt(c.getColumnIndexOrThrow("synced")) == 1,
            deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) == 1,
            trashed = c.getInt(c.getColumnIndexOrThrow("trashed")) == 1,
            trashedAtMs = c.getLong(c.getColumnIndexOrThrow("trashed_at_ms"))
        )
    }

    @Synchronized
    fun logCaptureAttempt(source: String, origin: String, outcome: String, preview: String) {
        val db = writableDatabase
        val safePreview = PrivacyRedactor.redact(preview).take(220)
        val cv = ContentValues().apply {
            put("source", source)
            put("origin", origin.take(40))
            put("outcome", outcome.take(60))
            put("preview", safePreview)
            put("created_at_ms", System.currentTimeMillis())
        }
        db.insert("capture_logs", null, cv)
        db.execSQL("DELETE FROM capture_logs WHERE id NOT IN (SELECT id FROM capture_logs ORDER BY id DESC LIMIT 25)")
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun getCaptureLogs(limit: Int = 15): List<CaptureLogEntry> {
        val list = mutableListOf<CaptureLogEntry>()
        readableDatabase.rawQuery(
            "SELECT id, source, origin, outcome, preview, created_at_ms FROM capture_logs ORDER BY id DESC LIMIT $limit",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CaptureLogEntry(
                        id = c.getLong(0),
                        source = c.getString(1),
                        origin = c.getString(2),
                        outcome = c.getString(3),
                        preview = c.getString(4),
                        createdAtMs = c.getLong(5)
                    )
                )
            }
        }
        return list
    }

    @Synchronized
    fun clearCaptureLogs() {
        writableDatabase.delete("capture_logs", null, null)
        ExpenseEvents.notifyChanged()
    }

    @Synchronized
    fun getLocalStorageStats(context: Context): LocalStorageStats {
        val dbFile = context.getDatabasePath("expenses.db")
        val dbBytes = if (dbFile.exists()) dbFile.length() else 0L
        var txCount = 0
        var trashedCount = 0
        var rulesCount = 0
        var logsCount = 0
        readableDatabase.rawQuery("SELECT COUNT(*) FROM transactions WHERE deleted = 0 AND trashed = 0", null).use { c ->
            if (c.moveToFirst()) txCount = c.getInt(0)
        }
        readableDatabase.rawQuery("SELECT COUNT(*) FROM transactions WHERE deleted = 0 AND trashed = 1", null).use { c ->
            if (c.moveToFirst()) trashedCount = c.getInt(0)
        }
        readableDatabase.rawQuery("SELECT COUNT(*) FROM merchant_rules", null).use { c ->
            if (c.moveToFirst()) rulesCount = c.getInt(0)
        }
        readableDatabase.rawQuery("SELECT COUNT(*) FROM capture_logs", null).use { c ->
            if (c.moveToFirst()) logsCount = c.getInt(0)
        }
        return LocalStorageStats(
            dbBytes = dbBytes,
            transactionsCount = txCount,
            trashedCount = trashedCount,
            rulesCount = rulesCount,
            logsCount = logsCount,
            pendingSyncCount = getPendingSyncCount()
        )
    }

    @Synchronized
    fun exportBackupJson(): String {
        val root = JSONObject()
        root.put("app", "SpendFlow")
        root.put("version", 1)
        root.put("exported_at", Instant.now().toString())

        val txArray = JSONArray()
        readableDatabase.rawQuery("SELECT * FROM transactions WHERE deleted = 0 ORDER BY occurred_at_ms DESC", null).use { c ->
            while (c.moveToNext()) {
                val r = readRow(c)
                txArray.put(
                    JSONObject().apply {
                        put("id", r.id)
                        put("amount", r.amount)
                        put("currency", r.currency)
                        put("merchant", r.merchant)
                        put("upi_id", r.upiId)
                        put("category", r.category)
                        put("source", r.source)
                        put("app_name", r.appName)
                        put("payment_method", r.paymentMethod)
                        put("note", r.note)
                        put("occurred_at_ms", r.occurredAtMs)
                        put("occurred_at_iso", r.occurredAtIso)
                        put("fingerprint", r.fingerprint)
                        put("status", r.status)
                        put("raw_text", PrivacyRedactor.redact(r.rawText))
                        put("trashed", r.trashed)
                        put("trashed_at_ms", r.trashedAtMs)
                    }
                )
            }
        }
        root.put("transactions", txArray)

        val rulesArray = JSONArray()
        for (rule in getRules()) {
            rulesArray.put(
                JSONObject().apply {
                    put("pattern", rule.pattern)
                    put("category", rule.category)
                    put("updated_at_ms", rule.updatedAtMs)
                }
            )
        }
        root.put("merchant_rules", rulesArray)
        return root.toString(2)
    }

    @Synchronized
    fun importBackupJson(jsonText: String): Pair<Int, Int> {
        val root = JSONObject(jsonText)
        val db = writableDatabase
        var txImported = 0
        var rulesImported = 0

        val txArray = root.optJSONArray("transactions") ?: JSONArray()
        for (i in 0 until txArray.length()) {
            val o = txArray.getJSONObject(i)
            val id = o.optString("id", UUID.randomUUID().toString())
            val fp = o.optString("fingerprint", id)
            val exists = db.rawQuery(
                "SELECT id FROM transactions WHERE id = ? OR fingerprint = ? LIMIT 1",
                arrayOf(id, fp)
            ).use { c -> c.moveToFirst() }
            if (exists) continue

            val cv = ContentValues().apply {
                put("id", id)
                put("amount", o.getDouble("amount"))
                put("currency", o.optString("currency", "INR"))
                put("merchant", o.optString("merchant", "Expense"))
                put("upi_id", o.optString("upi_id", ""))
                put("utr", o.optString("utr", ""))
                put("category", o.optString("category", "Other"))
                put("source", o.optString("source", "manual"))
                put("app_name", o.optString("app_name", ""))
                put("payment_method", o.optString("payment_method", "UPI"))
                put("note", o.optString("note", ""))
                put("occurred_at_ms", o.optLong("occurred_at_ms", System.currentTimeMillis()))
                put("occurred_at_iso", o.optString("occurred_at_iso", Instant.now().toString()))
                put("fingerprint", fp)
                put("status", o.optString("status", "confirmed"))
                put("raw_text", o.optString("raw_text", ""))
                put("synced", 0)
                put("deleted", 0)
                put("trashed", if (o.optBoolean("trashed", false)) 1 else 0)
                put("trashed_at_ms", o.optLong("trashed_at_ms", 0L))
            }
            db.insert("transactions", null, cv)
            txImported++
        }

        val rulesArray = root.optJSONArray("merchant_rules") ?: JSONArray()
        for (i in 0 until rulesArray.length()) {
            val r = rulesArray.getJSONObject(i)
            val pattern = CategoryClassifier.normalizePattern(r.optString("pattern", ""))
            val cat = r.optString("category", "")
            if (pattern.length >= 2 && cat.isNotBlank()) {
                val cv = ContentValues().apply {
                    put("pattern", pattern)
                    put("category", cat)
                    put("updated_at_ms", r.optLong("updated_at_ms", System.currentTimeMillis()))
                }
                db.insertWithOnConflict("merchant_rules", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                rulesImported++
            }
        }
        ExpenseEvents.notifyChanged()
        return txImported to rulesImported
    }

    companion object {
        @Volatile
        private var instance: ExpenseDatabase? = null

        fun get(context: Context): ExpenseDatabase {
            return instance ?: synchronized(this) {
                instance ?: ExpenseDatabase(context).also { instance = it }
            }
        }
    }
}
