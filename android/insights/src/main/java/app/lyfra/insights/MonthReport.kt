package app.lyfra.insights

import app.lyfra.core.model.LyfraTime
import java.time.YearMonth
import kotlin.math.roundToInt

/** One month vs the month before, from real data only (days without data are left out of averages). */
data class MonthReport(val month: YearMonth, val rows: List<Row>, val topCategories: List<Pair<String, Long>>) {
    /** [better]: true if up is good, false if down is good, null if neither. */
    data class Row(val label: String, val now: String, val before: String?, val changePct: Int?, val better: Boolean?)

    val title: String get() = month.month.name.lowercase().replaceFirstChar { it.uppercase() } + " " + month.year
}

object MonthReports {
    private const val DAY = 24 * 3_600_000L
    private val HIDDEN: Set<String> get() = setOf("com.sec.android.app.launcher", "com.android.systemui") + app.lyfra.core.model.OwnApp.ids

    private class M(
        val spentPaise: Long, val cats: Map<String, Long>, val sleepMin: Double?, val steps: Double?, val screenSec: Double?,
        val mood: Double?, val workouts: Int, val rainyDays: Int?,
    )

    private suspend fun measure(data: LifeData, m: YearMonth): M {
        val fromDate = m.atDay(1).toString(); val toDate = m.atEndOfMonth().toString()
        val from = LyfraTime.dayStartOf(fromDate); val to = LyfraTime.dayStartOf(toDate) + DAY
        val tx = data.txns(from, to).filter { it.direction == "DEBIT" || it.direction == "REFUND" }
        fun signed(t: app.lyfra.core.data.entity.TxnEntity) = if (t.direction == "REFUND") -t.amountPaise else t.amountPaise
        val cats = tx.groupBy { it.category }.mapValues { (_, l) -> l.sumOf(::signed) }.filterValues { it > 0 }
        val inMonth = { d: String -> d in fromDate..toDate }
        val sleep = data.sleep(fromDate).filter { inMonth(it.localDate) }.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin }.toDouble() }
        val steps = data.daily(fromDate).filter { inMonth(it.localDate) }.mapNotNull { it.steps?.takeIf { s -> s > 0 }?.toDouble() }
        val screen = data.usage(from, to).filter { it.pkg !in HIDDEN }.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.fgSeconds }.toDouble() }
        val mood = data.mood(fromDate).filter { inMonth(it.localDate) }.map { it.mood.toDouble() }
        val workouts = data.exercise(fromDate).count { inMonth(it.localDate) && it.end - it.start >= 20 * 60_000L }
        val weather = data.weather(fromDate).filter { inMonth(it.localDate) }
        return M(
            tx.sumOf(::signed).coerceAtLeast(0), cats,
            sleep.values.takeIf { it.size >= 5 }?.average(), steps.takeIf { it.size >= 5 }?.average(),
            screen.values.takeIf { it.size >= 5 }?.average(), mood.takeIf { it.size >= 3 }?.average(), workouts,
            weather.takeIf { it.size >= 15 }?.count { (it.precipMm ?: 0.0) >= 2.0 },
        )
    }

    suspend fun build(data: LifeData, month: YearMonth): MonthReport {
        val a = measure(data, month); val b = measure(data, month.minusMonths(1))
        fun pct(x: Double?, y: Double?) = if (x == null || y == null || y == 0.0) null else ((x - y) / y * 100).roundToInt()
        fun rupees(p: Long) = "₹" + "%,d".format(p / 100)
        val rows = buildList {
            add(MonthReport.Row("Spent", rupees(a.spentPaise), rupees(b.spentPaise).takeIf { b.spentPaise > 0 }, pct(a.spentPaise.toDouble(), b.spentPaise.toDouble().takeIf { it > 0 }), false))
            a.sleepMin?.let { add(MonthReport.Row("Sleep / night", LyfraTime.hm((it * 60).toLong()), b.sleepMin?.let { s -> LyfraTime.hm((s * 60).toLong()) }, pct(it, b.sleepMin), true)) }
            a.steps?.let { add(MonthReport.Row("Steps / day", "%,d".format(it.roundToInt()), b.steps?.let { s -> "%,d".format(s.roundToInt()) }, pct(it, b.steps), true)) }
            a.screenSec?.let { add(MonthReport.Row("Screen / day", LyfraTime.hm(it.toLong()), b.screenSec?.let { s -> LyfraTime.hm(s.toLong()) }, pct(it, b.screenSec), false)) }
            if (a.workouts + b.workouts > 0) add(MonthReport.Row("Workouts", "${a.workouts}", "${b.workouts}", pct(a.workouts.toDouble(), b.workouts.toDouble()), true))
            a.mood?.let { add(MonthReport.Row("Mood", "%.1f/5".format(it), b.mood?.let { m -> "%.1f/5".format(m) }, pct(it, b.mood), true)) }
            a.rainyDays?.let { add(MonthReport.Row("Rainy days", "$it", b.rainyDays?.toString(), null, null)) }
        }
        return MonthReport(month, rows, a.cats.entries.sortedByDescending { it.value }.take(3).map { it.key to it.value })
    }
}
