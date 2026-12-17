package com.example.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionParserTest {

    @Test
    fun parsesAxisBank5DigitUpiAmountAndSlashMerchant() {
        val sms = "INR 11000.00 debited A/c no. XX3997 12-12-26, 13:10:02 UPI/P2A/765150003466/MOHAMMED SHAMSHUDDI Not you? SMS BLOCKUPI Cust ID to 919951860002 Axis Bank"
        val res = TransactionParser.parse(text = sms, sender = "AD-AXISBK-S")
        assertNotNull(res)
        assertEquals(11000.0, res!!.amount, 0.01)
        assertEquals("MOHAMMED SHAMSHUDDI", res.merchant)
        assertEquals("765150003466", res.utr)
        assertEquals("UPI", res.paymentMethod)
        assertEquals("Axis Bank", res.appName)
    }

    @Test
    fun parsesAxisBank10743Without3DigitTruncation() {
        val sms = "AD-AXISBK-S INR 10743.00 debited A/c no. XX3997 12-12-26, 12:40:00 UPI/P2A/765150001122/RAMESH KUMAR Not you? SMS BLOCKUPI Cust ID to 919951860002 Axis Bank"
        val res = TransactionParser.parse(text = sms, packageName = "com.google.android.apps.messaging")
        assertNotNull(res)
        assertEquals(10743.0, res!!.amount, 0.01)
        assertEquals("RAMESH KUMAR", res.merchant)
        assertFalse(res.merchant.contains("919951860002"))
    }

    @Test
    fun parsesFederalBank10980Without3DigitTruncation() {
        val sms = "Debited Rs 10980.00 from a/c X9834 on 12Dec26 13:06 via UPI to MOHAMMED SH. Ref 763926933466.Bal Rs 0.13. Not you?Call 18004251199 -Federal Bank"
        val res = TransactionParser.parse(text = sms, sender = "AD-FEDBNK-S")
        assertNotNull(res)
        assertEquals(10980.0, res!!.amount, 0.01)
        assertEquals("MOHAMMED SH", res.merchant)
        assertEquals("763926933466", res.utr)
        assertEquals("Federal Bank", res.appName)
    }

    @Test
    fun ignoresCredPostpaidBillDueReminderNotification() {
        val notif = "mobile postpaid bill generated tap to pay ₹824.82 towards Airtel Postpaid for uninterrupted service. ignore if you've already paid."
        assertFalse(TransactionParser.looksLikeExpenseAlert(notif))
        val attempt = TransactionParser.parseDetailed(
            title = "CRED",
            text = notif,
            packageName = "com.dreamplug.androidapp"
        )
        assertNull(attempt.expense)
        assertTrue(attempt.ignoreReason.contains("Bill due"))
    }

    @Test
    fun parsesJupiterGpayPhonepeKiwiNaviWithTrailingRewards() {
        val jupiter = TransactionParser.parse(
            title = "Jupiter",
            text = "You spent ₹250 at Blinkit · Earned 5 Jewels",
            packageName = "money.jupiter"
        )
        assertNotNull(jupiter)
        assertEquals(250.0, jupiter!!.amount, 0.01)
        assertEquals("Jupiter", jupiter.appName)

        val gpay = TransactionParser.parse(
            title = "Payment successful",
            text = "₹180 paid to Chai Point · Win up to ₹50 cashback scratch card",
            packageName = "com.google.android.apps.nbu.paisa.user"
        )
        assertNotNull(gpay)
        assertEquals(180.0, gpay!!.amount, 0.01)
        assertEquals("Chai Point", gpay.merchant)
        assertEquals("Google Pay", gpay.appName)

        val phonepe = TransactionParser.parse(
            title = "PhonePe",
            text = "Payment of ₹420 to Metro Card successful",
            packageName = "com.phonepe.app"
        )
        assertNotNull(phonepe)
        assertEquals(420.0, phonepe!!.amount, 0.01)
        assertEquals("Metro Card", phonepe.merchant)
        assertEquals("PhonePe", phonepe.appName)

        val kiwi = TransactionParser.parse(
            title = "Kiwi",
            text = "Paid ₹650 to Zomato via Kiwi · Earned 20 KCoins",
            packageName = "in.gokiwi.kiwitpap"
        )
        assertNotNull(kiwi)
        assertEquals(650.0, kiwi!!.amount, 0.01)
        assertEquals("Zomato", kiwi.merchant)
        assertEquals("Kiwi", kiwi.appName)

        val navi = TransactionParser.parse(
            title = "Navi",
            text = "₹95 paid to Tea Stall via Navi UPI · Earn Navi Coins",
            packageName = "com.naviapp"
        )
        assertNotNull(navi)
        assertEquals(95.0, navi!!.amount, 0.01)
        assertEquals("Tea Stall", navi.merchant)
        assertEquals("Navi", navi.appName)
    }

    @Test
    fun ignoresWhatsappChatSentPhotosAndStillParsesWhatsappPay() {
        val chatPhoto = TransactionParser.parseDetailed(
            title = "Ay Mi Amor ❤️",
            text = "📷 Sent 2 photos",
            packageName = "com.whatsapp"
        )
        assertNull(chatPhoto.expense)
        assertFalse(TransactionParser.looksLikeExpenseAlert("Ay Mi Amor ❤️ 📷 Sent 2 photos"))

        val chatNoCurrency = TransactionParser.parseDetailed(
            title = "Rahul",
            text = "Sent 5 files and paid 2 times earlier",
            packageName = "com.whatsapp"
        )
        assertNull(chatNoCurrency.expense)

        val realWhatsappPay = TransactionParser.parse(
            title = "WhatsApp",
            text = "You sent ₹350 to Ramesh via WhatsApp Pay",
            packageName = "com.whatsapp"
        )
        assertNotNull(realWhatsappPay)
        assertEquals(350.0, realWhatsappPay!!.amount, 0.01)
        assertEquals("Ramesh", realWhatsappPay.merchant)
        assertEquals("WhatsApp Pay", realWhatsappPay.appName)
    }

    @Test
    fun ignoresIncomingBankTransferAndParsesHdfcSms() {
        val incoming = TransactionParser.parseDetailed(
            text = "Rs 5000.00 transferred to your A/c XX1234 via IMPS by RAHUL",
            sender = "AD-HDFCBK-S"
        )
        assertNull(incoming.expense)

        val dueEbill = TransactionParser.parseDetailed(
            text = "Your HDFC Card bill of Rs 18500.00 is due on 28 Dec. Click to pay",
            sender = "AD-HDFCBK-S"
        )
        assertNull(dueEbill.expense)

        val hdfcDebit = TransactionParser.parse(
            text = "Sent Rs.500.00 From HDFC Bank A/C *1234 To SWIGGY On 12/12/26 Ref 634512345678 Not You? Call 18002586161",
            sender = "AD-HDFCBK-S"
        )
        assertNotNull(hdfcDebit)
        assertEquals(500.0, hdfcDebit!!.amount, 0.01)
        assertEquals("SWIGGY", hdfcDebit.merchant)
        assertEquals("634512345678", hdfcDebit.utr)
        assertEquals("HDFC Bank", hdfcDebit.appName)
    }

    @Test
    fun parsesTenRupeeDebitsAcrossIciciSbiAndOtpWarningSms() {
        val icici = TransactionParser.parse(
            text = "Dear Customer, your ICICI Bank Account XX123 is debited for Rs 10.00 on 14-Dec-26; RAHUL credited. UPI:634512345678",
            sender = "AD-ICICIB-S"
        )
        assertNotNull(icici)
        assertEquals(10.0, icici!!.amount, 0.01)
        assertEquals("RAHUL", icici.merchant)
        assertEquals("ICICI Bank", icici.appName)

        val sbi = TransactionParser.parse(
            text = "Dear UPI user A/C X1234 debited by 10.0 on date 14Dec26 trf to SHARMA Refno 634599887766. Do not share OTP or UPI PIN. -SBI",
            sender = "AD-SBIUPI-S"
        )
        assertNotNull(sbi)
        assertEquals(10.0, sbi!!.amount, 0.01)
        assertEquals("SHARMA", sbi.merchant)
        assertEquals("634599887766", sbi.utr)
        assertEquals("SBI", sbi.appName)

        val otpOnly = TransactionParser.parseDetailed(
            text = "Your OTP is 456123 for transaction of Rs 10.00 at Swiggy. Do not share OTP.",
            sender = "AD-HDFCBK-S"
        )
        assertNull(otpOnly.expense)
    }

    @Test
    fun parsesBankOfBarodaShortFormDrCrSms() {
        val bob1 = """
            Rs.280.00 Dr. from A/C XXXXXX7448
            and Cr. to paytm.s1veyq8@pty.
            Ref:479366440295.
            AvlBal:Rs2559.62(2026:12:15 01:21:47).
            Not you? Call 18005700/5000-BOB
        """.trimIndent()
        assertTrue(TransactionParser.looksLikeExpenseAlert(bob1))
        val parsed1 = TransactionParser.parse(text = bob1, sender = "JX-BOBSMS-S")
        assertNotNull(parsed1)
        assertEquals(280.0, parsed1!!.amount, 0.01)
        assertEquals("paytm.s1veyq8@pty", parsed1.upiId)
        assertEquals("paytm.s1veyq8@pty", parsed1.merchant)
        assertEquals("479366440295", parsed1.utr)
        assertEquals("UPI", parsed1.paymentMethod)

        val bob2 = """
            Rs.29.00 Dr. from A/C XXXXXX7448
            and Cr. to
            gpay-12209478166@okbizaxis.
            Ref:634845635973.
            AvlBal:Rs2250.62(2026:12:16
            03:01:30). Not you? Call
            18005700/5000-BOB
        """.trimIndent()
        val parsed2 = TransactionParser.parse(text = bob2, sender = "JX-BOBSMS-S")
        assertNotNull(parsed2)
        assertEquals(29.0, parsed2!!.amount, 0.01)
        assertEquals("gpay-12209478166@okbizaxis", parsed2.upiId)
        assertEquals("gpay-12209478166@okbizaxis", parsed2.merchant)
        assertEquals("634845635973", parsed2.utr)
        assertEquals("UPI", parsed2.paymentMethod)
    }

    @Test
    fun ignoresLinkedinAndFinancialNewsPosts() {
        val linkedinPost = "S Gagan Yadav Suggested post based on your activity: In FY20, Paytm lost ₹2,942 crore. Fast forward to FY26 & the company is generating ₹2,942 crore in revenue every 9.5 months, with total revenue of ₹8,437 crore. Startups have spent years investing heavily toward profitability. LinkedIn | LinkedIn Guide to Creating"
        assertFalse(TransactionParser.looksLikeExpenseAlert(linkedinPost))
        val parsed = TransactionParser.parseDetailed(
            title = "LinkedIn",
            text = linkedinPost,
            packageName = "com.linkedin.android"
        )
        assertNull(parsed.expense)
        assertFalse(TransactionParser.isSupportedPaymentPackage("com.linkedin.android"))
        assertFalse(TransactionParser.isSmsPackage("com.linkedin.android"))
        assertTrue(TransactionParser.isSmsPackage("com.google.android.apps.messaging"))
    }

    @Test
    fun deduplicatesIdfcCardSpendMessagingMirrorAndDelayedAutopayConfirmation() {
        val sms1226 = "Transaction Successful! INR 824.82 spent on your IDFC FIRST Bank Credit Card ending XX9758 at Airtel Postpaid Fetch on 17 Dec 2026"
        val notif1226 = "CP-IDFCFB-S Transaction Successful! INR 824.82 spent on your IDFC FIRST Bank Credit Card ending XX9758 at Airtel Postpaid Fe"
        val sms1236 = "Dear Customer, your bill payment to Airtel Postpaid Fetch and Pay through Autopay is successful for Rs 824.82. Your transaction ID 123456789012"
        val notif1236 = "AX-IDFCFB-S Dear Customer, your bill payment to Airtel Postpaid Fetch and Pay through Autopay is successful for Rs 824.82. Your"

        val pSms1226 = TransactionParser.parse(text = sms1226, sender = "CP-IDFCFB-S")!!
        val pNotif1226 = TransactionParser.parse(text = notif1226, packageName = "com.google.android.apps.messaging")!!
        val pSms1236 = TransactionParser.parse(text = sms1236, sender = "AX-IDFCFB-S")!!
        val pNotif1236 = TransactionParser.parse(text = notif1236, packageName = "com.google.android.apps.messaging")!!

        val t1226 = 1_700_000_000_000L
        val t1236 = t1226 + 600_000L // 10 minutes later

        // Even if notification postTime was skewed by 10 minutes, identical SMS body content merges cleanly
        assertTrue(
            DuplicateMatcher.shouldMergeSameAmount(
                existingAmount = pSms1226.amount,
                existingMerchant = pSms1226.merchant,
                existingUtr = pSms1226.utr,
                existingSource = "sms",
                existingOccurredAtMs = t1226,
                existingRawText = pSms1226.rawText,
                incomingAmount = pNotif1226.amount,
                incomingMerchant = pNotif1226.merchant,
                incomingUtr = pNotif1226.utr,
                incomingSource = "notification",
                incomingOccurredAtMs = t1226 + 300_000L,
                incomingRawText = pNotif1226.rawText
            )
        )

        // 12:36 Autopay confirmation merges into 12:26 Credit Card expense (10 min later, same Airtel Postpaid Fetch merchant)
        assertTrue(
            DuplicateMatcher.shouldMergeSameAmount(
                existingAmount = pSms1226.amount,
                existingMerchant = pSms1226.merchant,
                existingUtr = pSms1226.utr,
                existingSource = "sms",
                existingOccurredAtMs = t1226,
                existingRawText = pSms1226.rawText,
                incomingAmount = pSms1236.amount,
                incomingMerchant = pSms1236.merchant,
                incomingUtr = pSms1236.utr,
                incomingSource = "sms",
                incomingOccurredAtMs = t1236,
                incomingRawText = pSms1236.rawText
            )
        )

        // And 12:36 Google Messages notification mirror of Autopay SMS also merges
        assertTrue(
            DuplicateMatcher.shouldMergeSameAmount(
                existingAmount = pSms1226.amount,
                existingMerchant = pSms1226.merchant,
                existingUtr = pSms1226.utr,
                existingSource = "sms",
                existingOccurredAtMs = t1226,
                existingRawText = pSms1226.rawText,
                incomingAmount = pNotif1236.amount,
                incomingMerchant = pNotif1236.merchant,
                incomingUtr = pNotif1236.utr,
                incomingSource = "notification",
                incomingOccurredAtMs = t1236,
                incomingRawText = pNotif1236.rawText
            )
        )

        // Two distinct ₹10 payments 45 seconds apart with different UTRs must NOT merge
        assertFalse(
            DuplicateMatcher.shouldMergeSameAmount(
                existingAmount = 10.0,
                existingMerchant = "Chai Point",
                existingUtr = "111111111111",
                existingSource = "notification",
                existingOccurredAtMs = t1226,
                existingRawText = "Paid ₹10 to Chai Point via Google Pay",
                incomingAmount = 10.0,
                incomingMerchant = "Rahul",
                incomingUtr = "222222222222",
                incomingSource = "notification",
                incomingOccurredAtMs = t1226 + 45_000L,
                incomingRawText = "Paid ₹10 to Rahul via Google Pay"
            )
        )
    }

    @Test
    fun redactsSensitiveCardAccountBalanceAndPhoneDetails() {
        val bob = TransactionParser.parse(
            text = "Rs.280.00 Dr. from A/C XXXXXX7448 and Cr. to paytm.s1veyq8@pty. Ref:479366440295. AvlBal:Rs2559.62(2026:12:15 01:21:47). Not you? Call 18005700/5000-BOB",
            sender = "JX-BOBSMS-S"
        )!!
        assertFalse(bob.rawText.contains("7448"))
        assertFalse(bob.rawText.contains("2559.62"))
        assertFalse(bob.rawText.contains("479366440295"))
        assertFalse(bob.rawText.contains("18005700"))

        val card = TransactionParser.parse(
            text = "Transaction Successful! INR 824.82 spent on your IDFC FIRST Bank Credit Card ending XX9758 at Airtel Postpaid Fetch. Avl Limit: Rs 45000.00",
            sender = "CP-IDFCFB-S"
        )!!
        assertEquals("IDFC First", card.appName)
        assertEquals("Credit Card", card.paymentMethod)
        assertFalse(card.appName.contains("9758"))
        assertFalse(card.rawText.contains("9758"))
        assertFalse(card.rawText.contains("45000"))

        assertEquals("Yes Bank", PrivacyRedactor.stripCardSuffix("Yes Bank ••4521"))
        assertTrue(PrivacyRedactor.hashUtr("765150003466").startsWith("h:"))
    }

    @Test
    fun ignoresMerchantReceiptEmailsAndBillerSmsWithoutBankDebit() {
        val airtelGmail = "update Here's your Airtel payment receipt! Here's your Airtel payment receipt! Dear Mohammed Jalaluddin Thank you for choosing Airtel. Paid ₹824.82 towards Airtel Postpaid, subject to the exclusive jurisdiction of Delhi courts."
        assertFalse(TransactionParser.looksLikeExpenseAlert(airtelGmail))
        val emailRes = TransactionParser.parseDetailed(
            title = "Airtel",
            text = airtelGmail,
            packageName = "com.google.android.gm"
        )
        assertNull(emailRes.expense)

        val airtelSms = "Dear Customer, payment of Rs. 824.82 towards Airtel Postpaid is successful."
        val smsRes = TransactionParser.parseDetailed(
            text = airtelSms,
            sender = "JK-AIRTEL-S"
        )
        assertNull(smsRes.expense)

        // Even a delayed fractional bank bill confirmation 6.5 hours later for same Airtel merchant merges
        val t1 = 1_700_000_000_000L
        assertTrue(
            DuplicateMatcher.shouldMergeSameAmount(
                existingAmount = 824.82,
                existingMerchant = "Airtel Postpaid Fetch",
                existingUtr = "",
                existingSource = "sms",
                existingOccurredAtMs = t1,
                existingRawText = "Transaction Successful! INR 824.82 spent on IDFC Card at Airtel Postpaid Fetch",
                incomingAmount = 824.82,
                incomingMerchant = "Airtel Postpaid",
                incomingUtr = "",
                incomingSource = "sms",
                incomingOccurredAtMs = t1 + 23_400_000L,
                incomingRawText = "Dear Customer, your IDFC bill payment of INR 824.82 to Airtel Postpaid is successful"
            )
        )
    }
}
