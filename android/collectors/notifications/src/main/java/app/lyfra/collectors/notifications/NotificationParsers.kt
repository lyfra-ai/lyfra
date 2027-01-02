package app.lyfra.collectors.notifications

import app.lyfra.collectors.sms.BankSmsParser
import app.lyfra.collectors.sms.ParsedTxn

/** Typed event extracted from a notification (spec: OrderPlaced, OrderDelivered, Payment, RideBooked, MeetingReminder, MessageReceived). */
data class ParsedNotif(
    val type: String,
    val fields: Map<String, String?>,
    val txn: ParsedTxn? = null,
    /** Restaurant name for the places table. */
    val restaurant: String? = null,
) {
    fun json(): String = fields.filterValues { it != null }.entries.joinToString(",", "{", "}") { (k, v) ->
        "\"${esc(k)}\":\"${esc(v!!)}\""
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}

object NotificationParsers {
    private fun rx(s: String) = Regex(s, RegexOption.IGNORE_CASE)

    /**
     * Bill reminders ("your electricity bill is overdue, tap to complete payment of ₹695 … ignore if
     * you've already paid") mention an amount but no money moved. A real payment confirmation wins.
     */
    private val reminder = rx("over ?due|\\bis due\\b|due (?:on|by|date|today|tomorrow|in)|\\breminder\\b|tap to (?:instantly )?(?:complete|pay)|\\bpay now\\b|complete (?:the |your )?payment|ignore if you(?:'ve| have)? already paid|bill (?:is |has been )?generated|minimum (?:amount )?due|payment (?:is )?pending|pending payment|last date")
    private val confirmed = rx("successful(?:ly)?|\\bdebited\\b|has been paid|payment received|paid to|\\bcompleted\\b|\\bspent\\b")
    fun isReminder(s: String) = reminder.containsMatchIn(s) && !confirmed.containsMatchIn(s)

    /**
     * Payment apps (GPay, PhonePe, CRED…) also notify about cashback, rewards, requests and offers with an
     * amount in them (e.g. a GPay reward notice must not become a ₹5 "spend"). Real payments also send a
     * bank SMS, so a payment-app notification only counts when it clearly says the money went out.
     */
    private val paidOut = rx("\\b(?:paid|sent|debited|transferred)\\b|payment (?:of [^.]{0,30})?(?:was |is |has been )?successful|money sent|you paid")
    private val notMoneyOut = rx("cashback|reward|scratch ?card|\\bwon\\b|you(?:'ve| have)? got|received|credited|(?:paid|sent|transferred) (?:₹\\s?[\\d,.]+ )?(?:to )?you\\b|to your (?:bank|account|a/c)|added to (?:your )?(?:bank|account)|request(?:ed|s)?\\b|collect|offer|\\bdeal|\\bsave\\b|refund|split|invit")
    fun isPaymentOut(s: String) = paidOut.containsMatchIn(s) && !notMoneyOut.containsMatchIn(s)

    private val placed = rx("order (?:has been |is |was )?(?:placed|confirmed|accepted|received)|thank(?:s| you) for (?:your |the )?order|preparing your order|being prepared|order is confirmed")
    private val delivered = rx("\\bdelivered\\b|enjoy your (?:meal|food|order)|has arrived|order (?:is |has )?(?:reached|completed)")
    private val onWay = rx("on (?:the|its) way|out for delivery|picked up|arriving (?:in|soon|today)|shipped|dispatched|almost there")
    private val restaurantRx = rx("(?:order from|from|at)\\s+([A-Z][\\p{L}0-9'&.\\- ]{2,40}?)(?:\\s+(?:is|has|was|will|are)\\b|[.!,|·]|$)")
    private val rideBooked = rx("(?:driver|captain|partner) (?:is )?(?:arriving|on the way|assigned|has arrived|is here)|ride (?:is )?(?:confirmed|booked)|booking (?:is )?confirmed|trip (?:is )?confirmed|is arriving|arriving in \\d+")
    private val rideDone = rx("trip (?:has )?(?:completed|ended)|thanks? for (?:riding|travelling|the ride)|you(?:'ve| have) arrived|reached your destination|ride (?:is )?complete")
    private val arrivingToday = rx("out for delivery|arriving today|(?:will be |to be )?delivered today|arrives today|delivery today")
    /** Flights and trains: booking apps, or any app whose text has a PNR with a flight/train word. */
    private val travelWord = rx("\\b(?:flight|boarding|gate|departure|departs|web check-?in|check-?in (?:is )?open|train|platform|coach|berth|chart prepared)\\b")
    private val travelAd = rx("\\b(?:offers?|discounts?|sale|jackpot|deals?|coupons?|promo|code|cashback|vouchers?|rewards?|credit cards?|debit cards?|emi|book now|hurry|grab|limited (?:time|period|seats)|last chance|fares? (?:from|starting|at)|starting (?:at|from)|lowest|cheapest|flat|up ?to|save|win|free)\\b|\\d ?% ?off|₹ ?[\\d,]+ ?off")
    private val pnrRx = rx("\\bPNR(?: no\\.?| number)?[:\\s#-]*([A-Z0-9]{5,10})\\b")
    private val flightNoRx = Regex("\\b(6E|AI|UK|SG|QP|IX|G8|I5|EK|QR|EY|SQ|LH|BA)[ -]?(\\d{2,4})\\b")
    private val trainNoRx = rx("\\btrain (?:no\\.? ?)?(\\d{5})\\b")
    private val timeRx = rx("\\b([01]?\\d|2[0-3])[:.]([0-5]\\d)\\s*(am|pm|hrs)?\\b")
    private val amountRx = rx("(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")

    fun parse(kind: Kind, appName: String, title: String?, text: String?): ParsedNotif? {
        val t = title.orEmpty()
        val x = text.orEmpty()
        val all = "$t. $x"
        return when (kind) {
            Kind.FOOD, Kind.GROCERY, Kind.SHOPPING -> {
                val type = when {
                    delivered.containsMatchIn(all) -> "OrderDelivered"
                    placed.containsMatchIn(all) -> "OrderPlaced"
                    onWay.containsMatchIn(all) -> "OrderUpdate"
                    else -> return null
                }
                val restaurant = if (kind == Kind.FOOD) restaurantName(all, appName) else null
                ParsedNotif(type, mapOf("app" to appName, "restaurant" to restaurant, "amount" to amount(all),
                    "today" to if (type == "OrderUpdate" && arrivingToday.containsMatchIn(all)) "1" else null), restaurant = restaurant)
            }
            Kind.RIDE -> when {
                rideDone.containsMatchIn(all) -> ParsedNotif("RideCompleted", mapOf("app" to appName, "fare" to amount(all)))
                rideBooked.containsMatchIn(all) -> ParsedNotif("RideBooked", mapOf("app" to appName))
                else -> null
            }
            Kind.BANK, Kind.PAYMENT -> {
                if (isReminder(all)) return ParsedNotif("BillReminder", mapOf("app" to appName, "amount" to billAmount(all), "due" to dueText(all), "card" to cardLast4(all)))
                if (kind == Kind.PAYMENT && !isPaymentOut(all)) return ParsedNotif("PaymentInfo", mapOf("app" to appName, "amount" to amount(all)))
                val txn = BankSmsParser.parse(all, relaxed = kind == Kind.PAYMENT) ?: return null
                ParsedNotif(
                    "Payment",
                    mapOf(
                        "app" to appName, "direction" to txn.direction.name,
                        "amount_paise" to txn.amountPaise.toString(), "merchant" to (txn.merchantRaw ?: txn.vpa),
                    ),
                    txn = txn,
                )
            }
            Kind.CALENDAR -> if (t.isBlank()) null else ParsedNotif("MeetingReminder", mapOf("title" to t.take(100), "when" to x.take(60)))
            Kind.EMAIL -> ParsedNotif("MessageReceived", mapOf("app" to appName, "sender" to t.take(60), "subject" to x.lineSequence().firstOrNull()?.take(120)))
            Kind.CHAT -> ParsedNotif("MessageReceived", mapOf("app" to appName, "sender" to t.take(60)))
            Kind.WORK_CHAT -> ParsedNotif("MessageReceived", mapOf("app" to appName))
            Kind.TRAVEL -> travel(appName, all, strict = false)
            Kind.SMS_APP -> null
            Kind.OTHER -> travel(appName, all, strict = true)
        }
    }

    /** "Flight 6E 2134 to BLR departs 18:40, gate 12" → Travel {mode, number, pnr, time}. Strict (unknown apps): needs a PNR or flight number. */
    fun travel(appName: String, all: String, strict: Boolean): ParsedNotif? {
        if (!travelWord.containsMatchIn(all)) return null
        val pnr = pnrRx.find(all)?.groupValues?.get(1)
        val flight = flightNoRx.find(all)?.let { "${it.groupValues[1]} ${it.groupValues[2]}" }
        val train = trainNoRx.find(all)?.groupValues?.get(1)
        if (strict && pnr == null && flight == null && train == null) return null
        // Booking apps also advertise ("Monday Flight Jackpot", a card discount code): with no PNR, flight or train number, an ad is not a trip.
        if (pnr == null && flight == null && train == null && travelAd.containsMatchIn(all)) return null
        val mode = when {
            flight != null || Regex("flight|boarding|gate|web check", RegexOption.IGNORE_CASE).containsMatchIn(all) -> "flight"
            train != null || Regex("train|platform|coach|berth|chart", RegexOption.IGNORE_CASE).containsMatchIn(all) -> "train"
            else -> "trip"
        }
        val time = timeRx.find(all)?.value
        return ParsedNotif("Travel", mapOf("app" to appName, "mode" to mode, "number" to (flight ?: train), "pnr" to pnr, "time" to time))
    }

    private val dueRx = rx("due (?:on|by|date[: ]*)?\\s*((?:\\d{1,2}(?:st|nd|rd|th)?[ -/.](?:\\d{1,2}|[a-z]{3,9})(?:[ -/.,]+\\d{2,4})?)|(?:[a-z]{3,9} \\d{1,2}(?:st|nd|rd|th)?(?:,? \\d{4})?)|today|tomorrow)")
    /** The due date as written ("5 Dec", "05/12/2026", "today"), or "overdue". Turned into a date by the app. */
    fun dueText(s: String): String? = dueRx.find(s)?.groupValues?.get(1)?.trim()
        ?: if (Regex("over ?due", RegexOption.IGNORE_CASE).containsMatchIn(s)) "overdue" else null

    private fun amount(s: String): String? = amountRx.find(s)?.groupValues?.get(1)

    private val promoBefore = rx("(?:up ?to|win|earn|get|save|worth|flat|extra)\\s*$")
    private val promoAfter = rx("^\\s*(?:cash ?back|off\\b|rewards?|discount|vouchers?|coupons?|back\\b)")
    private val billBefore = rx("(?:bill(?: amount)?|payment|dues?|amount(?: due)?|outstanding|pay)(?: is| of|:)?\\s*$")
    /**
     * The amount a bill reminder asks for. Offers in the same notification ("Up to ₹1000 cashback on payment")
     * are not the bill: an amount with offer words around it is skipped, and one that follows "bill of" /
     * "payment of" wins. Null when the reminder names no bill amount.
     */
    fun billAmount(s: String): String? {
        val real = amountRx.findAll(s).filter { m ->
            !promoBefore.containsMatchIn(s.substring(maxOf(0, m.range.first - 16), m.range.first)) &&
                !promoAfter.containsMatchIn(s.substring(m.range.last + 1, minOf(s.length, m.range.last + 16)))
        }.toList()
        return (real.firstOrNull { billBefore.containsMatchIn(s.substring(maxOf(0, it.range.first - 24), it.range.first)) } ?: real.firstOrNull())?.groupValues?.get(1)
    }

    private val cardRx = rx("(?:ending(?: with| in)?\\s*|[x*•]{2,}\\s?)(\\d{4})\\b")
    /** Last four digits of the card or account a reminder is about ("card ending 1234", "XX1234"), when it says. */
    fun cardLast4(s: String): String? = cardRx.find(s)?.groupValues?.get(1)

    private fun restaurantName(s: String, appName: String): String? {
        val m = restaurantRx.find(s) ?: return null
        val name = m.groupValues[1].trim()
        val low = name.lowercase()
        if (low == appName.lowercase() || low.startsWith("your ") || low in setOf("the restaurant", "restaurant", "us", "swiggy", "zomato")) return null
        return name
    }
}
