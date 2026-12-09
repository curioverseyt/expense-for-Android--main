package com.example.expensetracker

import java.util.Locale

data class ClassificationResult(
    val category: String,
    val status: String, // "confirmed" or "needs_review"
    val reason: String
)

object CategoryClassifier {

    val CATEGORIES = listOf(
        "Food & Groceries",
        "Dining",
        "Transport",
        "Fuel",
        "Shopping",
        "Bills",
        "Medical",
        "Entertainment",
        "Transfers",
        "Other"
    )

    private data class Rule(val category: String, val keywords: List<String>)

    private val BUILTIN_RULES = listOf(
        Rule(
            "Food & Groceries",
            listOf(
                "instamart", "blinkit", "zepto", "bigbasket", "bbdaily", "bbnow", "dmart", "d-mart",
                "jiomart", "reliance fresh", "reliance smart", "more supermarket", "spencer", "nature's basket",
                "mother dairy", "country delight", "amul", "nandini", "kirana", "grocery", "groceries",
                "supermarket", "provisions", "provision", "vegetable", "veggies", "fruit", "fruits",
                "mutton", "chicken", "meat", "fish", "seafood", "butcher", "milk", "dairy", "eggs",
                "ration", "sabzi", "bazaar", "organic", "freshmart", "ratnadeep", "star bazaar"
            )
        ),
        Rule(
            "Dining",
            listOf(
                "swiggy", "zomato", "eatclub", "box8", "faasos", "behrouz", "oven story", "dominos",
                "domino's", "pizza hut", "mcdonald", "burger king", "kfc", "subway", "starbucks",
                "third wave", "blue tokai", "cafe", "coffee", "chai", "tea stall", "tea", "restaurant",
                "dhaba", "biryani", "hotel", "kitchen", "sweets", "haldiram", "bikanervala", "barbeque",
                "bakery", "pastry", "cake", "ice cream", "baskin", "naturals", "food court", "canteen",
                "tiffin", "mess", "lunch", "dinner", "breakfast", "snacks", "chaat", "dine"
            )
        ),
        Rule(
            "Fuel",
            listOf(
                "indianoil", "indian oil", "iocl", "hpcl", "bpcl", "bharat petroleum", "hindustan petroleum",
                "shell", "nayara", "essar", "reliance petroleum", "petrol", "diesel", "cng", "fuel",
                "pump", "filling station", "ev charging", "ather grid", "statiq", "chargezone"
            )
        ),
        Rule(
            "Transport",
            listOf(
                "uber", "ola", "rapido", "namma yatri", "blusmart", "meru", "metro", "dmrc", "bmrcl",
                "bmtc", "best bus", "chalo", "irctc", "railway", "redbus", "abhibus", "makemytrip",
                "goibibo", "yatra", "cleartrip", "ixigo", "indigo", "air india", "akasa", "spicejet",
                "vistara", "toll", "fastag", "nhai", "parking", "cab", "auto", "rickshaw", "taxi",
                "flight", "train", "bus ticket", "shuttle", "porter"
            )
        ),
        Rule(
            "Medical",
            listOf(
                "apollo", "pharmeasy", "1mg", "tata 1mg", "netmeds", "medplus", "practo", "wellness forever",
                "hospital", "clinic", "pharmacy", "chemist", "medical", "medicine", "diagnostic",
                "pathology", "thyrocare", "dr lal", "lal path", "metropolis", "doctor", "dental",
                "dentist", "physio", "health", "lab", "scan", "xray", "x-ray", "tablet"
            )
        ),
        Rule(
            "Entertainment",
            listOf(
                "netflix", "spotify", "prime video", "hotstar", "jiocinema", "disney", "youtube",
                "bookmyshow", "pvr", "inox", "cinepolis", "cinema", "movie", "theatre", "theater",
                "sonyliv", "zee5", "apple music", "steam", "playstation", "xbox", "gaming", "game",
                "gym", "cult.fit", "cultfit", "gold's gym", "fitness", "concert", "event", "amusement"
            )
        ),
        Rule(
            "Bills",
            listOf(
                "jio", "airtel", "vodafone", "vi ", "bsnl", "act fibernet", "hathway", "you broadband",
                "tata play", "dishtv", "d2h", "bescom", "msedcl", "mahavitaran", "adani electricity",
                "tata power", "bses", "torrent power", "tneb", "cesc", "mahanagar gas", "igl",
                "indraprastha gas", "electricity", "power bill", "water bill", "broadband", "wifi",
                "recharge", "postpaid", "prepaid", "dth", "gas cylinder", "indane", "hp gas", "bharat gas",
                "rent", "maintenance", "society", "nobroker", "mygate", "insurance", "lic", "policybazaar",
                "acko", "hdfc ergo", "emi", "loan", "credit card", "billpay", "bbps", "utility"
            )
        ),
        Rule(
            "Shopping",
            listOf(
                "amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "tatacliq",
                "croma", "reliance digital", "vijay sales", "decathlon", "ikea", "zudio", "westside",
                "pantaloons", "trends", "max fashion", "lifestyle", "shoppers stop", "lenskart",
                "titan", "firstcry", "uniqlo", "h&m", "zara", "apple store", "apple.com", "mall",
                "footwear", "bata", "nike", "adidas", "puma", "clothing", "garments", "electronics",
                "hardware", "stationery", "bookstore", "crossword"
            )
        ),
        Rule(
            "Transfers",
            listOf(
                "self transfer", "family", "father", "mother", "mom", "dad", "brother", "sister",
                "wife", "husband", "friend", "pocket money", "allowance", "savings", "mutual fund",
                "zerodha", "groww", "upstox", "kuvera", "sip", "ppf", "nps"
            )
        )
    )

    fun normalizePattern(input: String): String {
        return input.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun classify(
        merchant: String,
        upiId: String = "",
        rawText: String = "",
        learnedRules: Map<String, String> = emptyMap()
    ): ClassificationResult {
        val normMerchant = normalizePattern(merchant)
        val normUpi = normalizePattern(upiId)
        val normRaw = normalizePattern(rawText)

        // 1. Check user-learned rules first (exact UPI ID, exact merchant, then substring match)
        if (normUpi.isNotBlank()) {
            learnedRules[normUpi]?.let { cat ->
                return ClassificationResult(cat, "confirmed", "Learned rule for $upiId")
            }
        }
        if (normMerchant.isNotBlank()) {
            learnedRules[normMerchant]?.let { cat ->
                return ClassificationResult(cat, "confirmed", "Learned rule for $merchant")
            }
        }
        for ((pattern, cat) in learnedRules) {
            if (pattern.length >= 3 && (normMerchant.contains(pattern) || normUpi.contains(pattern))) {
                return ClassificationResult(cat, "confirmed", "Matched your rule \"$pattern\"")
            }
        }

        // 2. Check built-in merchant/keyword rules against merchant + upiId first, then rawText
        val primaryTarget = "$normMerchant $normUpi".trim()
        matchBuiltin(primaryTarget)?.let { (cat, kw) ->
            return ClassificationResult(cat, "confirmed", "Matched \"$kw\"")
        }

        if (normRaw.isNotBlank()) {
            matchBuiltin(normRaw)?.let { (cat, kw) ->
                return ClassificationResult(cat, "confirmed", "Detected \"$kw\"")
            }
        }

        // 3. Unknown merchant/person -> mark needs_review so user can classify once & teach the app
        return ClassificationResult("Other", "needs_review", "Unrecognized merchant — tap to categorize")
    }

    fun suggestForManualInput(merchantOrNote: String): String {
        val result = classify(merchant = merchantOrNote, rawText = merchantOrNote)
        return result.category
    }

    private fun matchBuiltin(text: String): Pair<String, String>? {
        if (text.isBlank()) return null
        for (rule in BUILTIN_RULES) {
            for (kw in rule.keywords) {
                val cleanKw = kw.trim()
                val pattern = if (cleanKw.length <= 4) {
                    Regex("\\b${Regex.escape(cleanKw)}\\b")
                } else {
                    Regex("\\b${Regex.escape(cleanKw)}")
                }
                if (pattern.containsMatchIn(text)) {
                    return rule.category to cleanKw
                }
            }
        }
        return null
    }
}
