package com.example.expensetracker

import android.content.Context
import java.security.MessageDigest
import java.util.Locale

data class StatementImportResult(
    val added: Int,
    val skippedDuplicates: Int,
    val ignoredLines: Int
)

object StatementImporter {

    fun importTextOrCsv(context: Context, rawContent: String): StatementImportResult {
        val db = ExpenseDatabase.get(context)
        val rules = db.getRulesMap()
        val lines = rawContent.lines().map { it.trim() }.filter { it.length >= 4 }

        var added = 0
        var dupes = 0
        var ignored = 0

        for ((index, line) in lines.withIndex()) {
            // Skip common CSV headers
            if (index == 0 && Regex("(?i)\\b(date|narration|description|particulars|debit|amount)\\b").containsMatchIn(line) &&
                !Regex("\\d+\\.\\d{2}").containsMatchIn(line)
            ) {
                continue
            }

            // 1. Try full natural alert parser first
            val natural = TransactionParser.parse(text = line, packageName = "", sender = "Statement")
            if (natural != null) {
                val cls = CategoryClassifier.classify(natural.merchant, natural.upiId, natural.rawText, rules)
                val fp = sha256("stmt|${natural.amount}|${natural.merchant.lowercase(Locale.ROOT)}|${line.lowercase(Locale.ROOT)}")
                when (db.insertOrMergeCaptured(natural, cls, "bank_alert", fp)) {
                    is CaptureSaveResult.Inserted -> added++
                    is CaptureSaveResult.Merged, CaptureSaveResult.Duplicate -> dupes++
                }
                continue
            }

            // 2. Fallback: CSV or statement row like "11/12/2026, Swiggy Order, 45.00" or "Amazon Pay - Chai Point - ₹30"
            val csvParsed = parseTabularRow(line)
            if (csvParsed != null) {
                val (amt, merchant) = csvParsed
                val parsed = ParsedExpense(
                    amount = amt,
                    merchant = merchant,
                    upiId = "",
                    utr = "",
                    appName = detectAppHint(line),
                    paymentMethod = if ("upi lite" in line.lowercase(Locale.ROOT)) "UPI Lite" else "UPI",
                    occurredAtMs = System.currentTimeMillis(),
                    rawText = PrivacyRedactor.redact(line).take(500)
                )
                val cls = CategoryClassifier.classify(merchant, "", line, rules)
                val fp = sha256("stmt_csv|$amt|${merchant.lowercase(Locale.ROOT)}|${line.lowercase(Locale.ROOT)}")
                when (db.insertOrMergeCaptured(parsed, cls, "bank_alert", fp)) {
                    is CaptureSaveResult.Inserted -> added++
                    is CaptureSaveResult.Merged, CaptureSaveResult.Duplicate -> dupes++
                }
            } else {
                ignored++
            }
        }

        if (added > 0) {
            SyncManager.syncAsync(context)
        }
        return StatementImportResult(added, dupes, ignored)
    }

    private fun parseTabularRow(line: String): Pair<Double, String>? {
        val lower = line.lowercase(Locale.ROOT)
        if (Regex("\\b(cr|credit|credited|refund|cashback|received|opening balance|closing balance)\\b").containsMatchIn(lower) &&
            !Regex("\\b(dr|debit|debited|paid|spent)\\b").containsMatchIn(lower)
        ) {
            return null
        }
        // Look for ₹/Rs/INR amount or trailing decimal amount
        val amtMatch = Regex("(?i)(?:₹|INR|Rs\\.?)\\s*([0-9,]+(?:\\.[0-9]{1,2})?)").find(line)
            ?: Regex("\\b([0-9]{1,6}(?:\\.[0-9]{1,2}))\\b").findAll(line).lastOrNull()
            ?: return null
        val amount = amtMatch.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0 || amount > 10_000_000.0) return null

        val parts = line.split(',', '\t', '|')
            .map { it.trim(' ', '"', '\'') }
            .filter { it.isNotBlank() && !Regex("^\\d{1,4}[-/]\\d{1,2}[-/]\\d{2,4}$").matches(it) }
            .filter { !Regex("^(?:₹|INR|Rs\\.?)?\\s*[0-9,]+(?:\\.[0-9]{1,2})?$").matches(it) }
            .filter { it.lowercase(Locale.ROOT) !in setOf("dr", "cr", "debit", "credit", "upi", "success", "paid") }

        val merchant = parts.firstOrNull()?.take(42) ?: "Imported expense"
        return amount to merchant
    }

    private fun detectAppHint(line: String): String {
        val lower = line.lowercase(Locale.ROOT)
        return when {
            "amazon pay" in lower || "apay" in lower -> "Amazon Pay"
            "google pay" in lower || "gpay" in lower -> "Google Pay"
            "phonepe" in lower -> "PhonePe"
            "paytm" in lower -> "Paytm"
            else -> "Statement Import"
        }
    }

    private fun sha256(s: String): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
