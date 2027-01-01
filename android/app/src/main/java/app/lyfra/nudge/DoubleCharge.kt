package app.lyfra.nudge

import android.content.Context
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.reminders.Reminders
import app.lyfra.util.Money

/**
 * Two or more payments of exactly the same amount within a few minutes (even on different cards or UPI)
 * are usually a retry that charged twice. Remind the user to check for a refund; nothing is done
 * automatically. The reminder clears itself when a refund of that amount arrives.
 */
object DoubleCharge {
    private const val WINDOW_MS = 10 * 60_000L
    private const val WATCH_DAYS = 30L
    private fun nid(amount: Long) = 7100 + (amount % 800).toInt()
    private fun key(amount: Long) = "double_charge_$amount"

    suspend fun check(ctx: Context, db: LyfraDatabase, t: TxnEntity) {
        val prefs = ctx.getSharedPreferences("double_charge", Context.MODE_PRIVATE)
        when (t.direction) {
            "DEBIT" -> {
                val same = db.txns().candidatesForDedupe(t.amountPaise, "DEBIT", t.ts - WINDOW_MS, t.ts + WINDOW_MS)
                if (same.size < 2) return
                val first = same.minOf { it.ts }; val last = same.maxOf { it.ts }
                val via = same.sortedBy { it.ts }.joinToString(", ") { listOfNotNull(it.bank, it.channel).joinToString(" ").ifEmpty { "payment" } + (it.accountLast4?.let { l -> " ··$l" } ?: "") }
                prefs.edit().putLong(key(t.amountPaise), last).apply()
                Reminders.post(ctx, Reminders.CH_REMINDERS, nid(t.amountPaise),
                    "Possible double charge: ${Money.rupees(t.amountPaise)} × ${same.size}",
                    "Paid ${same.size} times between ${LyfraTime.clock(first)} and ${LyfraTime.clock(last)} ($via). " +
                        "If you meant to pay once, check with the bank or shop for a refund. This clears when the refund arrives.")
            }
            "REFUND", "CREDIT" -> {
                val since = prefs.getLong(key(t.amountPaise), 0L)
                if (since == 0L) return
                prefs.edit().remove(key(t.amountPaise)).apply()
                ctx.getSystemService(android.app.NotificationManager::class.java).cancel(nid(t.amountPaise))
                if (t.ts - since > WATCH_DAYS * 86_400_000L) return
                Reminders.post(ctx, Reminders.CH_REMINDERS, nid(t.amountPaise),
                    "Refund received: ${Money.rupees(t.amountPaise)}", "The extra charge from ${LyfraTime.localDate(since)} looks refunded.")
            }
        }
    }
}
