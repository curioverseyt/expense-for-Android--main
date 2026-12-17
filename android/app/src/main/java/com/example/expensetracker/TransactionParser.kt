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

data class ParseAttemptResult(
    val expense: ParsedExpense? = null,
    val ignoreReason: String = ""
)

object TransactionParser {

    val SUPPORTED_PAYMENT_PACKAGES: Map<String, String> = mapOf(
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.google.android.apps.nbu.paisa.merchant" to "Google Pay",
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
        "in.gokiwi.kiwitpap" to "Kiwi",
        "in.gokiwi.app" to "Kiwi",
        "com.gokiwi.kiwi" to "Kiwi",
        "com.epifi.paisa" to "Fi",
        "indwin.c3.shareapp" to "Slice",
        "com.naviapp" to "Navi",
        "money.super.payments" to "Super.money",
        "com.popclub.app" to "POP UPI",
        "club.pop.app" to "POP UPI",
        "com.tatadigital.tcp" to "Tata Neu",
        "com.mobikwik_new" to "MobiKwik",
        "com.freecharge.android" to "Freecharge",
        "com.myairtelapp" to "Airtel Thanks",
        "com.samsung.android.spay" to "Samsung Pay",
        "com.hdfc.payzapp" to "PayZapp",
        "com.enstage.wibmo.hdfc" to "PayZapp",
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.csam.icici.bank.imobile" to "ICICI iMobile",
        "com.sbi.lotusintouch" to "SBI YONO",
        "com.sbi.SBIFreedomPlus" to "SBI YONO Lite",
        "com.sbi.upi" to "BHIM SBI Pay",
        "com.hdfc.hdfcbank" to "HDFC Bank",
        "com.axis.mobile" to "Axis Mobile",
        "com.msf.kbank.mobile" to "Kotak Bank",
        "com.kotak811mobilebankingapp.instabanking" to "Kotak811",
        "com.kotak.bank" to "Kotak Bank",
        "com.bob.ubanking" to "Bank of Baroda",
        "com.Version1" to "Bank of Baroda",
        "com.infrasoft.uboi" to "Union Bank",
        "com.canarabank.mobility" to "Canara Bank",
        "com.fss.pnbpsp" to "PNB UPI",
        "com.idfcfirstbank.optimus" to "IDFC First",
        "com.federalbank.fedmobile" to "Federal Bank",
        "com.indusind.mobile" to "IndusInd Bank",
        "com.fss.indus" to "IndusInd Bank",
        "in.co.yesbank.yesmobile" to "Yes Bank",
        "com.dbs.in.digibank" to "DBS Bank",
        "com.aubank.au0101" to "AU Bank",
        "com.jio.myjio" to "JioPay"
    )

    val SMS_NOTIFICATION_PACKAGES: Set<String> = setOf(
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.miui.sms",
        "com.oneplus.mms",
        "com.coloros.mms",
        "com.oplus.mms",
        "com.vivo.message",
        "com.sonyericsson.conversations",
        "com.microsoft.android.smsorganizer",
        "com.truecaller",
        "com.textra",
        "org.fossify.messages"
    )

    val KNOWN_UPI_APP_NAMES: Set<String> = setOf(
        "Google Pay", "PhonePe", "PhonePe Business", "Paytm", "Paytm Business",
        "BHIM", "Amazon Pay", "CRED", "WhatsApp Pay", "FamPay", "Jupiter",
        "Kiwi", "Fi", "Slice", "Navi", "Super.money", "POP UPI", "Tata Neu",
        "MobiKwik", "Freecharge", "Airtel Thanks", "Samsung Pay", "PayZapp"
    )

    val EMAIL_CLIENT_PACKAGES: Set<String> = setOf(
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.yahoo.mobile.client.android.mail"
    )

    private val HARD_IGNORE_PATTERNS = listOf(
        "OTP / PIN" to Regex("(?i)(?<!share\\s)(?<!disclose\\s)\\b(otp\\s+(?:is|for|to|:)|one time password|verification code|cvv\\s+(?:is|:)|mpin\\s+(?:is|:)|enter\\s+(?:your\\s+)?upi\\s+pin)\\b"),
        "Payment request" to Regex("(?i)\\b(has requested|is requesting|requesting|collect request|requested\\s+(?:₹|rs\\.?|inr)|approve request|payment request)\\b"),
        "Failed/Cancelled" to Regex("(?i)\\b(failed|declined|unsuccessful|cancelled|canceled|not completed|expired|timed out|reversed|insufficient balance|could not be processed)\\b"),
        "Bill due / reminder" to Regex(
            "(?i)\\b(?:bill\\s+(?:is\\s+)?generated|e-?bill\\s+(?:is\\s+)?(?:ready|generated|available)|is\\s+due\\b|bill\\s+(?:is\\s+)?due|(?:payment|amount|total|min(?:imum)?|card|emi|recharge|postpaid|electricity|broadband)\\s+(?:bill\\s+)?(?:of\\s+(?:₹|rs\\.?|inr)\\s*[0-9,.]+\\s+)?(?:is\\s+)?due|due\\s+(?:on|by|date|today|tomorrow|soon|in\\s+\\d+)|overdue|past\\s+due|upcoming\\s+(?:bill|payment|autopay)|bill\\s+reminder|payment\\s+reminder|tap\\s+to\\s+pay|click\\s+to\\s+pay|pay\\s+(?:now|bill|before|by|today)|for\\s+uninterrupted\\s+service|avoid\\s+late\\s+fee|ignore\\s+if\\s+(?:you(?:'ve|\\s+have)?\\s+)?already\\s+paid|statement\\s+(?:is\\s+)?generated|e-?statement|will\\s+be\\s+(?:auto[- ]?)?debited|to\\s+be\\s+debited|autopay\\s+scheduled|auto[- ]?debit\\s+scheduled)\\b"
        ),
        "Promo/Reminder" to Regex("(?i)\\b(pre-approved|apply now|flat \\d+% off|offer valid|unsubscribe)\\b"),
        "Chat / media" to Regex(
            "(?i)(?:\\b(?:sent|received|forwarded|deleted)\\s+(?:a|an|\\d+)\\s+(?:photo|photos|image|images|pic|pics|picture|pictures|video|videos|gif|gifs|sticker|stickers|file|files|doc|docs|document|documents|voice(?:\\s+message|\\s+note)?|audio|message|messages|contact|contacts|location|reel|reels|status)\\b|\\b(?:missed\\s+(?:voice|video)\\s+call|new\\s+messages?|this\\s+message\\s+was\\s+deleted|waiting\\s+for\\s+this\\s+message)\\b)"
        ),
        "News / social post" to Regex(
            "(?i)\\b(?:suggested\\s+post|based\\s+on\\s+your\\s+activity|linkedin|revenue|profitability|startups?|investors?|market\\s+expansion|in\\s+fy\\d{2}|guide\\s+to\\s+creating|liked\\s+your\\s+post|commented\\s+on|reposted)\\b"
        ),
        "Merchant receipt" to Regex(
            "(?i)\\b(?:payment\\s+receipt|e-?receipt|receipt\\s+(?:is\\s+)?attached|thank\\s+you\\s+for\\s+(?:choosing|your\\s+payment|paying)|we\\s+(?:have|'ve)\\s+received\\s+your\\s+payment|payment\\s+(?:has\\s+been|is)\\s+received|received\\s+payment\\s+of|exclusive\\s+jurisdiction\\s+of|jurisdiction\\s+of\\s+[a-z]+\\s+courts)\\b"
        )
    )

    private val INCOMING_OR_REWARD_PATTERNS = listOf(
        "Incoming credit" to Regex("(?i)\\b(paid you|sent you|received\\s+(?:₹|rs\\.?|inr|payment|money)|received\\s+from|money received|cashback received|cashback credited|your cashback of|refund(?:ed)?\\s+(?:of|to)?\\s*(?:₹|rs\\.?|inr)|(?:credited|transferred|deposited|paid|sent)\\s+(?:to|into|in)\\s+your\\b|your\\s+(?:a/c|acct|account|wallet|bank\\s+a/c)\\s+(?:no\\.?\\s*)?[x*\\d]*\\s*(?:has\\s+been|is|was)?\\s*(?:credited|deposited)|added to (?:your\\s+)?(?:wallet|apay\\s+balance|amazon\\s+pay\\s+balance)|loaded\\s+(?:into|to|in)\\s+your\\s+wallet)\\b"),
        "Reward/Scratch card" to Regex("(?i)\\b(win up ?to|cashback up ?to|scratch card|reward unlocked|you won a reward|earned as part of|earned\\s+\\d+\\s+(?:jewels|kiwis|kcoins|coins))\\b")
    )

    private val STRONG_OUTGOING_DEBIT = Regex(
        "(?i)\\b(?:has\\s+been\\s+debited|is\\s+debited|balance\\s+is\\s+debited|wallet\\s+(?:is|has\\s+been)\\s+debited|debited\\s+(?:from|for|by|with|via|to)|deducted\\s+(?:from|for|by|with)|debit\\s+of\\s+(?:₹|rs\\.?|inr)|dr\\.?\\s+(?:from|by|for|to)|you\\s+paid|you\\s+sent|you\\s+spent|amt\\s+sent|spent\\s+(?:on|at|via|using)|paid\\s+(?:₹|rs\\.?|inr)|paid\\s+using|sent\\s+(?:₹|rs\\.?|inr)|payment\\s+of\\s+(?:₹|rs\\.?|inr)?\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+(?:to|at|for|towards|successful|is\\s+successful)|money\\s+transfer\\s+of\\s+(?:₹|rs\\.?|inr))\\b|(?i)(?:₹|INR|Rs\\.?)\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+(?:paid|debited|deducted|spent|sent|transferred|dr)\\b"
    )

    private val EXPENSE_KEYWORDS = Regex(
        "(?i)\\b(debited|debit of|debit txn|deducted|paid|payment of|payment to|spent|purchase|sent|transferred|trf|withdrawn|w/d|wdl|amt sent|amt dr|dr\\.?\\s*(?:from|by|for|to|of|:|rs|inr|₹)|money sent|you paid|you sent|you spent|money transfer of)\\b|(?i)(?:₹|INR|Rs\\.?)\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+(?:has\\s+been\\s+)?dr\\b"
    )

    private val PAYMENT_APP_SUCCESS_FALLBACK = Regex(
        "(?i)\\b(?:transaction|payment|transfer|upi\\s+payment)\\s+(?:is\\s+|of\\s+(?:₹|rs\\.?|inr)\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+)?(?:to|at|towards|for)?[^\\n]{0,40}\\bsuccessful\\b|\\bsuccessful\\b[^\\n]{0,25}(?:₹|rs\\.?|inr)"
    )

    private val AMOUNT_REGEX_LIST = listOf(
        Regex("(?i)(?:₹|INR|Rs\\.?)\\s*([0-9]{1,3}(?:,[0-9]{2,3})+(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)(?![0-9])(?!\\s*(?:crore|lakh|lac|million|billion|trillion)\\b)"),
        Regex("(?i)(?:debited(?:\\s+by|\\s+for|\\s+with|\\s+of)?|deducted(?:\\s+by|\\s+for|\\s+with)?|debit\\s+of|dr\\.?\\s*(?:by|for|of|:)|paid|payment\\s+of|spent|sent|transferred)\\s*(?:₹|INR|Rs\\.?)\\s*([0-9]{1,3}(?:,[0-9]{2,3})+(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)(?![0-9])(?!\\s*(?:crore|lakh|lac|million|billion|trillion)\\b)"),
        Regex("(?i)(?:debited(?:\\s+by|\\s+for|\\s+with|\\s+of)?|deducted(?:\\s+by|\\s+for|\\s+with)?|debit\\s+of|dr\\.?\\s*(?:by|for|of|:)|paid|payment\\s+of|spent|transferred)\\s+([0-9]{1,3}(?:,[0-9]{2,3})+(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)(?![0-9])(?!\\s*[-/]\\s*\\d)(?!\\s*(?:crore|lakh|lac|million|billion|trillion|photos?|images?|pics?|videos?|gifs?|stickers?|files?|docs?|documents?|messages?|msgs?|times?|mins?|minutes?|hrs?|hours?|days?|weeks?|months?|years?|km|%|items?)\\b)")
    )

    private val UPI_ID_REGEX = Regex(
        "(?i)\\b([a-z0-9._-]{2,}@(?:ok[a-z]+|ybl|ibl|axl|paytm|pt[a-z]+|icici|hdfcbank|sbi|axisbank|kotak|apl|rapl|yapl|goaxb|kiwiyesbank|kiwi|jupiteraxis|fampay|slice|naviaxis|superyes|supermoney|yescred|cred|yespop|tapicici|fkaxis|upi|barodampay|bankofbaroda|cnrb|indus|federal|aubank|yesbank|hsbc|wa[a-z]+|freecharge|ikwik|airtel|jio|postbank|idfcbank|citi|dbs|boi|pnb|uco|mahb|cbin|tmb|kvb|sib|ippb|pinelabs|razorpay|cashfree|juspay))\\b"
    )

    private val TO_VPA_REGEX = Regex("(?i)\\b(?:cr\\.?\\s+to|to\\s+vpa|to)\\s+([a-z0-9._-]{2,}@[a-z0-9]{2,20})\\b")

    private val VPA_EXPLICIT_REGEX = Regex("(?i)\\bvpa\\s+([a-z0-9._-]{2,}@[a-z0-9]+)\\b")

    private val NPCI_SLASH_UTR_REGEX = Regex("(?i)\\b(?:UPI|IMPS|NEFT)/(?:P2A|P2M|P2P|P2V|CR|DR)/([0-9]{12})(?:/|\\b)")

    private val UTR_REGEX = Regex(
        "(?i)\\b(?:utr|upi\\s*ref(?:\\s*no)?|ref(?:erence)?\\s*(?:no\\.?|number)?(?:\\s+is)?|rrn|txn\\s*id|transaction\\s*(?:id|no\\.?|number|ref))[:.\\s/-]*([0-9]{12})\\b"
    )

    private val GENERIC_APP_TITLES = setOf(
        "google pay", "gpay", "phonepe", "paytm", "bhim", "amazon pay", "cred",
        "whatsapp", "fampay", "jupiter", "jupiter money", "kiwi", "gokiwi", "fi",
        "slice", "navi", "super.money", "pop upi", "tata neu", "payzapp",
        "mobikwik", "freecharge", "payment successful", "transaction alert",
        "transaction successful", "upi payment", "money debited", "payment alert",
        "messages", "google messages", "messaging", "gmail", "outlook"
    )

    fun isSupportedPaymentPackage(packageName: String): Boolean {
        return packageName in SUPPORTED_PAYMENT_PACKAGES
    }

    fun isSmsPackage(packageName: String): Boolean {
        return packageName in SMS_NOTIFICATION_PACKAGES
    }

    fun isEmailPackage(packageName: String): Boolean {
        return packageName in EMAIL_CLIENT_PACKAGES
    }

    fun looksLikeExpenseAlert(text: String): Boolean {
        if (text.isBlank()) return false
        if (HARD_IGNORE_PATTERNS.any { it.second.containsMatchIn(text) }) return false
        val hasStrongDebit = STRONG_OUTGOING_DEBIT.containsMatchIn(text)
        if (!hasStrongDebit && INCOMING_OR_REWARD_PATTERNS.any { it.second.containsMatchIn(text) }) return false
        val hasExpenseWord = EXPENSE_KEYWORDS.containsMatchIn(text)
        val hasCurrency = Regex("(?i)(₹|INR|Rs\\.?)").containsMatchIn(text)
        return hasExpenseWord && (hasCurrency || hasStrongDebit)
    }

    fun parseDetailed(
        title: String = "",
        text: String = "",
        bigText: String = "",
        packageName: String = "",
        sender: String = "",
        occurredAtMs: Long = System.currentTimeMillis()
    ): ParseAttemptResult {
        val combined = listOf(title, text, bigText)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (combined.isBlank()) return ParseAttemptResult(ignoreReason = "Empty text")

        for ((label, regex) in HARD_IGNORE_PATTERNS) {
            if (regex.containsMatchIn(combined)) {
                return ParseAttemptResult(ignoreReason = "Ignored ($label)")
            }
        }

        val hasStrongDebit = STRONG_OUTGOING_DEBIT.containsMatchIn(combined)
        for ((label, regex) in INCOMING_OR_REWARD_PATTERNS) {
            if (regex.containsMatchIn(combined)) {
                // Only override if it's an explicit outgoing debit that happens to mention a secondary promo/credit
                if (!hasStrongDebit || label == "Incoming credit") {
                    return ParseAttemptResult(ignoreReason = "Ignored ($label)")
                }
            }
        }

        val isKnownPaymentApp = isSupportedPaymentPackage(packageName) &&
            packageName != "com.whatsapp" &&
            packageName != "com.whatsapp.w4b"
        if (!EXPENSE_KEYWORDS.containsMatchIn(combined) &&
            !(isKnownPaymentApp && PAYMENT_APP_SUCCESS_FALLBACK.containsMatchIn(combined))
        ) {
            return ParseAttemptResult(ignoreReason = "Ignored (no debit keyword)")
        }

        val hasCurrency = Regex("(?i)(?:₹|INR|Rs\\.?)").containsMatchIn(combined)
        if ((packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b") && !hasCurrency) {
            return ParseAttemptResult(ignoreReason = "Ignored (WhatsApp chat without currency)")
        }

        val amount = extractAmount(combined)
            ?: return ParseAttemptResult(ignoreReason = "Ignored (no amount found)")
        if (amount <= 0.0 || amount > 10_000_000.0) {
            return ParseAttemptResult(ignoreReason = "Ignored (amount out of range)")
        }

        val upiId = extractUpiId(combined)
        val utr = extractUtr(combined)
        val paymentMethod = detectPaymentMethod(combined, upiId, packageName)
        val bankSourceText = if (sender.isNotBlank()) "$sender $combined" else combined
        val hasAccountWord = Regex("(?i)\\b(?:a/c|acct|account)\\b").containsMatchIn(combined)
        if (!isKnownPaymentApp &&
            !hasStrongDebit &&
            paymentMethod == "Bank" &&
            !hasAccountWord &&
            detectBankIssuer(bankSourceText) == null
        ) {
            return ParseAttemptResult(ignoreReason = "Ignored (Merchant receipt / non-bank alert)")
        }
        val appName = detectAppName(packageName, sender, combined, upiId, paymentMethod)
        val merchant = extractMerchant(title, combined, upiId, appName)

        return ParseAttemptResult(
            expense = ParsedExpense(
                amount = amount,
                merchant = merchant,
                upiId = upiId,
                utr = utr,
                appName = appName,
                paymentMethod = paymentMethod,
                occurredAtMs = occurredAtMs,
                rawText = PrivacyRedactor.redact(combined).take(600)
            )
        )
    }

    fun parse(
        title: String = "",
        text: String = "",
        bigText: String = "",
        packageName: String = "",
        sender: String = "",
        occurredAtMs: Long = System.currentTimeMillis()
    ): ParsedExpense? {
        return parseDetailed(title, text, bigText, packageName, sender, occurredAtMs).expense
    }

    private fun extractUtr(text: String): String {
        return NPCI_SLASH_UTR_REGEX.find(text)?.groupValues?.get(1)
            ?: UTR_REGEX.find(text)?.groupValues?.get(1).orEmpty()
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
        val known = UPI_ID_REGEX.find(text)?.groupValues?.get(1)
        if (!known.isNullOrBlank()) return known.lowercase(Locale.ROOT)
        return TO_VPA_REGEX.find(text)?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    private fun detectBankIssuer(text: String): String? {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            Regex("\\bapay\\b").containsMatchIn(lower) || "amazon pay" in lower || "juspay" in lower -> "Amazon Pay"
            "yes bank" in lower || "yesbank" in lower || "yesbk" in lower -> "Yes Bank"
            "hdfc" in lower -> "HDFC Bank"
            "icici" in lower -> "ICICI Bank"
            "sbi card" in lower || "sbicard" in lower -> "SBI Card"
            Regex("\\bsbi\\b").containsMatchIn(lower) || "state bank" in lower || "sbiupi" in lower || "sbiinb" in lower || "sbibnk" in lower -> "SBI"
            "axis" in lower -> "Axis Bank"
            "kotak" in lower -> "Kotak Bank"
            "idfc" in lower -> "IDFC First"
            "indusind" in lower || "indus" in lower -> "IndusInd Bank"
            Regex("\\brbl\\b").containsMatchIn(lower) -> "RBL Bank"
            "federal" in lower || "fedbnk" in lower -> "Federal Bank"
            "au bank" in lower || "aubank" in lower -> "AU Bank"
            "onecard" in lower -> "OneCard"
            Regex("\\bamex\\b").containsMatchIn(lower) || "american express" in lower -> "Amex"
            Regex("\\bhsbc\\b").containsMatchIn(lower) -> "HSBC"
            "standard chartered" in lower || Regex("\\bscb\\b").containsMatchIn(lower) -> "Standard Chartered"
            Regex("\\bciti(?:bank)?\\b").containsMatchIn(lower) -> "Citibank"
            "bank of baroda" in lower || Regex("\\bbob\\b").containsMatchIn(lower) || "bobsms" in lower || "bobcard" in lower || "bobupi" in lower -> "Bank of Baroda"
            "canara" in lower -> "Canara Bank"
            Regex("\\bpnb\\b").containsMatchIn(lower) || "punjab national" in lower -> "PNB"
            "union bank" in lower || Regex("\\bubin\\b").containsMatchIn(lower) -> "Union Bank"
            Regex("\\bdbs\\b").containsMatchIn(lower) -> "DBS Bank"
            "bandhan" in lower -> "Bandhan Bank"
            Regex("\\bidbi\\b").containsMatchIn(lower) -> "IDBI Bank"
            else -> null
        }
    }

    private fun detectUpiAppFromTextOrVpa(combined: String, upiId: String): String? {
        val lower = combined.lowercase(Locale.ROOT)
        when {
            "amazon pay" in lower || Regex("\\bapay\\b").containsMatchIn(lower) || "juspay" in lower -> return "Amazon Pay"
            "google pay" in lower || Regex("\\bgpay\\b").containsMatchIn(lower) -> return "Google Pay"
            "phonepe" in lower -> return "PhonePe"
            "paytm" in lower -> return "Paytm"
            "whatsapp" in lower -> return "WhatsApp Pay"
            Regex("\\b(?:kiwi|gokiwi)\\b").containsMatchIn(lower) -> return "Kiwi"
            Regex("\\bjupiter\\b").containsMatchIn(lower) -> return "Jupiter"
            "super.money" in lower || "supermoney" in lower -> return "Super.money"
            "pop upi" in lower -> return "POP UPI"
            "tata neu" in lower -> return "Tata Neu"
            Regex("\\bcred\\b").containsMatchIn(lower) -> return "CRED"
            Regex("\\bbhim\\b").containsMatchIn(lower) -> return "BHIM"
            "fampay" in lower -> return "FamPay"
            Regex("\\bslice\\b").containsMatchIn(lower) -> return "Slice"
            Regex("\\bnavi\\b").containsMatchIn(lower) -> return "Navi"
            "mobikwik" in lower -> return "MobiKwik"
            "freecharge" in lower -> return "Freecharge"
            "payzapp" in lower -> return "PayZapp"
        }
        val handle = upiId.substringAfter('@', "").lowercase(Locale.ROOT)
        return when {
            handle.startsWith("ok") -> "Google Pay"
            handle in setOf("ybl", "ibl", "axl") -> "PhonePe"
            handle == "paytm" || handle.startsWith("pt") -> "Paytm"
            handle in setOf("apl", "rapl", "yapl") -> "Amazon Pay"
            handle.startsWith("wa") -> "WhatsApp Pay"
            handle in setOf("goaxb", "kiwiyesbank", "kiwi") -> "Kiwi"
            handle == "jupiteraxis" -> "Jupiter"
            handle in setOf("superyes", "supermoney", "fkaxis") -> "Super.money"
            handle in setOf("cred", "yescred") -> "CRED"
            handle == "yespop" -> "POP UPI"
            handle == "tapicici" -> "Tata Neu"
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

        if (paymentMethod.startsWith("UPI")) {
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
        val isUpiLite = Regex("(?i)\\bupi\\s*lite\\b").containsMatchIn(combined)

        return when {
            isCreditCard -> "Credit Card"
            isDebitCard -> "Debit Card"
            isGenericCard -> "Card"
            isUpiLite -> "UPI Lite"
            upiId.isNotBlank() ||
                "upi" in lower ||
                "apay wallet" in lower ||
                "phonepe wallet" in lower ||
                "paytm wallet" in lower ||
                "jupiter wallet" in lower ||
                "jupiter pot" in lower ||
                "kiwi" in lower ||
                "navi" in lower ||
                "gpay" in lower ||
                "google pay" in lower ||
                appHint in KNOWN_UPI_APP_NAMES -> "UPI"
            "netbanking" in lower || "net banking" in lower || "imps" in lower || "neft" in lower || "rtgs" in lower -> "Net Banking"
            else -> "Bank"
        }
    }

    private fun extractMerchant(title: String, combined: String, upiId: String, appName: String): String {
        // Strip bank security/helpline footers ("Not you? SMS BLOCKUPI ... to 919951860002 Axis Bank") and balance tails
        val textForMerchant = combined
            .replace(
                Regex("(?i)\\b(?:not\\s+you\\??|if\\s+not\\s+you\\??|sms\\s+block[a-z]*|to\\s+block|call\\s+1800\\d*|toll\\s*free|avl\\s*bal(?:ance)?|bal(?:ance)?\\s*(?:is|:)?\\s*(?:₹|inr|rs\\.?)|subject\\s+to\\b|exclusive\\s+jurisdiction\\b|thank\\s+you\\s+for\\b).*$"),
                ""
            )
            .trim()
            .ifBlank { combined }

        val merchantRegexes = listOf(
            // Axis/HDFC/ICICI/SBI NPCI slash formats: UPI/P2A/765150003466/MOHAMMED SHAMSHUDDI
            Regex("(?i)\\b(?:UPI|IMPS|NEFT)/(?:P2A|P2M|P2P|P2V|CR|DR)/[0-9]{6,20}/([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,45}?)(?=[/;\\n]|$)"),
            Regex("(?i)\\bInfo[:\\s]+(?:UPI/)?(?:[0-9]{6,20}/)?([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,45}?)(?=[/;\\n]|$)"),
            Regex("(?i)\\bUPI[-/]([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,40})[-/](?:[a-z0-9._-]+@[a-z0-9]+|[0-9]{9,15})"),
            // Verb-before-amount: "Paid ₹250 to Swiggy via Google Pay"
            Regex("(?i)(?:paid|sent|transferred|trf|spent|payment\\s+of)\\s+(?:₹|rs\\.?|inr)?\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+(?:to|at|towards)\\s+([A-Za-z0-9][A-Za-z0-9 .&'/_@-]{1,45}?)(?=\\s+(?:via|on|from|for|ref|upi|txn|avl|bal|using|with|a/c|acct|is\\s+successful|successful|earn|win)|\\s*[.;,!\\n|·•]|$)"),
            // Amount-before-verb: "₹250 paid to Swiggy via PhonePe"
            Regex("(?i)(?:₹|rs\\.?|inr)\\s*[0-9,]+(?:\\.[0-9]{1,2})?\\s+(?:paid|debited|spent|sent|transferred)\\s+(?:to|at|towards|for)\\s+([A-Za-z0-9][A-Za-z0-9 .&'/_@-]{1,45}?)(?=\\s+(?:via|on|from|for|ref|upi|txn|avl|bal|using|with|a/c|acct|is\\s+successful|successful|earn|win)|\\s*[.;,!\\n|·•]|$)"),
            Regex("(?i)\\bcr\\.?\\s+to\\s+([A-Za-z0-9][A-Za-z0-9 .&'/_@-]{1,45}?)(?=\\s+(?:via|on|from|for|ref|avl|bal)|\\s*[;,!\\n|·•]|\\.(?:\\s|$)|$)"),
            Regex("(?i)(?:trf\\s+to|transfer\\s+to|merchant[:\\s]+|paid\\s+at|spent\\s+at|towards|to\\s+vpa)\\s*([A-Za-z0-9][A-Za-z0-9 .&'/_@-]{1,45}?)(?=\\s+(?:via|on|from|for|ref|refno|upi|txn|credited|avl|bal|using|a/c|acct|dated|earn|win)|\\s*[.;,!\\n|·•]|$)"),
            Regex("(?i);\\s*([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,35})\\s+credited\\b"),
            Regex("(?i)\\b(?:to|at)\\s+([A-Za-z0-9][A-Za-z0-9 .&'_-]{1,40}?)(?=\\s+(?:via|through|on|from|for|ref|upi|txn|avl|bal|using|a/c|acct|earn|win|is\\s+successful|successful)|\\s*[.;,!\\n|·•]|$)")
        )

        for (regex in merchantRegexes) {
            val rawMatch = regex.find(textForMerchant)?.groupValues?.get(1)?.trim().orEmpty()
            val cleaned = cleanMerchantName(rawMatch)
            if (cleaned.isNotBlank() && !isNoiseMerchant(cleaned)) {
                return cleaned
            }
        }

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
            .replace(Regex("(?i)\\s+(via|through|using|upi|ref|txn).*$"), "")
            .trim(' ', '.', ',', '-', ':', ';', '/')
            .take(42)
    }

    private fun isNoiseMerchant(candidate: String): Boolean {
        val lower = candidate.lowercase(Locale.ROOT)
        return lower.length < 2 ||
            lower in setOf("upi", "vpa", "bank", "account", "a/c", "acct", "card", "your", "you", "hdfc", "icici", "sbi", "axis", "kotak", "apay", "wallet", "cust id", "receipt", "court", "courts", "jurisdiction") ||
            "blockupi" in lower || "helpline" in lower || "tollfree" in lower || "jurisdiction" in lower || "thank you" in lower ||
            Regex("^(?:xx|x|\\*)?\\d+.*").matches(lower) ||
            Regex("^(?:\\+?91|1800)\\d{6,}.*").matches(lower)
    }
}
