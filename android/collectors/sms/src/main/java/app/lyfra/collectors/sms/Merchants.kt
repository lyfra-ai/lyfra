package app.lyfra.collectors.sms

/** Merchant normalisation + default categories (spec 4, collector 3). */
object Merchants {
    object Category {
        const val FOOD_DELIVERY = "Food delivery"
        const val DINING = "Dining out"
        const val GROCERIES = "Groceries"
        const val FUEL = "Fuel"
        const val SHOPPING = "Shopping"
        const val TRAVEL = "Travel"
        const val BILLS = "Bills"
        const val TRANSFERS = "Transfers"
        const val INVESTMENTS = "Investments"
        const val INCOME = "Income"
        const val REFUNDS = "Refunds"
        /** Paying a credit-card bill from savings. Excluded from spend. */
        const val CARD_BILL = "Card bill payment"
        const val ENTERTAINMENT = "Entertainment"
        const val HEALTH = "Health & fitness"
        const val VEHICLE = "Vehicle"
        /** Small shops paid by UPI (often shown under the owner's name). */
        const val LOCAL = "Local shops"
        const val CASH = "Cash"
        const val OTHER = "Other"
        val ALL = listOf(
            FOOD_DELIVERY, DINING, GROCERIES, LOCAL, FUEL, VEHICLE, SHOPPING, TRAVEL, ENTERTAINMENT, HEALTH,
            BILLS, CASH, TRANSFERS, INVESTMENTS, INCOME, REFUNDS, CARD_BILL, OTHER,
        )
    }

    private data class Rule(val rx: Regex, val name: String, val category: String)

    private fun r(pattern: String, name: String, cat: String) = Rule(Regex(pattern, RegexOption.IGNORE_CASE), name, cat)

    private val rules = listOf(
        r("swiggy|bundl", "Swiggy", Category.FOOD_DELIVERY),
        r("zomato", "Zomato", Category.FOOD_DELIVERY),
        r("eatsure|rebel foods|faasos|box8|dominos|domino's|pizza ?hut|kfc|mcdonald|burger king|eatclub", "Food chains", Category.FOOD_DELIVERY),
        r("blinkit|grofers", "Blinkit", Category.GROCERIES),
        r("zepto|kiranakart", "Zepto", Category.GROCERIES),
        r("instamart", "Swiggy Instamart", Category.GROCERIES),
        r("bigbasket|bb ?now|supermarket grocery", "BigBasket", Category.GROCERIES),
        r("dmart|avenue supermarts", "DMart", Category.GROCERIES),
        r("jiomart|reliance (?:fresh|smart|retail)", "Reliance Retail", Category.GROCERIES),
        r("indian ?oil|iocl|bharat petroleum|bpcl|hindustan petroleum|hpcl|\\bhp\\b.*petro|\\bshell\\b|nayara|petrol|fuel|filling station", "Fuel", Category.FUEL),
        r("american express|\\bamex\\b|gokiwi|\\bkiwi\\b|sbi ?card|sbicard|onecard|credit card bill|card ?dues", "Card bill", Category.CARD_BILL),
        r("cashback", "Cashback", Category.REFUNDS),
        r("money transfer|fund transfer|\\bneft\\b.*online banking", "Bank transfer", Category.TRANSFERS),
        r("amazon|amzn", "Amazon", Category.SHOPPING),
        r("ikea", "IKEA", Category.SHOPPING),
        r("\\bbata\\b", "Bata", Category.SHOPPING),
        r("lenskart", "Lenskart", Category.SHOPPING),
        r("trends|pantaloons|max fashion|westside|\\bh&m\\b|zara|uniqlo|lifestyle|shoppers stop|reliance digital|stationer", "", Category.SHOPPING),
        r("cinema|\\bpvr\\b|inox|bookmyshow|district", "", Category.ENTERTAINMENT),
        r("fitness|\\bgym\\b|cult\\.?fit|yoga|healthify|pharma|chemist|medical|hospital|clinic|apollo|\\b1mg\\b|pharmeasy|diagnostic|pathlab|dental", "", Category.HEALTH),
        r("sai ?service|maruti|\\bauto(?:mobiles?)?\\b|motors|tyres?|car ?wash|service cent", "", Category.VEHICLE),
        r("indane|hp gas|bharat ?gas|lpg", "Cooking gas", Category.BILLS),
        r("flipkart", "Flipkart", Category.SHOPPING),
        r("myntra", "Myntra", Category.SHOPPING),
        r("ajio", "Ajio", Category.SHOPPING),
        r("nykaa", "Nykaa", Category.SHOPPING),
        r("meesho", "Meesho", Category.SHOPPING),
        r("tata ?neu|tata ?digital|tata ?cliq|croma", "Tata Neu", Category.SHOPPING),
        r("decathlon", "Decathlon", Category.SHOPPING),
        r("\\buber\\b", "Uber", Category.TRAVEL),
        r("\\bola\\b|olacabs|ani technologies", "Ola", Category.TRAVEL),
        r("rapido|roppen", "Rapido", Category.TRAVEL),
        r("irctc", "IRCTC", Category.TRAVEL),
        r("makemytrip|\\bmmt\\b", "MakeMyTrip", Category.TRAVEL),
        r("goibibo|ibibo", "Goibibo", Category.TRAVEL),
        r("indigo|interglobe|air ?india|akasa|vistara|spicejet", "Flights", Category.TRAVEL),
        r("fastag|nhai", "FASTag", Category.TRAVEL),
        r("airtel", "Airtel", Category.BILLS),
        r("\\bjio\\b|reliance jio", "Jio", Category.BILLS),
        r("\\bvi\\b|vodafone|idea cellular", "Vi", Category.BILLS),
        r("electricity|power dept|\\bed goa\\b|bescom|msedcl|tata power|kseb|tangedco|tneb|bses|torrent power|cesc|apspdcl|tsspdcl|uppcl|pspcl|dgvcl", "Electricity", Category.BILLS),
        r("netflix", "Netflix", Category.BILLS),
        r("spotify", "Spotify", Category.BILLS),
        r("youtube|google ?play|google ?one|google ?\\*", "Google", Category.BILLS),
        r("hotstar|disney", "Hotstar", Category.BILLS),
        r("prime video|amazon prime", "Amazon Prime", Category.BILLS),
        r("apple\\.com|itunes", "Apple", Category.BILLS),
        r("\\blic\\b|insurance|policybazaar|hdfc ?life|icici ?pru|star health", "Insurance", Category.BILLS),
        r("cc ?payment|credit card payment|card ?bill|billdesk|\\bcred\\b|dreamplug|cred club", "Card bill", Category.CARD_BILL),
        r("zerodha|groww|upstox|kuvera|\\bcoin\\b|mutual ?fund|\\bsip\\b|\\bnse\\b|\\bbse\\b|indian clearing|icclzerodha|\\bnps\\b|spenny", "Investments", Category.INVESTMENTS),
        r("salary|sal cr|payroll", "Salary", Category.INCOME),
        r("restaurant|\\brest\\b|cafe|café|bistro|kitchen|dhaba|bar & |bar n |brewery|hospitality|bakery|tavern|diner|eatery|shack|lounge|sweets?\\b|foods?\\b|hotel|biryani|pizza|bhojanalaya|udupi", "", Category.DINING),
    )

    data class Normalised(val name: String, val category: String)

    /**
     * @param raw merchant text from the SMS ("SWIGGY*ORDER 1234", "Bundl Technologies")
     * @param vpa UPI handle, used when there is no name
     */
    fun normalise(raw0: String?, vpa: String?, direction: Direction, channel: String, hint: String? = null, amountPaise: Long = 0): Normalised {
        // "VPA *a123@okicici" / "VPA name@ybl": a UPI handle, not a business name.
        val raw = raw0?.replace(Regex("^(?:vpa|upi)[\\s:_*-]+", RegexOption.IGNORE_CASE), "")?.trim()?.takeIf { it.isNotEmpty() }
        val rawIsHandle = raw != null && '@' in raw
        val text = listOfNotNull(raw, vpa).joinToString(" ").ifBlank { hint.orEmpty() }
        for (rule in rules) {
            if (rule.rx.containsMatchIn(text)) {
                val name = rule.name.ifEmpty { pretty(raw ?: vpa ?: "Unknown") }
                val cat = when {
                    direction == Direction.DEBIT -> rule.category
                    rule.category in setOf(Category.INCOME, Category.INVESTMENTS, Category.CARD_BILL, Category.REFUNDS) -> rule.category
                    else -> Category.REFUNDS
                }
                return Normalised(name, cat)
            }
        }
        // Masked senders ("*a123@okicici") and phone numbers aren't names.
        val handle = (if (rawIsHandle) raw else null) ?: vpa
        val masked = listOfNotNull(raw0, vpa).any { Regex("\\*[\\w.-]*@").containsMatchIn(it) }
        val maskedOrNumber = masked || handle != null && (handle.startsWith("*") || Regex("^\\+?\\d{8,}").containsMatchIn(handle.substringBefore('@'))) ||
            (raw != null && Regex("^\\+?\\d{8,}$").matches(raw.replace(" ", "")))
        // A card on UPI only pays shops: a shop known only by a phone number keeps its last four digits, so it can be labelled once.
        val payeeDigits = (handle?.substringBefore('@') ?: raw).orEmpty().filter { it.isDigit() }
        val name = when {
            maskedOrNumber && !masked && channel == "CARD" && direction == Direction.DEBIT && payeeDigits.length >= 8 -> "Payee ··" + payeeDigits.takeLast(4)
            maskedOrNumber && direction == Direction.CREDIT -> "UPI transfer in"
            maskedOrNumber -> "UPI transfer"
            else -> pretty(raw?.takeUnless { rawIsHandle } ?: handle?.substringBefore('@') ?: "Unknown")
        }
        val person = maskedOrNumber || rawIsHandle || (raw != null && looksLikePerson(raw))
        val cat = when {
            hint != null && Regex("salary|sal cr|payroll", RegexOption.IGNORE_CASE).containsMatchIn(hint) -> Category.INCOME
            direction == Direction.CREDIT && channel == "CARD" -> Category.REFUNDS
            direction == Direction.CREDIT -> if (channel == "NEFT" || channel == "IMPS" || channel == "RTGS") Category.INCOME else Category.TRANSFERS
            channel == "ATM" -> Category.CASH
            // A credit card on UPI can only pay merchants, so a person-like name there is a small shop,
            // unless it's a big amount: then we genuinely don't know what it was.
            channel == "CARD" && raw != null && looksLikePerson(raw) -> if (amountPaise >= 5_000_00) Category.OTHER else Category.LOCAL
            channel == "CARD" -> Category.OTHER
            // A personal UPI handle (name or phone number) is almost always a transfer to a person.
            (vpa != null || channel == "UPI") && (raw == null || person) -> Category.TRANSFERS
            channel == "NEFT" || channel == "IMPS" || channel == "RTGS" -> Category.TRANSFERS
            channel == "ATM" -> Category.OTHER
            else -> Category.OTHER
        }
        return Normalised(name, cat)
    }

    private fun looksLikePerson(s: String): Boolean {
        val t = s.trim()
        return Regex("^\\d{10}$").matches(t.substringBefore('@')) ||
            (Regex("^[A-Za-z]+(?: [A-Za-z]+){0,3}$").matches(t) && t.split(' ').size in 1..4 && t.lowercase().let {
                listOf("ltd", "pvt", "private", "limited", "store", "mart", "services", "enterprises", "technologies", "india").none { k -> k in it }
            })
    }

    /** "SWIGGY*ORDER 1234" → "Swiggy Order"; keeps short words readable. */
    fun pretty(s: String): String =
        s.replace(Regex("\\s+(?:was|is|has been)?\\s*(?:successful|success|completed|done)\\b.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:vpa|upi)[\\s_*:-]+", RegexOption.IGNORE_CASE), "")
            .let { if ('@' in it) it.substringBefore('@') else it }
            .replace(Regex("[*_]+"), " ").replace(Regex("\\s+\\d{3,}.*$"), "").trim()
            .split(' ').filter { it.isNotBlank() }.take(5)
            .joinToString(" ") { w -> if (w.length <= 3 && w.all { it.isUpperCase() }) w else w.lowercase().replaceFirstChar { it.titlecase() } }
            .ifEmpty { "Unknown" }
            .let { if (it.equals("na", true)) "Unknown" else it }
}
