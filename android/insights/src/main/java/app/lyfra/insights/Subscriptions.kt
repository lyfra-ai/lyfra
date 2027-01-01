package app.lyfra.insights

import app.lyfra.core.data.entity.SubscriptionEntity
import app.lyfra.core.data.entity.TxnEntity
import java.time.LocalDate

/**
 * Recurring monthly payments: same merchant, once a month in ≥2 months, near-identical amount (±5%),
 * not an everyday category. Next due = last payment + 1 month.
 */
object Subscriptions {
    private val EVERYDAY = setOf("Fuel", "Local shops", "Food delivery", "Groceries", "Dining out", "Shopping", "Transfers", "Cash", "Vehicle")

    fun detect(txns: List<TxnEntity>): List<SubscriptionEntity> =
        txns.filter { it.direction == "DEBIT" && it.merchantNorm != null && it.merchantNorm != "Unknown" }
            .groupBy { it.merchantNorm!! }
            .mapNotNull { (m, l0) ->
                val l = l0.sortedBy { it.ts }
                val months = l.map { it.localDate.take(7) }.distinct()
                val amounts = l.map { it.amountPaise }
                if (months.size < 2 || l.size != months.size || l.first().category in EVERYDAY) return@mapNotNull null
                if (amounts.max() - amounts.min() > amounts.max() / 20) return@mapNotNull null
                val last = l.last()
                SubscriptionEntity(m, last.amountPaise, last.category, last.localDate, LocalDate.parse(last.localDate).plusMonths(1).toString(), months.size)
            }
            .sortedBy { it.nextDue }
}
