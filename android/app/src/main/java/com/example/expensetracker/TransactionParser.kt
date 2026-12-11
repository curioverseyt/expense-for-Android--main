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
        val paymentMethod = detectPaymentMethod(combined, upiId, packageName)
        val cardLast4 = if (paymentMethod.contains("Card", ignoreCase = true)) extractCardLast4(combined) else ""
        val baseAppName = detectAppName(packageName, sender, combined, upiId, paymentMethod)
        val appName = if (cardLast4.isNotBlank() && !baseAppName.contains(cardLast4)) {
            "$baseAppName ••$cardLast4"
        } else {
            baseAppName
        }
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

    private fun extractCardLast4(text: String): String {
        val patterns = listOf(
            Regex("(?i)(?:credit\\s*card|debit\\s*card|card|cc|dc)\\s*(?:no\\.?|ending(?:\\s+with)?|#|xx|x|\\*|•)?\\s*[x*•-]*(\\d{4})\\b"),
            Regex("(?i)(?:ending(?:\\s+with)?|xx|x|\\*|•{2,})(\\d{4})\\b")
        )
        for (p in patterns) {
            val m = p.find(text)?.groupValues?.get(1)
            if (!m.isNullOrBlank()) return m
        }
        return ""
    }

    private fun detectBankIssuer(text: String): String? {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            "yes bank" in lower || "yesbank" in lower || "yesbk" in lower -> "Yes Bank"
            "hdfc" in lower -> "HDFC Bank"
            "icici" in lower -> "ICICI Bank"
            "sbi card" in lower || "sbicard" in lower -> "SBI Card"
            Regex("\\bsbi\\b").containsMatchIn(lower) || "state bank" in lower -> "SBI"
            "axis" in lower -> "Axis Bank"
            "kotak" in lower -> "Kotak Bank"
            "idfc" in lower -> "IDFC First"
            "indusind" in lower || "indus" in lower -> "IndusInd Bank"
            "rbl" in lower -> "RBL Bank"
            "federal" in lower || "fedbnk" in lower -> "Federal Bank"
            "au bank" in lower || "aubank" in lower -> "AU Bank"
            "onecard" in lower -> "OneCard"
            "amex" in lower || "american express" in lower -> "Amex"
            "hsbc" in lower -> "HSBC"
            "standard chartered" in lower || Regex("\\bscb\\b").containsMatchIn(lower) -> "Standard Chartered"
            "citi" in lower -> "Citibank"
            "bank of baroda" in lower || Regex("\\bbob\\b").containsMatchIn(lower) -> "Bank of Baroda"
            "canara" in lower -> "Canara Bank"
            Regex("\\bpnb\\b").containsMatchIn(lower) || "punjab national" in lower -> "PNB"
            "union bank" in lower || "ubin" in lower -> "Union Bank"
            "dbs" in lower -> "DBS Bank"
            "bandhan" in lower -> "Bandhan Bank"
            "idbi" in lower -> "IDBI Bank"
            else -> null
        }
    }

    private fun detectUpiAppFromTextOrVpa(combined: String, upiId: String): String? {
        val lower = combined.lowercase(Locale.ROOT)
        when {
            "google pay" in lower || "gpay" in lower -> return "Google Pay"
            "phonepe" in lower -> return "PhonePe"
            "amazon pay" in lower -> return "Amazon Pay"
            "paytm" in lower -> return "Paytm"
            "whatsapp" in lower -> return "WhatsApp Pay"
            "cred" in lower -> return "CRED"
            "bhim" in lower -> return "BHIM"
            "super.money" in lower -> return "Super.money"
            "jupiter" in lower -> return "Jupiter"
            "fampay" in lower -> return "FamPay"
            "slice" in lower -> return "Slice"
            "navi" in lower -> return "Navi"
            "mobikwik" in lower -> return "MobiKwik"
            "freecharge" in lower -> return "Freecharge"
        }
        val handle = upiId.substringAfter('@', "").lowercase(Locale.ROOT)
        return when {
            handle.startsWith("ok") -> "Google Pay"
            handle in setOf("ybl", "ibl", "axl") -> "PhonePe"
            handle == "paytm" || handle.startsWith("pt") -> "Paytm"
            handle in setOf("apl", "rapl") -> "Amazon Pay"
            handle.startsWith("wa") -> "WhatsApp Pay"
            handle == "cred" -> "CRED"
            handle == "jupiteraxis" -> "Jupiter"
            handle == "fampay" -> "FamPay"
            handle == "naviaxis" -> "Navi"
            handle == "upi" -> "BHIM"
            else -> null
        }
    }

    private fun detectAppName(
        packageName: String,
        sender: String,
        combined: String,
        upiId: String,
        paymentMethod: String
    ): String {
        SUPPORTED_PAYMENT_PACKAGES[packageName]?.let { return it }

        // For UPI alerts received via SMS / Google Messages, detect the UPI app (GPay, PhonePe, Amazon Pay, Paytm...) first
        if (paymentMethod == "UPI") {
            detectUpiAppFromTextOrVpa(combined, upiId)?.let { return it }
        }

        if (sender.isNotBlank()) {
            val cleanSender = sender.replace(Regex("^[A-Z]{2}-"), "").trim()
            detectBankIssuer(cleanSender)?.let { return it }
            if (cleanSender.contains("PAYTM", ignoreCase = true)) return "Paytm"
            detectBankIssuer(combined)?.let { return it }
            return cleanSender.take(24)
        }
        detectBankIssuer(combined)?.let { return it }
        return detectUpiAppFromTextOrVpa(combined, upiId) ?: "UPI / Bank"
    }

    private fun detectPaymentMethod(combined: String, upiId: String, packageName: String): String {
        val lower = combined.lowercase(Locale.ROOT)
        val appHint = SUPPORTED_PAYMENT_PACKAGES[packageName].orEmpty()
        val isCreditCard = Regex("(?i)\\b(credit\\s*card|creditcard|credit\\s*a/c|c/c|cc|sbi\\s*card|onecard|amex|american\\s*express)\\b").containsMatchIn(combined)
        val isDebitCard = Regex("(?i)\\b(debit\\s*card|debitcard|debit\\s*a/c|d/c|dc|atm\\s*(?:wdl|withdrawn|cash)|pos\\s*(?:txn|purchase|spend))\\b").containsMatchIn(combined)
        val isGenericCard = Regex("(?i)(?:\\bcard\\s*(?:no\\.?|ending|#|xx|x|\\*|•)?\\s*[x*•]*\\d{2,4}|\\b(?:visa|mastercard|rupay)\\s*card\\b)").containsMatchIn(combined)

        return when {
            isCreditCard -> "Credit Card"
            isDebitCard -> "Debit Card"
            isGenericCard -> "Card"
            upiId.isNotBlank() || "upi" in lower || appHint in setOf(
                "Google Pay", "PhonePe", "Paytm", "BHIM", "Amazon Pay", "CRED",
                "WhatsApp Pay", "FamPay", "Jupiter", "Fi", "Slice", "Navi", "Super.money"
            ) -> "UPI"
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
