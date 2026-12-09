package com.example.expensetracker

import java.util.Locale

data class ParsedExpense(
    val amount: Double,
    val merchant: String,
    val upiId: String,
    val utr: String,
    val appName: String,
    val paymentMethod: String,
    val occurredAtMs: Long,
    val rawText: String
)

object TransactionParser {

    val SUPPORTED_PAYMENT_PACKAGES: Map<String, String> = mapOf(
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.phonepe.app" to "PhonePe",
        "com.phonepe.app.business" to "PhonePe Business",
        "net.one97.paytm" to "Paytm",
        "com.paytm.merchants" to "Paytm Business",
        "in.org.npci.upiapp" to "BHIM",
        "in.amazon.mShop.android.shopping" to "Amazon Pay",
        "com.dreamplug.androidapp" to "CRED",
        "com.whatsapp" to "WhatsApp Pay",
        "com.whatsapp.w4b" to "WhatsApp Pay",
        "com.fampay.in" to "FamPay",
        "money.jupiter" to "Jupiter",
        "com.epifi.paisa" to "Fi",
        "indwin.c3.shareapp" to "Slice",
        "com.naviapp" to "Navi",
        "money.super.payments" to "Super.money",
        "com.mobikwik_new" to "MobiKwik",
        "com.freecharge.android" to "Freecharge",
        "com.myairtelapp" to "Airtel Thanks",
        "com.samsung.android.spay" to "Samsung Pay",
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.csam.icici.bank.imobile" to "ICICI iMobile",
        "com.sbi.lotusintouch" to "SBI YONO",
        "com.sbi.SBIFreedomPlus" to "SBI YONO Lite",
        "com.axis.mobile" to "Axis Mobile",
        "com.msf.kbank.mobile" to "Kotak Bank",
        "com.kotak811mobilebankingapp.instabanking" to "Kotak811"
    )

    private val IGNORE_PATTERNS = listOf(
        Regex("(?i)\\b(otp|one time password|verification code|cvv|mpin|upi pin)\\b"),
        Regex("(?i)\\b(has requested|is requesting|requesting|collect request|requested\\s+(?:₹|rs\\.?|inr)|approve request|payment request)\\b"),
        Regex("(?i)\\b(failed|declined|unsuccessful|cancelled|canceled|not completed|expired|timed out)\\b"),
        Regex("(?i)\\b(win up ?to|cashback up ?to|scratch card|reward unlocked|pre-approved|apply now|flat \\d+% off|offer valid|due on|bill reminder)\\b"),
        Regex("(?i)\\b(paid you|sent you|received\\s+(?:₹|rs\\.?|inr|payment|money)|money received|cashback received|refund(?:ed)?\\s+(?:of|to)?\\s*(?:₹|rs\\.?|inr)|credited to your|has been credited|your (?:a/c|acct|account).*?credited)\\b")
    )

    private val EXPENSE_KEYWORDS = Regex(
        "(?i)\\b(debited|paid|payment of|payment to|spent|purchase|sent|transferred|trf|withdrawn|amt sent|money sent|you paid|you sent)\\b"
    )

    private val AMOUNT_REGEX_LIST = listOf(
        Regex("(?i)(?:₹|INR|Rs\\.?)\\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)"),
        Regex("(?i)(?:debited(?:\\s+by|\\s+for)?|paid|payment of|spent|sent|transferred)\\s*(?:₹|INR|Rs\\.?)?\\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)")
    )

    private val UPI_ID_REGEX = Regex(
        "(?i)\\b([a-z0-9._-]{2,}@(?:ok[a-z]+|ybl|ibl|axl|paytm|pt[a-z]+|icici|hdfcbank|sbi|axisbank|kotak|apl|rapl|jupiteraxis|fampay|slice|naviaxis|upi|barodampay|cnrb|indus|federal|aubank|yesbank|hsbc|wa[a-z]+|freecharge|ikwik|airtel|jio|postbank|idfcbank|citi|dbs))\\b"
    )

    private val VPA_EXPLICIT_REGEX = Regex("(?i)\\bvpa\\s+([a-z0-9._-]{2,}@[a-z0-9]+)\\b")

    private val UTR_REGEX = Regex("(?i)\\b(?:utr|upi\\s*ref(?:\\s*no)?|ref(?:\\s*no)?|rrn|txn\\s*id)[:.\\s/-]*([0-9]{12})\\b")

    private val GENERIC_APP_TITLES = setOf(
        "google pay", "gpay", "phonepe", "paytm", "bhim", "amazon pay", "cred",
        "whatsapp", "fampay", "jupiter", "fi", "slice", "navi", "super.money",
        "mobikwik", "freecharge", "payment successful", "transaction alert", "upi payment",
        "messages", "google messages", "messaging"
    )

    fun isSupportedPaymentPackage(packageName: String): Boolean {
        return packageName in SUPPORTED_PAYMENT_PACKAGES
    }

    fun looksLikeExpenseAlert(text: String): Boolean {
        if (text.isBlank()) return false
        if (IGNORE_PATTERNS.any { it.containsMatchIn(text) }) return false
        val hasExpenseWord = EXPENSE_KEYWORDS.containsMatchIn(text)
        val hasCurrency = Regex("(?i)(₹|INR|Rs\\.?)").containsMatchIn(text)
        return hasExpenseWord && (hasCurrency || Regex("(?i)(debited|spent|paid|sent)").containsMatchIn(text))
    }

    fun parse(
        title: String = "",
        text: String = "",
        bigText: String = "",
        packageName: String = "",
        sender: String = "",
        occurredAtMs: Long = System.currentTimeMillis()
    ): ParsedExpense? {
        val combined = listOf(title, text, bigText)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (combined.isBlank()) return null
        if (IGNORE_PATTERNS.any { it.containsMatchIn(combined) }) return null
        if (!EXPENSE_KEYWORDS.containsMatchIn(combined)) return null

        val amount = extractAmount(combined) ?: return null
        if (amount <= 0.0 || amount > 10_000_000.0) return null

        val upiId = extractUpiId(combined)
        val utr = extractUtr(combined)
        val appName = detectAppName(packageName, sender, combined)
        val paymentMethod = detectPaymentMethod(combined, upiId, appName)
        val merchant = extractMerchant(title, combined, upiId, appName)

        return ParsedExpense(
            amount = amount,
            merchant = merchant,
            upiId = upiId,
            utr = utr,
            appName = appName,
            paymentMethod = paymentMethod,
            occurredAtMs = occurredAtMs,
            rawText = combined.take(1000)
        )
    }

    private fun extractUtr(text: String): String {
        return UTR_REGEX.find(text)?.groupValues?.get(1).orEmpty()
    }

    private fun extractAmount(text: String): Double? {
        for (regex in AMOUNT_REGEX_LIST) {
            val match = regex.find(text) ?: continue
            val numeric = match.groupValues[1].replace(",", "")
            val parsed = numeric.toDoubleOrNull()
            if (parsed != null && parsed > 0.0) return parsed
        }
        return null
    }

    private fun extractUpiId(text: String): String {
        val explicit = VPA_EXPLICIT_REGEX.find(text)?.groupValues?.get(1)
        if (!explicit.isNullOrBlank()) return explicit.lowercase(Locale.ROOT)
        return UPI_ID_REGEX.find(text)?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    private fun detectAppName(packageName: String, sender: String, combined: String): String {
        SUPPORTED_PAYMENT_PACKAGES[packageName]?.let { return it }
        if (sender.isNotBlank()) {
            val cleanSender = sender.replace(Regex("^[A-Z]{2}-"), "").trim()
            return when {
                cleanSender.contains("HDFC", ignoreCase = true) -> "HDFC Bank"
                cleanSender.contains("ICICI", ignoreCase = true) -> "ICICI Bank"
                cleanSender.contains("SBI", ignoreCase = true) -> "SBI"
                cleanSender.contains("AXIS", ignoreCase = true) -> "Axis Bank"
                cleanSender.contains("KOTAK", ignoreCase = true) -> "Kotak Bank"
                cleanSender.contains("IDFC", ignoreCase = true) -> "IDFC First"
                cleanSender.contains("INDUS", ignoreCase = true) -> "IndusInd Bank"
                cleanSender.contains("PAYTM", ignoreCase = true) -> "Paytm"
                else -> cleanSender.take(24)
            }
        }
        val lower = combined.lowercase(Locale.ROOT)
        return when {
            "google pay" in lower || "gpay" in lower -> "Google Pay"
            "phonepe" in lower -> "PhonePe"
            "paytm" in lower -> "Paytm"
            "bhim" in lower -> "BHIM"
            "amazon pay" in lower -> "Amazon Pay"
            "cred" in lower -> "CRED"
            "hdfc" in lower -> "HDFC Bank"
            "icici" in lower -> "ICICI Bank"
            "sbi" in lower -> "SBI"
            "axis" in lower -> "Axis Bank"
            "kotak" in lower -> "Kotak Bank"
            else -> "UPI / Bank"
        }
    }

    private fun detectPaymentMethod(combined: String, upiId: String, appName: String): String {
        val lower = combined.lowercase(Locale.ROOT)
        return when {
            "credit card" in lower || "debit card" in lower || Regex("(?i)\\bcard\\s*(?:xx|x|\\*)?\\d{2,4}").containsMatchIn(combined) -> "Card"
            upiId.isNotBlank() || "upi" in lower || appName in setOf("Google Pay", "PhonePe", "Paytm", "BHIM", "Amazon Pay", "CRED", "WhatsApp Pay", "FamPay", "Jupiter", "Fi", "Slice", "Navi", "Super.money") -> "UPI"
            "netbanking" in lower || "net banking" in lower || "imps" in lower || "neft" in lower || "rtgs" in lower -> "Net Banking"
            else -> "Bank"
        }
    }

    private fun extractMerchant(title: String, combined: String, upiId: String, appName: String): String {
        val merchantRegexes = listOf(
            // "Paid ₹250 to Swiggy via UPI" / "Sent Rs. 500 to Ramesh Kumar on 08-12-26"
            Regex("(?i)(?:paid|sent|transferred|trf|spent)\\s+(?:₹|rs\\.?|inr)?\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+(?:to|at|towards)\\s+([A-Za-z0-9][A-Za-z0-9 .&'/_@-]{1,45}?)(?=\\s+(?:via|on|from|for|ref|upi|txn|avl|bal|using|with|a/c|acct|is\\s+successful)|[.;,\\n]|$)"),
            // "debited ... Info: UPI/Zomato" or "trf to SWIGGY Refno" or "at AMAZON PAY on"
            Regex("(?i)(?:trf\\s+to|transfer\\s+to|info:\\s*(?:upi/)?|merchant[:\\s]+|paid\\s+at|spent\\s+at|towards|to\\s+vpa)\\s*([A-Za-z0-9][A-Za-z0-9 .&'/_@-]{1,45}?)(?=\\s+(?:via|on|from|for|ref|refno|upi|txn|credited|avl|bal|using|a/c|acct|dated)|[.;,\\n]|$)"),
            // Fallback: "; ZOMATO credited"
            Regex("(?i);\\s*([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,35})\\s+credited\\b"),
            // General "to <Merchant>" or "at <Merchant>"
            Regex("(?i)\\b(?:to|at)\\s+([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,40}?)(?=\\s+(?:via|on|from|for|ref|upi|txn|avl|bal|using|a/c|acct)|[.;,\\n]|$)")
        )

        for (regex in merchantRegexes) {
            val rawMatch = regex.find(combined)?.groupValues?.get(1)?.trim().orEmpty()
            val cleaned = cleanMerchantName(rawMatch)
            if (cleaned.isNotBlank() && !isNoiseMerchant(cleaned)) {
                return cleaned
            }
        }

        // Check notification title (GPay/PhonePe often put the recipient name in title)
        val cleanTitle = cleanMerchantName(title)
        val looksLikeSmsSender = Regex("^[A-Za-z]{2}-[A-Za-z0-9-]+$").matches(cleanTitle)
        if (cleanTitle.isNotBlank() &&
            !looksLikeSmsSender &&
            cleanTitle.lowercase(Locale.ROOT) !in GENERIC_APP_TITLES &&
            !Regex("(?i)(?:₹|rs\\.?|inr)\\s*[0-9]").containsMatchIn(cleanTitle) &&
            !isNoiseMerchant(cleanTitle)
        ) {
            return cleanTitle
        }

        // Derive readable name from UPI ID if available (e.g. "swiggy@icici" -> "swiggy")
        if (upiId.isNotBlank()) {
            val handlePart = upiId.substringBefore('@')
                .replace(Regex("[._-]+"), " ")
                .trim()
            if (handlePart.length >= 2 && !handlePart.all { it.isDigit() }) {
                return handlePart.replaceFirstChar { it.titlecase(Locale.ROOT) }.take(40)
            }
            return upiId.take(40)
        }

        return appName
    }

    private fun cleanMerchantName(raw: String): String {
        return raw
            .replace(Regex("(?i)^(vpa|upi|mr\\.?|ms\\.?|m/s)\\s+"), "")
            .replace(Regex("(?i)\\s+(via|using|upi|ref|txn).*$"), "")
            .trim(' ', '.', ',', '-', ':', ';', '/')
            .take(42)
    }

    private fun isNoiseMerchant(candidate: String): Boolean {
        val lower = candidate.lowercase(Locale.ROOT)
        return lower.length < 2 ||
            lower in setOf("upi", "vpa", "bank", "account", "a/c", "acct", "card", "your", "you", "hdfc", "icici", "sbi", "axis", "kotak") ||
            Regex("^(?:xx|x|\\*)?\\d+$").matches(lower)
    }
}
