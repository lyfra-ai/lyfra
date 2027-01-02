package app.lyfra.util

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Decides when two bill reminders are the same bill and when a payment settles one. Several apps (CRED, PhonePe,
 * Paytm) remind about one card bill, and it can be paid from any of them or straight from the bank.
 */
object BillMatch {
    private val amountRx = Regex("(?:₹\\s?|^)([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")
    private val cardRx = Regex("card (\\d{4})")

    /** "₹3,210.50" in a task title, or a bare "3,210.50", as paise. */
    fun paise(s: String?): Long? = s?.trim()?.let { amountRx.find(it) }?.groupValues?.get(1)?.replace(",", "")?.toBigDecimalOrNull()?.movePointRight(2)?.toLong()

    /** Card digits written into a bill task's title ("· card 1234"). */
    fun card(title: String?): String? = title?.let { cardRx.find(it) }?.groupValues?.get(1)

    /** Bill task ids end with the due date ("bill-cred-2027-03-14"). */
    fun due(id: String): LocalDate? = runCatching { LocalDate.parse(id.takeLast(10)) }.getOrNull()

    /**
     * Same bill: due within three days of each other and either the same card, or (when a card isn't named on
     * both) exactly the same amount. Two different amounts with no card named stay separate: they may be two cards.
     */
    fun sameBill(amountA: Long?, cardA: String?, dueA: LocalDate?, amountB: Long?, cardB: String?, dueB: LocalDate?): Boolean {
        if (dueA == null || dueB == null || abs(ChronoUnit.DAYS.between(dueA, dueB)) > 3) return false
        if (cardA != null && cardB != null) return cardA == cardB
        return amountA != null && amountA == amountB
    }

    /** A recorded payment settles a bill when it is exactly the bill's amount, or a card-bill payment to the bill's card. */
    fun paidBy(billPaise: Long?, billCard: String?, txnPaise: Long, txnDirection: String, txnLast4: String?): Boolean =
        (billPaise != null && billPaise == txnPaise && txnDirection in setOf("DEBIT", "SELF", "XFER")) ||
            (billCard != null && txnDirection == "SELF" && txnLast4 == billCard)
}
