package app.lyfra.insights

import app.lyfra.core.model.LyfraTime
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Sunday report card: one week (Monday–Sunday) from real data only. Days without data are left out of
 * averages and say so; nothing is estimated. The same JSON is shown on the phone and read by Claude.
 */
data class WeeklyReport(
    val weekStart: LocalDate,
    val sections: List<Section>,
    val highlights: List<String>,
    val focus: String?,
    val metrics: JSONObject,
) {
    data class Row(val label: String, val value: String, val note: String? = null, val good: Boolean? = null)
    data class Section(val title: String, val rows: List<Row>)

    val weekEnd: LocalDate get() = weekStart.plusDays(6)
    val title: String get() = "${weekStart.dayOfMonth} ${mon(weekStart)} – ${weekEnd.dayOfMonth} ${mon(weekEnd)}"
    private fun mon(d: LocalDate) = d.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase)

    fun toJson(): JSONObject = JSONObject()
        .put("week_start", weekStart.toString()).put("week_end", weekEnd.toString()).put("title", title)
        .put("sections", JSONArray().apply {
            sections.forEach { s ->
                put(JSONObject().put("title", s.title).put("rows", JSONArray().apply {
                    s.rows.forEach { r -> put(JSONObject().put("label", r.label).put("value", r.value).put("note", r.note ?: JSONObject.NULL).put("good", r.good ?: JSONObject.NULL)) }
                }))
            }
        })
        .put("highlights", JSONArray(highlights)).put("focus", focus ?: JSONObject.NULL).put("metrics", metrics)
}

object WeeklyReports {
    private const val DAY = 24 * 3_600_000L
    private val HIDDEN: Set<String> get() = setOf("com.sec.android.app.launcher", "com.android.systemui") + app.lyfra.core.model.OwnApp.ids
    private val EATING_OUT = setOf("Dining out", "Food delivery")

    /** Monday of the week [d] falls in. */
    fun weekOf(d: LocalDate): LocalDate = d.with(DayOfWeek.MONDAY)

    private fun rupees(p: Long) = "₹" + "%,d".format(p / 100)
    private fun hm(min: Double) = LyfraTime.hm((min * 60).toLong())

    private class Goals(list: List<app.lyfra.core.data.entity.GoalEntity>) {
        private val by = list.filter { it.active && it.category == null }.associateBy { it.metric }
        fun target(m: String) = by[m]?.target
        fun atMost(m: String) = by[m]?.let { g -> g.direction?.let { it == "at_most" } ?: (m in setOf("screen", "spend", "kcal", "fat", "sugar", "sodium")) }
    }

    suspend fun build(data: LifeData, weekStart: LocalDate): WeeklyReport {
        val end = weekStart.plusDays(6)
        val today = LocalDate.now(LyfraTime.ZONE)
        val lastDay = if (end.isAfter(today)) today else end
        val days = generateSequence(weekStart) { it.plusDays(1) }.takeWhile { !it.isAfter(lastDay) }.map { it.toString() }.toList()
        val prevStart = weekStart.minusDays(7)
        val inWeek = { d: String -> d in days }
        val inPrev = { d: String -> d >= prevStart.toString() && d < weekStart.toString() }
        val from = LyfraTime.dayStartOf(weekStart.toString()); val to = LyfraTime.dayStartOf(end.toString()) + DAY
        val prevFrom = from - 7 * DAY
        val goals = Goals(data.goals())
        val m = JSONObject().put("days_covered", days.size)

        // ---- Health ----
        val sleepAll = data.sleep(prevStart.toString())
        fun nights(f: (String) -> Boolean) = sleepAll.filter { f(it.localDate) }.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin }.toDouble() }
        val sleep = nights(inWeek); val sleepPrev = nights(inPrev)
        val dailyAll = data.daily(prevStart.toString())
        val steps = dailyAll.filter { inWeek(it.localDate) && (it.steps ?: 0L) > 0L }.associate { it.localDate to it.steps!!.toLong() }
        val stepsPrev = dailyAll.filter { inPrev(it.localDate) && (it.steps ?: 0L) > 0L }.map { it.steps!!.toLong() }
        val workoutDays = (data.exercise(weekStart.toString()).filter { inWeek(it.localDate) && it.end - it.start >= 20 * 60_000L }.map { it.localDate } +
            data.workouts(weekStart.toString()).filter { inWeek(it.localDate) && !it.deleted }.map { it.localDate }).toSet()
        val body = data.body(prevStart.minusDays(21).toString())
        val wNow = body.lastOrNull { inWeek(it.localDate) && it.weightKg != null }
        val wBefore = body.lastOrNull { it.localDate < weekStart.toString() && it.weightKg != null }
        val fNow = body.lastOrNull { inWeek(it.localDate) && it.bodyFatPct != null }
        val fBefore = body.lastOrNull { it.localDate < weekStart.toString() && it.bodyFatPct != null }

        val intake = data.intake(weekStart.toString()).filter { inWeek(it.localDate) && !it.deleted }
        val byDay = intake.groupBy { it.localDate }
        val foodDays = byDay.filterValues { l -> l.any { it.kind != "water" } }.keys
        fun hitDays(metric: String, value: (List<app.lyfra.core.data.entity.IntakeEntity>) -> Double): Pair<Int, Int>? {
            val t = goals.target(metric) ?: return null
            val atMost = goals.atMost(metric) ?: false
            val counted = if (metric == "water") byDay.keys else foodDays
            return counted.count { d -> val v = value(byDay[d].orEmpty()); if (atMost) v <= t else v >= t } to counted.size
        }
        val water = hitDays("water") { l -> l.sumOf { it.waterMl ?: 0.0 } }
        val kcal = hitDays("kcal") { l -> l.sumOf { it.kcal ?: 0.0 } }
        val protein = hitDays("protein") { l -> l.sumOf { it.proteinG ?: 0.0 } }

        val health = buildList {
            if (sleep.isNotEmpty()) {
                val a = sleep.values.average(); val short = sleep.values.count { it < 360 }
                m.put("sleep_avg_min", a.roundToInt()).put("short_nights", short)
                add(WeeklyReport.Row("Sleep", "${hm(a)} a night", "${sleep.size} nights" + (if (short > 0) " · $short under 6h" else "") +
                    (sleepPrev.takeIf { it.isNotEmpty() }?.values?.average()?.let { p -> " · ${delta(a - p, "min")} vs last week" } ?: ""),
                    goals.target("sleep")?.let { a >= it }))
            } else add(WeeklyReport.Row("Sleep", "no data"))
            if (steps.isNotEmpty()) {
                val a = steps.values.average()
                m.put("steps_avg", a.roundToInt()).put("steps_total", steps.values.sum())
                add(WeeklyReport.Row("Steps", "%,d a day".format(a.roundToInt()), "%,d total".format(steps.values.sum()) +
                    (stepsPrev.takeIf { it.isNotEmpty() }?.average()?.let { p -> " · " + pctText(a, p) + " vs last week" } ?: ""),
                    goals.target("steps")?.let { a >= it }))
            }
            m.put("workout_days", workoutDays.size)
            add(WeeklyReport.Row("Workouts", "${workoutDays.size} day${if (workoutDays.size == 1) "" else "s"}"))
            if (wNow != null) {
                m.put("weight_kg", wNow.weightKg)
                add(WeeklyReport.Row("Weight", "%.1f kg".format(wNow.weightKg), wBefore?.let { "%+.1f kg since %s".format(wNow.weightKg!! - it.weightKg!!, it.localDate) }))
            }
            if (fNow != null) add(WeeklyReport.Row("Body fat", "%.1f%%".format(fNow.bodyFatPct), fBefore?.let { "%+.1f since %s".format(fNow.bodyFatPct!! - it.bodyFatPct!!, it.localDate) }))
            water?.let { (h, n) -> m.put("water_goal_days", h); add(WeeklyReport.Row("Water target", "$h of $n days", null, n > 0 && h * 2 >= n)) }
            kcal?.let { (h, n) -> m.put("kcal_goal_days", h); add(WeeklyReport.Row("Calories within limit", "$h of $n logged days", null, n > 0 && h * 2 >= n)) }
            protein?.let { (h, n) -> m.put("protein_goal_days", h); add(WeeklyReport.Row("Protein target", "$h of $n logged days", null, n > 0 && h * 2 >= n)) }
            if (foodDays.isEmpty()) add(WeeklyReport.Row("Food log", "nothing logged"))
        }

        // ---- Money ----
        val tx = data.txns(prevFrom, to).filter { it.duplicateOf == null && (it.direction == "DEBIT" || it.direction == "REFUND") }
        fun signed(t: app.lyfra.core.data.entity.TxnEntity) = if (t.direction == "REFUND") -t.amountPaise else t.amountPaise
        val txNow = tx.filter { it.ts >= from }; val txPrev = tx.filter { it.ts < from }
        val cats = txNow.groupBy { it.category }.mapValues { (_, l) -> l.sumOf(::signed) }.filterValues { it > 0 }
        val catsPrev = txPrev.groupBy { it.category }.mapValues { (_, l) -> l.sumOf(::signed) }
        val spent = txNow.sumOf(::signed).coerceAtLeast(0); val spentPrev = txPrev.sumOf(::signed).coerceAtLeast(0)
        val eatOut = txNow.count { it.direction == "DEBIT" && it.category in EATING_OUT }
        val eatOutPrev = txPrev.count { it.direction == "DEBIT" && it.category in EATING_OUT }
        m.put("spent_paise", spent).put("spent_prev_paise", spentPrev).put("eating_out", eatOut)
        m.put("categories", JSONObject().apply { cats.forEach { (k, v) -> put(k, JSONObject().put("paise", v).put("prev_paise", catsPrev[k] ?: 0)) } })
        val money = buildList {
            add(WeeklyReport.Row("Spent", rupees(spent), if (spentPrev > 0) "${rupees(spentPrev)} last week" else null, if (spentPrev > 0) spent <= spentPrev else null))
            cats.entries.sortedByDescending { it.value }.take(6).forEach { (c, p) ->
                val before = catsPrev[c] ?: 0
                add(WeeklyReport.Row(c, rupees(p), if (before > 0) "${if (p >= before) "▲" else "▼"} ${rupees(abs(p - before))}" else "new this week"))
            }
            add(WeeklyReport.Row("Eating out / delivery", "$eatOut time${if (eatOut == 1) "" else "s"}", "$eatOutPrev last week", eatOut <= eatOutPrev))
        }

        // ---- Habits ----
        val usage = data.usage(prevFrom, to).filter { it.pkg !in HIDDEN }
        val screen = usage.filter { inWeek(it.localDate) }.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.fgSeconds }.toDouble() }
        val screenPrev = usage.filter { inPrev(it.localDate) }.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.fgSeconds }.toDouble() }
        // A late night: the night's main sleep began after 01:00.
        val late = sleepAll.filter { inWeek(it.localDate) }.groupBy { it.localDate }.values.mapNotNull { l -> l.maxByOrNull { it.durationMin } }
            .count { s -> val h = LyfraTime.hourOfDay(s.start); h in 1..5 }
        val habits = buildList {
            if (screen.isNotEmpty()) {
                val a = screen.values.average()
                m.put("screen_avg_min", (a / 60).roundToInt())
                add(WeeklyReport.Row("Screen time", "${LyfraTime.hm(a.toLong())} a day",
                    screenPrev.takeIf { it.isNotEmpty() }?.values?.average()?.let { p -> pctText(a, p) + " vs last week" },
                    goals.target("screen")?.let { a / 60 <= it }))
            }
            if (sleep.isNotEmpty()) { m.put("late_nights", late); add(WeeklyReport.Row("Late nights (asleep after 1 am)", "$late", null, late <= 1)) }
        }

        // ---- Streaks (consecutive days up to the last day of the week) ----
        fun streak(ok: (String) -> Boolean?): Int {
            var n = 0; var d = lastDay
            while (true) { val r = ok(d.toString()) ?: break; if (!r) break; n++; d = d.minusDays(1) }
            return n
        }
        val stepGoal = goals.target("steps"); val sleepGoal = goals.target("sleep"); val waterGoal = goals.target("water")
        val allSteps = dailyAll.associate { it.localDate to (it.steps ?: 0L) }
        val allSleep = sleepAll.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin } }
        val streaks = buildList {
            stepGoal?.let { g -> streak { d -> allSteps[d]?.let { it >= g } }.takeIf { it >= 2 }?.let { add(WeeklyReport.Row("Steps goal", "$it days in a row")) } }
            sleepGoal?.let { g -> streak { d -> allSleep[d]?.let { it >= g } }.takeIf { it >= 2 }?.let { add(WeeklyReport.Row("Sleep goal", "$it nights in a row")) } }
            waterGoal?.let { g -> streak { d -> byDay[d]?.let { l -> l.sumOf { it.waterMl ?: 0.0 } >= g } }.takeIf { it >= 2 }?.let { add(WeeklyReport.Row("Water goal", "$it days in a row")) } }
        }

        // ---- Highlights & one focus ----
        val highlights = buildList {
            steps.maxByOrNull { it.value }?.let { (d, s) -> add("Most active: ${dayName(d)}, %,d steps".format(s)) }
            sleep.maxByOrNull { it.value }?.let { (d, s) -> add("Best sleep: ${dayName(d)}, ${hm(s)}") }
            cats.entries.mapNotNull { (c, p) -> catsPrev[c]?.let { b -> c to b - p } }.filter { it.second > 0 }.maxByOrNull { it.second }
                ?.let { (c, saved) -> add("Spent ${rupees(saved)} less on $c than last week") }
            if (workoutDays.size >= 3) add("${workoutDays.size} workout days")
        }
        val focus = when {
            sleepGoal != null && sleep.isNotEmpty() && sleep.values.average() < sleepGoal - 20 ->
                "Sleep: you averaged ${hm(sleep.values.average())} against ${hm(sleepGoal)}. Try being in bed 30 min earlier on work nights."
            late >= 3 -> "Bedtime: $late late nights. Pick a fixed lights-out time for next week."
            stepGoal != null && steps.isNotEmpty() && steps.values.average() < stepGoal * 0.8 ->
                "Steps: %,d a day against %,d. A 20-minute walk after lunch adds about 2,500.".format(steps.values.average().roundToInt(), stepGoal.roundToInt())
            spentPrev > 0 && spent > spentPrev * 1.25 -> "Spending: ${rupees(spent - spentPrev)} more than last week. Check the categories that grew."
            eatOut > 4 -> "Eating out: $eatOut times. Plan two more home-cooked dinners."
            water != null && water.second > 0 && water.first * 2 < water.second -> "Water: target hit on ${water.first} of ${water.second} days. Keep a bottle on your desk."
            else -> null
        }
        return WeeklyReport(weekStart, listOf(
            WeeklyReport.Section("Health", health), WeeklyReport.Section("Money", money),
            WeeklyReport.Section("Habits", habits), WeeklyReport.Section("Streaks", streaks),
        ).filter { it.rows.isNotEmpty() }, highlights, focus, m)
    }

    private fun dayName(d: String) = LocalDate.parse(d).dayOfWeek.name.take(3).lowercase().replaceFirstChar(Char::uppercase)
    private fun delta(min: Double, unit: String) = (if (min >= 0) "+" else "−") + hm(abs(min)).let { if (unit == "min") it else it }
    private fun pctText(a: Double, b: Double) = if (b == 0.0) "" else ((a - b) / b * 100).roundToInt().let { (if (it >= 0) "+" else "") + "$it%" }
}
