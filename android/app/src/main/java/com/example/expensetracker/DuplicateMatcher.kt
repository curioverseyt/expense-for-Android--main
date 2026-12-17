package com.example.expensetracker

import java.util.Locale
import kotlin.math.abs

/**
 * Pure Kotlin deduplication rules shared by [ExpenseDatabase] and unit tests so duplicate
 * SMS/notification/Autopay alerts merge reliably without suppressing distinct payments.
 */
object DuplicateMatcher {

    private val DLT_SENDER_PREFIX = Regex("^[a-z]{2}-[a-z0-9-]{3,14}\\s+")
    private val SETTLEMENT_KEYWORDS = Regex(
        "(?i)\\b(autopay|bill\\s+payment|fetch\\s+and\\s+pay|bbps|mandate|standing\\s+instruction|billdesk)\\b"
    )
    private val GENERIC_MERCHANTS = setOf(
        "expense", "payment", "upi", "upi / bank", "cash", "manual", "bank", "other", "transfer"
    )

    fun normalizeAlertText(rawText: String): String {
        val noPrefix = rawText.trim().lowercase(Locale.ROOT)
            .replace(DLT_SENDER_PREFIX, "")
            .trim()
        return noPrefix.replace(Regex("[^a-z0-9]"), "")
    }

    fun isSameAlertContent(rawA: String, rawB: String): Boolean {
        val normA = normalizeAlertText(rawA)
        val normB = normalizeAlertText(rawB)
        if (normA.length < 24 || normB.length < 24) return false
        val compareLen = minOf(normA.length, normB.length, 72)
        if (compareLen < 24) return false
        return normA.substring(0, compareLen) == normB.substring(0, compareLen)
    }

    fun merchantsMatch(m1: String, m2: String): Boolean {
        val a = m1.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        val b = m2.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (a.length < 4 || b.length < 4) return false
        if (a in GENERIC_MERCHANTS || b in GENERIC_MERCHANTS) return false
        if (a.contains(b) || b.contains(a)) return true
        val wordsA = a.split(' ').filter { it.length >= 4 && it != "bank" && it != "card" && it != "india" }
        val wordsB = b.split(' ').filter { it.length >= 4 && it != "bank" && it != "card" && it != "india" }
        return wordsA.count { it in wordsB } >= 2
    }

    fun shouldMergeSameAmount(
        existingAmount: Double,
        existingMerchant: String,
        existingUtr: String,
        existingSource: String,
        existingOccurredAtMs: Long,
        existingRawText: String,
        incomingAmount: Double,
        incomingMerchant: String,
        incomingUtr: String,
        incomingSource: String,
        incomingOccurredAtMs: Long,
        incomingRawText: String
    ): Boolean {
        if (abs(existingAmount - incomingAmount) >= 0.01) return false

        val timeDiffMs = abs(incomingOccurredAtMs - existingOccurredAtMs)
        val hasConflictingUtr = existingUtr.isNotBlank() && incomingUtr.isNotBlank() && existingUtr != incomingUtr

        // 1. Exact/prefix content mirror (e.g. direct SMS + Google Messages notification or re-posted shade alert within 24h)
        if (!hasConflictingUtr && timeDiffMs <= 86_400_000L && isSameAlertContent(existingRawText, incomingRawText)) {
            return true
        }

        // 2. Cross-channel mirror (e.g. UPI app notification + Bank SMS) or near-simultaneous within 3 minutes
        if (!hasConflictingUtr && timeDiffMs <= 180_000L) {
            val isDifferentChannel = (existingSource == "notification") != (incomingSource == "notification")
            val isNearSimultaneous = timeDiffMs <= 15_000L
            if (isDifferentChannel || isNearSimultaneous) return true
        }

        // 3. Delayed BBPS / Autopay / fractional-amount biller settlement confirmation within 12 hours for the same merchant
        if (timeDiffMs <= 43_200_000L && merchantsMatch(existingMerchant, incomingMerchant)) {
            val isFractionalBill = existingAmount % 1.0 > 0.001
            if (SETTLEMENT_KEYWORDS.containsMatchIn(existingRawText) ||
                SETTLEMENT_KEYWORDS.containsMatchIn(incomingRawText) ||
                (!hasConflictingUtr && isFractionalBill)
            ) {
                return true
            }
        }

        return false
    }
}
