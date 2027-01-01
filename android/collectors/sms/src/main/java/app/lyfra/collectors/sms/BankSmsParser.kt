package app.lyfra.collectors.sms

/** A money movement extracted from a bank SMS or payment-app notification. */
data class ParsedTxn(
    val amountPaise: Long,
    val direction: Direction,
    val merchantRaw: String?,
    val vpa: String?,
    val accountLast4: String?,
    val channel: String,
    val balancePaise: Long?,
    val refNo: String?,
    val bank: String?,
    /** Paying your own credit-card bill: moves money between your accounts, so it isn't spending. */
    val selfTransfer: Boolean = false,
)

enum class Direction { DEBIT, CREDIT }

/**
 * Regex parser for Indian bank / UPI alerts (spec 4, collector 3). Conservative: returns null
 * for OTPs, promos, reminders, failed or requested payments, and anything it isn't sure about.
 */
object BankSmsParser {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val ymd = Regex("""(?<![\d.,])(20\d{2})-(\d{1,2})-(\d{1,2})(?!\d)""")
    private val dmy = Regex("""(?<![\d.,/-])(\d{1,2})[-/.](\d{1,2})[-/.](\d{4}|\d{2})(?![\d/-])""")
    private val dMonY = Regex("""(?<!\d)(\d{1,2})[- ]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[-, ]{0,2}(\d{4}|\d{2})(?!\d)""", RegexOption.IGNORE_CASE)
    private val onDm = Regex("""\bon (\d{1,2})[-/](\d{1,2})\b(?![-/]\d)""", RegexOption.IGNORE_CASE)
    private val clock = Regex("""(?<!\d)(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([ap]\.?m\.?)?""", RegexOption.IGNORE_CASE)

    /**
     * When the alert says the transaction happened on an earlier day than the SMS arrived ("…on 05-12-26"),
     * that moment: the stated date at the stated time, or noon when no time is given. Null when the SMS
     * states no date, the same day, a future date, or something more than 60 days back (not a txn date).
     */
    fun happenedAt(body: String, receivedTs: Long, zone: java.time.ZoneId): Long? {
        val received = java.time.Instant.ofEpochMilli(receivedTs).atZone(zone).toLocalDate()
        fun year(y: String) = if (y.length == 2) 2000 + y.toInt() else y.toInt()
        fun ok(y: Int, m: Int, d: Int) = runCatching { java.time.LocalDate.of(y, m, d) }.getOrNull()
        val date = ymd.find(body)?.let { ok(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
            ?: dMonY.find(body)?.let { ok(year(it.groupValues[3]), MONTHS.indexOf(it.groupValues[2].lowercase().take(3)) + 1, it.groupValues[1].toInt()) }
            ?: dmy.find(body)?.let { ok(year(it.groupValues[3]), it.groupValues[2].toInt(), it.groupValues[1].toInt()) }
            ?: onDm.find(body)?.let { m ->
                val mo = m.groupValues[2].toInt(); val d = m.groupValues[1].toInt()
                ok(received.year, mo, d)?.let { if (it.isAfter(received)) ok(received.year - 1, mo, d) else it }
            }
            ?: return null
        if (!date.isBefore(received) || date.isBefore(received.minusDays(60))) return null
        // First clock that's a real time ("2026-10-31:17:23:29" also contains "31:17").
        val t = generateSequence(clock.find(body)) { clock.find(body, it.range.first + 1) }.firstNotNullOfOrNull { m ->
            var h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
            val ap = m.groupValues[4].lowercase().replace(".", "")
            if (ap == "pm" && h < 12) h += 12; if (ap == "am" && h == 12) h = 0
            if (h in 0..23 && mi in 0..59) java.time.LocalTime.of(h, mi) else null
        } ?: java.time.LocalTime.NOON
        return date.atTime(t).atZone(zone).toInstant().toEpochMilli()
    }

    private const val AMT = """(?:rs\.?|inr|₹)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    private val amountRx = Regex(AMT, RegexOption.IGNORE_CASE)
    /** SBI-style "debited by 150.0" with no currency marker. */
    private val bareAmountRx = Regex("""(?:debited|credited)\s+by\s+([0-9][0-9,]*(?:\.[0-9]{1,2})?)\b""", RegexOption.IGNORE_CASE)

    private val ignoreRx = Regex(
        listOf(
            """\botp\b""", "one[- ]time password", "verification code", "security code", """\bcode is\b""",
            "do not share", "never share",
            "pre-?approved", """\bapply now\b""", """\bget up to\b""", """\bwin\b""", "cashback of up ?to", "offer valid",
            """\bt&c\b""", "click here", """\bkyc\b""",
            "is due", "due on", "due date", "minimum amount due", "min amt due", "total amt due", "statement (?:is|has been) generated",
            "requested (?:money|rs|inr|₹)", "collect request", "has requested", "request of",
            """\bfailed\b""", """\bdeclined\b""", "could not be processed", "unsuccessful",
            "will be debited", "will be deducted", "mandate", "autopay (?:is )?(?:set|registered|created)",
            "e-?mandate", "to be debited",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    private val debitRx = Regex(
        """\b(debited|spent|sent|paid|withdrawn|withdrawal|purchase|txn of|transaction of|payment of|debit(?:ed)? for|used for|transferred|thank you for using|used at|deducted|^txn)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val creditRx = Regex(
        """\b(credited|received|deposited|refund(?:ed)?|reversed|reversal|cashback (?:of|credited))\b""",
        RegexOption.IGNORE_CASE,
    )

    private val accountRx = Regex(
        """(?:a/c|acct|account|ac)\s*(?:no\.?|number)?\s*[:\-]?\s*(?:ending\s*(?:with\s*)?|[x*.]+\s*)?(\d{3,6})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val cardRx = Regex(
        """card\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?\s*|[x*.]+\s*)?\d{0,2}(\d{4})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val maskedRx = Regex("""\b[xX*]{2,}(\d{4})\b""")
    private val vpaRx = Regex("""\b([a-zA-Z0-9.\-_]{2,})@([a-zA-Z]{2,})\b(?!\.[a-z])""")
    private val balanceRx = Regex(
        """(?:avl\.?\s*bal(?:ance)?|available\s+bal(?:ance)?|avbl\.?\s*bal|a/c\s*bal(?:ance)?|bal(?:ance)?)\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE,
    )
    private val refRx = Regex(
        """(?:upi\s*ref(?:erence)?\s*(?:no\.?)?|ref(?:erence)?\s*(?:no\.?|number|id)?|rrn|utr|txn\s*id)\s*[:.\-#]?\s*([0-9]{6,})""",
        RegexOption.IGNORE_CASE,
    )

    private val cardBillRx = Regex(
        """received towards your .{0,30}(?:credit )?card|payment of .{0,30}was received on your .{0,20}card|credited to your card ending|payment .{0,40}received .{0,30}(?:credit )?card|credit card (?:bill )?payment|towards (?:your )?(?:credit )?card (?:bill|dues)|card ?bill ?pay""",
        RegexOption.IGNORE_CASE,
    )

    private val merchantPatterns = listOf(
        // "deducted from HDFC Bank A/C No 4321 towards INDIAN CLEARING CORP UMRN: ..."
        Regex("""\btowards\s+([A-Za-z][A-Za-z0-9 &'.-]{2,40}?)\s+(?:umrn|ref|on\b|\.|$)""", RegexOption.IGNORE_CASE),
        // Axis: "Spent INR 5400 Axis Bank Card no. XX6060 03-10-26 19:56:48 IST Sunrise Tra Avl Limit"
        Regex("""\d{1,2}:\d{2}:\d{2}\s*IST\s+([A-Za-z0-9][A-Za-z0-9 &'*._-]{1,40}?)\s+avl""", RegexOption.IGNORE_CASE),
        // "Amt Deducted! Rs.1,50,000.00 from your HDFC Bank A/c XX4321 for Money Transfer via HDFC Bank Online Banking"
        Regex("""\bfor\s+(money transfer)\b""", RegexOption.IGNORE_CASE),
        // YES BANK / RuPay-on-UPI: "spent on YES BANK Card X7777 @UPI_SHOPNAME 29-11-2026"
        Regex("""@\s*(?:upi_)?([A-Za-z0-9][A-Za-z0-9 &'*._-]{1,40}?)\s+(?:on\b|\d{2}[-/]\d{2}[-/]\d{2,4})""", RegexOption.IGNORE_CASE),
        Regex("""\binfo\s*[:\-]?\s*(?:upi[-/])?([A-Za-z0-9][A-Za-z0-9 &'*._/-]{1,40}?)(?:\s*[.;]\s|\s+avl|\s+bal|\.?$)""", RegexOption.IGNORE_CASE),
        Regex("""\bat\s+([A-Za-z0-9][A-Za-z0-9 &'*._-]{1,40}?)\s+(?:on\b|via\b|using\b|ref\b|txn\b|\d{2}[-/])""", RegexOption.IGNORE_CASE),
        Regex("""\bat\s+([A-Za-z0-9][A-Za-z0-9 &'*._-]{1,40}?)(?:\.\s|\.$|$)""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:to|paid to|trf to|transfer to)\s+(?:vpa\s+)?([A-Za-z0-9][A-Za-z0-9 &'*._@-]{1,40}?)\s+(?:on\b|ref|upi\b|via\b|\(|\d{2}[-/])""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:from|by)\s+(?:vpa\s+)?([A-Za-z0-9][A-Za-z0-9 &'*._@-]{1,40}?)\s+(?:on\b|ref\b|upi\b|via\b|\(|\d{2}[-/])""", RegexOption.IGNORE_CASE),
        Regex("""\bfor\s+(?:neft|imps|rtgs)\s*(?:cr|dr)?[-\s]*(?:[a-z0-9]+-){0,3}([A-Za-z][A-Za-z0-9 &.]{2,40})""", RegexOption.IGNORE_CASE),
    )
    private val merchantStop = setOf(
        "your", "you", "a/c", "ac", "account", "card", "bank", "hdfc bank", "upi", "vpa", "beneficiary", "the",
    )

    private val bankRx = Regex(
        """\b(hdfc|icici|sbi|axis|kotak|yes bank|idfc|indusind|pnb|bob|bank of baroda|canara|federal|au bank|rbl|paytm payments bank|airtel payments bank|jupiter|fi money)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * @param relaxed for payment-app notifications ("₹250 paid to Rahul"), which lack an
     * account/card marker. SMS parsing requires one to keep promos out.
     */
    fun parse(body: String, relaxed: Boolean = false): ParsedTxn? {
        val text = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (text.length < 15) return null
        if (ignoreRx.containsMatchIn(text)) return null

        // "Credit Card" is a product name, not a direction.
        val dirText = text.replace(Regex("credit\\s*card", RegexOption.IGNORE_CASE), "CC")
        val d = debitRx.find(dirText)
        val c = creditRx.find(dirText)
        val direction = when {
            // "Txn reversal of INR 70589…" / "refund of …": money coming back, whatever verb comes first.
            Regex("\\b(?:reversal|reversed|refund(?:ed)?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(dirText) -> Direction.CREDIT
            d != null && c != null -> if (d.range.first <= c.range.first) Direction.DEBIT else Direction.CREDIT
            d != null -> Direction.DEBIT
            c != null -> Direction.CREDIT
            else -> return null
        }

        val amount = pickAmount(text)
            ?: bareAmountRx.find(text)?.groupValues?.get(1)?.let { toPaise(it) }
            ?: return null
        if (amount <= 0) return null

        val card = cardRx.find(text)?.groupValues?.get(1)
        val acct = accountRx.find(text)?.groupValues?.get(1)?.takeLast(4)
        val masked = maskedRx.find(text)?.groupValues?.get(1)
        val last4 = card ?: acct ?: masked
        val vpaMatch = vpaRx.findAll(text).firstOrNull { !it.value.contains("http", true) }
        val vpa = vpaMatch?.value?.lowercase()?.removePrefix("upi_")  // "@UPI_name@bank" on card-over-UPI alerts

        val hasMarker = last4 != null || vpa != null || Regex("\\bupi\\b|\\bimps\\b|\\bneft\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        if (!relaxed && !hasMarker) return null

        val lower = text.lowercase()
        val channel = when {
            "withdraw" in lower && "atm" in lower -> "ATM"
            // A credit card used over UPI (RuPay) is still a card spend.
            card != null -> "CARD"
            "upi" in lower || vpa != null -> "UPI"
            // HDFC UPI alerts: "Sent Rs.X From HDFC Bank A/C *1234 To NAME On dd/mm/yy Ref 4331..."
            lower.startsWith("sent ") && " ref " in " $lower " -> "UPI"
            "neft" in lower -> "NEFT"
            "imps" in lower -> "IMPS"
            "rtgs" in lower -> "RTGS"
            card != null || "card" in lower -> "CARD"
            else -> "OTHER"
        }

        return ParsedTxn(
            amountPaise = amount,
            direction = direction,
            merchantRaw = extractMerchant(text, vpa),
            vpa = vpa,
            accountLast4 = last4,
            channel = channel,
            balancePaise = balanceRx.find(text)?.groupValues?.get(1)?.let { toPaise(it) },
            refNo = refRx.find(text)?.groupValues?.get(1),
            bank = bankRx.find(text)?.value?.uppercase(),
            selfTransfer = cardBillRx.containsMatchIn(text),
        )
    }

    /** First amount that isn't a balance or limit. */
    private fun pickAmount(text: String): Long? {
        for (m in amountRx.findAll(text)) {
            val before = text.substring(maxOf(0, m.range.first - 22), m.range.first).lowercase()
            if (Regex("bal|limit|available|avl").containsMatchIn(before)) continue
            return toPaise(m.groupValues[1])
        }
        return null
    }

    fun toPaise(s: String): Long? {
        val clean = s.replace(",", "").trimEnd('.')
        val v = clean.toBigDecimalOrNull() ?: return null
        return v.movePointRight(2).toLong()
    }

    /** A credit card paying over UPI: "spent on YES BANK Card X7777 @UPI_<payee> 29-11-2026". The payee is whatever sits before the date. */
    private val cardUpiPayeeRx = Regex("""@\s*UPI_\s*(.{0,80}?)\s+\d{2}[-/]\d{2}[-/]\d{2,4}\b""", RegexOption.IGNORE_CASE)

    private fun extractMerchant(text: String, vpa: String?): String? {
        // Small shops come as "M/S. X", "X (Y)", a phone number or a UPI handle: keep them all, so the payee can be labelled.
        cardUpiPayeeRx.find(text)?.let { m ->
            val payee = m.groupValues[1].trim().trim('.', ',', '-', '_', ' ')
            if (payee.length >= 2 && !payee.equals("na", ignoreCase = true)) return payee.take(60)
            if (payee.length < 2 || payee.equals("na", ignoreCase = true)) return null  // the bank sent no payee
        }
        for (rx in merchantPatterns) {
            for (m in rx.findAll(text)) {
                val cand = m.groupValues[1].trim().trimEnd('.', ',', '-', ' ')
                val low = cand.lowercase()
                if (cand.length < 2) continue
                if (low in merchantStop) continue
                if (low == "na" || low.startsWith("na by") || low.startsWith("na ")) continue
                if (low.startsWith("a/c") || low.startsWith("ac ") || low.startsWith("your") || low.startsWith("card")) continue
                if (Regex("^[x*]+\\d+$", RegexOption.IGNORE_CASE).matches(low)) continue
                if (Regex("^[\\d.,]+$").matches(low)) continue
                // "by UPI 600000000002": a reference number, not a merchant.
                if (Regex("^(?:upi|ref|vpa)?[\\s:_-]*\\d{6,}$").matches(low)) continue
                return cand
            }
        }
        return vpa
    }
}
