package com.example.expensetracker

import java.security.MessageDigest

/**
 * Strips or masks sensitive banking details (card last-4 digits, account numbers,
 * available bank balances, OTP/customer IDs, helpline numbers, and 9+ digit refs)
 * before alerts or logs are persisted or displayed.
 */
object PrivacyRedactor {

    private val SECURITY_FOOTER = Regex(
        "(?i)\\b(?:not\\s+you\\??|if\\s+not\\s+you\\??|if\\s+not\\s+u\\??|sms\\s+block[a-z]*|to\\s+block\\s+upi|to\\s+block\\s+card).*$"
    )
    private val BALANCE_MENTION = Regex(
        "(?i)\\b(?:(?:avl\\.?|available|clear|current|ledger|updated)\\s*(?:bal(?:ance)?|credit\\s*limit|limit|lmt)|bal(?:ance)?(?:\\s+(?:is|now|after\\s+\\w+))?)\\s*(?:is|:|of|=)?\\s*(?:₹|INR|Rs\\.?)?\\s*[0-9,]+(?:\\.[0-9]{1,2})?(?:\\s*(?:Cr|Dr))?"
    )
    private val ACCOUNT_NUMBER = Regex(
        "(?i)\\b(a/c|acct|account)\\s*(?:no\\.?|number|#)?\\s*[:.]?\\s*[x*•-]*\\d{2,18}\\b"
    )
    private val CARD_NUMBER = Regex(
        "(?i)\\b((?:credit|debit|rupay|visa|mastercard|amex)?\\s*card)\\s*(?:no\\.?|number|ending(?:\\s+with|\\s+in)?|#|:)?\\s*[x*•-]*\\d{2,6}\\b"
    )
    private val ENDING_DIGITS = Regex("(?i)\\bending(?:\\s+with|\\s+in)?\\s+[x*•-]*\\d{2,4}\\b")
    private val MASKED_DIGITS = Regex("(?i)(?:\\b(?:xx|x{2,})|\\*{1,6}|•{2,})\\d{2,8}\\b")
    private val CUST_ID = Regex("(?i)\\b(cust(?:omer)?\\s*id)\\s*[:.]?\\s*[a-z0-9]{4,}\\b")
    private val PHONE_OR_TOLLFREE = Regex("(?<!\\d)(?:\\+?91[-\\s]?[6-9]\\d{9}|1800\\d{4,8}|91\\d{10})(?!\\d)")
    private val LONG_DIGIT_REF = Regex("(?<!\\d)\\d{9,18}(?!\\d)")
    private val CARD_SUFFIX_IN_APP = Regex("\\s*••\\d{2,6}$")

    fun stripCardSuffix(appName: String): String {
        return appName.replace(CARD_SUFFIX_IN_APP, "").trim()
    }

    fun redact(text: String): String {
        if (text.isBlank()) return ""
        return text
            .replace(SECURITY_FOOTER, "[security notice masked]")
            .replace(BALANCE_MENTION, "Avl Bal: ₹****")
            .replace(ACCOUNT_NUMBER) { "${it.groupValues[1]} ****" }
            .replace(CARD_NUMBER) { "${it.groupValues[1]} ****" }
            .replace(ENDING_DIGITS, "ending ****")
            .replace(CUST_ID) { "${it.groupValues[1]} ****" }
            .replace(MASKED_DIGITS, "****")
            .replace(PHONE_OR_TOLLFREE, "****")
            .replace(LONG_DIGIT_REF, "****")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun hashUtr(utr: String): String {
        val clean = utr.trim()
        if (clean.isBlank()) return ""
        if (clean.startsWith("h:")) return clean
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("utr|$clean".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "h:${digest.take(24)}"
    }
}
