package app.lyfra.insights

import app.lyfra.core.model.LyfraTime
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** Something learned about the user. [key] is stable so a newer finding replaces the old one. */
data class Finding(
    val key: String,
    val title: String,
    val body: String,
    /** Number of days/nights behind the finding. */
    val n: Int,
    /** Spearman r for correlations; null for descriptive facts. */
    val r: Double? = null,
    val group: String,
    /** Short headline for tiles, e.g. "00:56" with "usual bedtime". */
    val big: String? = null,
    val small: String? = null,
)

/**
 * Plain statistics over the last 60 days (spec 6, "Pattern insights"). Descriptive facts need
 * ≥ 7 data points; correlations need ≥ 20 paired days and |r| > 0.4, and always state n.
 * No LLM involved.
 */
class PatternEngine(private val data: LifeData) {
    private val day = 24 * 3_600_000L

    suspend fun run(now: Long): List<Finding> {
        val today = LocalDate.now(LyfraTime.ZONE)
        val dates = (60 downTo 1).map { today.minusDays(it.toLong()).toString() } // complete days only
        val from = LyfraTime.dayStartOf(dates.first())
        val to = LyfraTime.dayStart(now)
        val fromDate = dates.first()

        val sleeps = data.sleep(fromDate)
        val daily = data.daily(fromDate).associateBy { it.localDate }
        val exercise = data.exercise(fromDate)
        val txns = data.txns(from, to)
        val cal = data.calendar(from, to)
        val usage = data.usage(from - 6 * 3_600_000L, to)
        val sessions = data.screenSessions(from - day, to + 12 * 3_600_000L)
        val battery = data.battery(from - day)
        val notifs = data.notifications(from, to)

        val nights = Rhythm.nights(dates + today.toString(), sleeps, sessions, battery)
        val out = mutableListOf<Finding>()

        // ---------- Rhythm ----------
        val beds = nights.mapNotNull { it.bedtime }.map(Rhythm::eveningMinutes)
        val wakes = nights.mapNotNull { it.wake }.map(Rhythm::morningMinutes)
        if (beds.size >= 7 && wakes.size >= 7) {
            val sd = Stats.stdev(beds) ?: 0.0
            val consistency = when { sd < 30 -> "very consistent"; sd < 60 -> "fairly consistent"; else -> "irregular" }
            out += Finding("rhythm.sleep_window", "Your sleep window",
                "Usually asleep around ${Rhythm.formatEvening(Stats.median(beds)!!)} and up around ${Rhythm.formatMorning(Stats.median(wakes)!!)}. " +
                    "Bedtime is $consistency (varies ±${sd.roundToInt()} min).", beds.size, group = "Rhythm",
                big = Rhythm.formatEvening(Stats.median(beds)!!), small = "usual bedtime · up ${Rhythm.formatMorning(Stats.median(wakes)!!)}")
        }
        val weekdayBed = nights.filter { isWorkNight(it.date) }.mapNotNull { it.bedtime }.map(Rhythm::eveningMinutes)
        val weekendBed = nights.filter { !isWorkNight(it.date) }.mapNotNull { it.bedtime }.map(Rhythm::eveningMinutes)
        if (weekdayBed.size >= 5 && weekendBed.size >= 3) {
            val diff = Stats.median(weekendBed)!! - Stats.median(weekdayBed)!!
            if (abs(diff) >= 30) out += Finding("rhythm.weekend_shift", "Weekend shift",
                "On weekends you go to bed ${abs(diff).roundToInt()} min ${if (diff > 0) "later" else "earlier"} than on work nights " +
                    "(${Rhythm.formatEvening(Stats.median(weekendBed)!!)} vs ${Rhythm.formatEvening(Stats.median(weekdayBed)!!)}).",
                weekdayBed.size + weekendBed.size, group = "Rhythm",
                big = "${if (diff > 0) "+" else "−"}${abs(diff).roundToInt()} min", small = "weekend bedtime shift")
        }
        val plugs = nights.mapNotNull { it.plugIn }.map(Rhythm::eveningMinutes)
        if (plugs.size >= 5) out += Finding("rhythm.plug_in", "Phone on charge",
            "You usually put your phone on charge for the night around ${Rhythm.formatEvening(Stats.median(plugs)!!)}.", plugs.size, group = "Rhythm",
            big = Rhythm.formatEvening(Stats.median(plugs)!!), small = "phone on charge")
        val pickupLag = nights.mapNotNull { n -> if (n.sleepEnd != null && n.firstPickup != null) (n.firstPickup - n.sleepEnd) / 60_000.0 else null }
            .filter { it in -60.0..180.0 }
        if (pickupLag.size >= 5) {
            val m = Stats.median(pickupLag)!!
            out += Finding("rhythm.first_pickup", "Morning phone",
                if (m <= 2) "You reach for your phone the moment you wake up."
                else if (m <= 5) "You pick up your phone within ${m.roundToInt()} min of waking."
                else "You usually pick up your phone about ${m.roundToInt()} min after waking.", pickupLag.size, group = "Rhythm",
                big = if (m <= 2) "0 min" else "${m.roundToInt()} min", small = "wake → phone")
        }
        val lastUseVsSleep = nights.mapNotNull { n -> if (n.sleepStart != null && n.lastUse != null) (n.sleepStart - n.lastUse) / 60_000.0 else null }
            .filter { it in -120.0..240.0 }
        if (lastUseVsSleep.size >= 5) {
            val m = Stats.median(lastUseVsSleep)!!
            out += Finding("rhythm.phone_to_sleep", "Phone → sleep",
                if (m <= 10) "You typically fall asleep within ${m.coerceAtLeast(0.0).roundToInt()} min of putting the phone down."
                else "It usually takes you ~${m.roundToInt()} min to fall asleep after putting the phone down.", lastUseVsSleep.size, group = "Rhythm",
                big = "${m.coerceAtLeast(0.0).roundToInt()} min", small = "phone down → asleep")
        }

        // ---------- Sleep & activity ----------
        val sleepByDate = sleeps.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin }.toDouble() }
        if (sleepByDate.size >= 7) {
            val wk = sleepByDate.filterKeys { isWorkNight(it) }.values.toList()
            val we = sleepByDate.filterKeys { !isWorkNight(it) }.values.toList()
            val avg = sleepByDate.values.average()
            out += Finding("sleep.average", "Sleep",
                "You average ${LyfraTime.hm((avg * 60).toLong())} a night" +
                    (if (wk.size >= 3 && we.size >= 2) " (${LyfraTime.hm((wk.average() * 60).toLong())} on work nights, ${LyfraTime.hm((we.average() * 60).toLong())} on weekends)" else "") +
                    ". ${sleepByDate.values.count { it < 360 }} of ${sleepByDate.size} nights were under 6h.", sleepByDate.size, group = "Health",
                big = LyfraTime.hm((avg * 60).toLong()), small = "average sleep")
        }
        val stepDays = dates.mapNotNull { d -> daily[d]?.steps?.let { d to it } }.filter { it.second > 0 }
        if (stepDays.size >= 14) {
            val byDow = stepDays.groupBy { LocalDate.parse(it.first).dayOfWeek }.mapValues { (_, l) -> l.map { it.second }.average() }
            val best = byDow.maxBy { it.value }; val worst = byDow.minBy { it.value }
            out += Finding("activity.weekday", "Most active day",
                "${pretty(best.key)} is your most active day (avg ${"%,d".format(best.value.roundToInt())} steps); ${pretty(worst.key)} the least (${"%,d".format(worst.value.roundToInt())}).",
                stepDays.size, group = "Health", big = pretty(best.key).take(3), small = "most active day · ${"%,d".format(best.value.roundToInt())} steps")
        }

        // ---------- Phone ----------
        val visibleUsage = usage.filter { it.hourStart >= from && it.pkg !in HIDDEN_APPS }
        val perDayUsage = visibleUsage.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.fgSeconds } }
        if (perDayUsage.size >= 5) {
            val byHour = DoubleArray(24)
            visibleUsage.forEach { byHour[LyfraTime.hourOfDay(it.hourStart)] += it.fgSeconds.toDouble() }
            val peak = byHour.indices.maxBy { byHour[it] }
            val typical = Stats.median(perDayUsage.values.map { it.toDouble() })!!.toLong()
            val top = visibleUsage.groupBy { it.pkg }.mapValues { (_, l) -> l.sumOf { it.fgSeconds } / perDayUsage.size }.maxBy { it.value }
            out += Finding("phone.peak", "Phone habits",
                "A typical day has ${LyfraTime.hm(typical)} of screen time, busiest around %02d:00. Most of it goes to ${appName(top.key)} (~${LyfraTime.hm(top.value)}/day).".format(peak),
                perDayUsage.size, group = "Phone", big = LyfraTime.hm(typical), small = "typical screen time")
        }

        // ---------- Money ----------
        moneyRhythm(dates, txns)?.let { out += it }
        val food = txns.filter { it.direction == "DEBIT" && it.category == "Food delivery" }
        val foodOrders = notifs.filter { it.parsedType == "OrderPlaced" && it.pkg in AppGroups.FOOD_APPS }.map { it.ts } + food.map { it.ts }
        if (foodOrders.size >= 5) {
            val hours = foodOrders.map { LyfraTime.hourOfDay(it) }
            val peak = hours.groupingBy { it }.eachCount().maxBy { it.value }.key
            out += Finding("money.food_time", "Food delivery",
                "${food.size} food-delivery payments (₹${"%,d".format(food.sumOf { it.amountPaise } / 100)}) in 60 days; most orders land around %02d:00.".format(peak),
                foodOrders.size, group = "Money", big = "%02d:00".format(peak), small = "usual food order")
        }
        recurring(txns.filter { it.direction == "DEBIT" })?.let { out += it }

        // ---------- Work ----------
        val meetingsByDate = Meetings.of(cal).groupBy { it.localDate }.mapValues { (d, l) ->
            val ds = LyfraTime.dayStartOf(d); Meetings.hours(l, ds, ds + day)
        }.filterValues { it > 0 }
        if (meetingsByDate.size >= 5) {
            val byDow = meetingsByDate.entries.groupBy { LocalDate.parse(it.key).dayOfWeek }.mapValues { (_, l) -> l.map { it.value }.average() }
            val top = byDow.maxBy { it.value }
            out += Finding("work.meetings", "Meetings",
                "${pretty(top.key)} is your heaviest meeting day (avg %.1fh). You spend about %.1fh a week in meetings.".format(top.value, meetingsByDate.values.sum() / dates.size * 7),
                meetingsByDate.size, group = "Work", big = "%.0fh".format(meetingsByDate.values.sum() / dates.size * 7), small = "meetings a week")
        }

        // ---------- Correlations (n ≥ 20, |r| > 0.4) ----------
        fun corr(key: String, title: String, pairs: List<Pair<Double, Double>>, pos: String, neg: String, group: String) {
            if (pairs.size < 20) return
            val r = Stats.spearman(pairs.map { it.first }, pairs.map { it.second }) ?: return
            if (abs(r) <= 0.4) return
            out += Finding(key, title, (if (r > 0) pos else neg) + " (r = %.2f, %d days)".format(r, pairs.size), pairs.size, r, "Connections",
                big = if (r > 0) "↗" else "↘", small = title)
        }
        val lateUse = dates.associateWith { d ->
            val ds = LyfraTime.dayStartOf(d)
            usage.filter { it.hourStart >= ds - 2 * 3_600_000L && it.hourStart < ds + 3 * 3_600_000L && it.pkg !in IGNORED }.sumOf { it.fgSeconds } / 60.0
        }
        corr("corr.late_phone_sleep", "Late-night phone vs sleep",
            dates.mapNotNull { d -> sleepByDate[d]?.let { lateUse[d]!! to it } }.filter { it.first > 0 || it.second > 0 },
            "Oddly, more phone use after 22:00 goes with longer sleep",
            "More phone use after 22:00 goes with shorter sleep", "Connections")
        corr("corr.steps_sleep", "Steps vs that night's sleep",
            dates.mapNotNull { d -> val next = LocalDate.parse(d).plusDays(1).toString(); val s = daily[d]?.steps; val sl = sleepByDate[next]; if (s != null && sl != null) s.toDouble() to sl else null },
            "More active days are followed by longer sleep", "More active days are followed by shorter sleep", "Connections")
        corr("corr.meetings_food", "Meetings vs food delivery",
            dates.map { d -> (meetingsByDate[d] ?: 0.0) to food.filter { it.localDate == d }.sumOf { it.amountPaise } / 100.0 }.filter { it.first > 0 || it.second > 0 },
            "Meeting-heavy days come with more food delivery", "Meeting-heavy days come with less food delivery", "Connections")
        val workoutDays = exercise.filter { it.end - it.start >= 20 * 60_000L }.map { it.localDate }.toSet()
        val rhrNext = dates.mapNotNull { d -> daily[LocalDate.parse(d).plusDays(1).toString()]?.restingHr?.let { d to it } }
        if (workoutDays.size >= 5 && rhrNext.size >= 20) {
            val w = rhrNext.filter { it.first in workoutDays }.map { it.second }
            val nw = rhrNext.filter { it.first !in workoutDays }.map { it.second }
            if (w.size >= 5 && nw.size >= 5 && abs(w.average() - nw.average()) >= 1.0) out += Finding("corr.workout_rhr", "Workouts vs resting heart rate",
                "The morning after a workout your resting HR is %.1f bpm %s (%.0f vs %.0f; %d workout days, %d other days).".format(
                    abs(w.average() - nw.average()), if (w.average() > nw.average()) "higher" else "lower", w.average(), nw.average(), w.size, nw.size),
                w.size + nw.size, group = "Connections",
                big = "%s%.1f bpm".format(if (w.average() > nw.average()) "+" else "−", abs(w.average() - nw.average())), small = "resting HR after workouts")
        }
        // ---------- Sleep regularity ----------
        SleepRegularity.of(sleeps, dates)?.let { sr ->
            val jl = sr.weekendShiftMin
            out += Finding("sleep.regularity", "Sleep regularity",
                "Your Sleep Regularity Index is ${sr.index}/100: how alike your sleep and wake timing is from one day to the next (80+ is very regular)." +
                    (jl?.let { " Mid-sleep on weekends is ${LyfraTime.hm(abs(it) * 60L)} ${if (it >= 0) "later" else "earlier"} than on work nights (social jet lag)." } ?: ""),
                sr.pairs, group = "Health", big = "${sr.index}", small = "sleep regularity /100")
        }

        // ---------- Weather ----------
        val weather = data.weather(fromDate).associateBy { it.localDate }
        val wetDry = stepDays.mapNotNull { (d, st) -> weather[d]?.precipMm?.let { (it >= 2.0) to st } }
        val wet = wetDry.filter { it.first }.map { it.second }; val dry = wetDry.filter { !it.first }.map { it.second }
        if (wet.size >= 5 && dry.size >= 5) {
            val pct = ((wet.average() - dry.average()) / dry.average() * 100).roundToInt()
            if (abs(pct) >= 10) out += Finding("weather.rain_steps", "Rain and walking",
                "On rainy days you walk ${"%,d".format(wet.average().roundToInt())} steps vs ${"%,d".format(dry.average().roundToInt())} on dry days (${wet.size} rainy, ${dry.size} dry days).",
                wet.size + dry.size, group = "Connections", big = "${if (pct > 0) "+" else "−"}${abs(pct)}%", small = "steps on rainy days")
        }

        // ---------- Mood (your own check-ins) ----------
        val mood = data.mood(fromDate).associate { it.localDate to it.mood.toDouble() }
        if (mood.size >= 7) {
            out += Finding("mood.average", "Mood", "Your end-of-day mood averages %.1f out of 5 over %d check-ins.".format(mood.values.average(), mood.size),
                mood.size, group = "Mood", big = "%.1f".format(mood.values.average()), small = "average mood /5")
        }
        corr("corr.sleep_mood", "Sleep vs mood", mood.mapNotNull { (d, m) -> sleepByDate[d]?.let { it to m } },
            "You rate your day higher after longer sleep", "Oddly, you rate your day higher after shorter sleep", "Connections")
        corr("corr.steps_mood", "Steps vs mood", mood.mapNotNull { (d, m) -> daily[d]?.steps?.let { it.toDouble() to m } },
            "More active days get better mood ratings", "More active days get lower mood ratings", "Connections")
        corr("corr.screen_mood", "Screen time vs mood", mood.mapNotNull { (d, m) -> perDayUsage[d]?.let { it.toDouble() to m } },
            "Days with more screen time get better mood ratings", "Days with more screen time get lower mood ratings", "Connections")

        // ---------- Workouts vs that night's sleep (Fitbit sessions + gym log) ----------
        val trainDays = (exercise.filter { it.end - it.start >= 20 * 60_000L }.map { it.localDate } + data.workouts(fromDate).map { it.localDate }).toSet()
        val deepByDate = sleeps.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.deepMin }.toDouble() }
        val after = dates.mapNotNull { d -> val n = LocalDate.parse(d).plusDays(1).toString(); sleepByDate[n]?.let { Triple(d in trainDays, it, deepByDate[n] ?: 0.0) } }
        val on = after.filter { it.first }; val off = after.filter { !it.first }
        if (on.size >= 5 && off.size >= 5) {
            val dMin = on.map { it.second }.average() - off.map { it.second }.average()
            val dDeep = on.map { it.third }.average() - off.map { it.third }.average()
            if (abs(dMin) >= 10 || abs(dDeep) >= 5) out += Finding("health.workout_sleep", "Workouts and sleep",
                "After workout days you sleep ${LyfraTime.hm((abs(dMin) * 60).toLong())} ${if (dMin >= 0) "longer" else "less"}" +
                    (if (abs(dDeep) >= 3) " with ${abs(dDeep).roundToInt()} min ${if (dDeep >= 0) "more" else "less"} deep sleep" else "") +
                    " (${on.size} workout days vs ${off.size} others).",
                on.size + off.size, group = "Health", big = "${if (dMin >= 0) "+" else "−"}${abs(dMin).roundToInt()} min", small = "sleep after workouts")
        }

        // ---------- What goes with your sleep (evening of day d → night ending d+1) ----------
        val intake = data.intake(fromDate)
        fun minuteOf(ts: Long) = LyfraTime.hourOfDay(ts) * 60 + ((ts - LyfraTime.hourStart(ts)) / 60_000).toInt()
        fun nightAfter(d: String) = sleepByDate[LocalDate.parse(d).plusDays(1).toString()]
        fun sleepGap(key: String, title: String, flagged: Set<String>, what: String, short: String) {
            val pairs = dates.mapNotNull { d -> nightAfter(d)?.let { (d in flagged) to it } }
            val on = pairs.filter { it.first }.map { it.second }; val off = pairs.filter { !it.first }.map { it.second }
            if (on.size < 5 || off.size < 5) return
            val diff = on.average() - off.average()
            if (abs(diff) < 15) return
            out += Finding(key, title, "After $what you sleep ${LyfraTime.hm((abs(diff) * 60).toLong())} ${if (diff < 0) "less" else "more"} " +
                "(${LyfraTime.hm((on.average() * 60).toLong())} vs ${LyfraTime.hm((off.average() * 60).toLong())}; ${on.size} vs ${off.size} nights).",
                on.size + off.size, group = "Connections", big = "${if (diff < 0) "−" else "+"}${abs(diff).roundToInt()} min", small = short)
        }
        sleepGap("sleep.late_meal", "Late meals and sleep",
            intake.filter { it.kind == "food" && minuteOf(it.ts) >= 21 * 60 + 30 }.map { it.localDate }.toSet(), "eating after 21:30", "sleep after a late meal")
        sleepGap("sleep.caffeine", "Afternoon caffeine and sleep",
            intake.filter { (it.caffeineMg ?: 0.0) > 0 && minuteOf(it.ts) >= 14 * 60 }.map { it.localDate }.toSet(), "caffeine after 14:00", "sleep after late caffeine")
        sleepGap("sleep.late_workout", "Late workouts and sleep",
            exercise.filter { minuteOf(it.end) >= 20 * 60 && it.end - it.start >= 20 * 60_000L }.map { it.localDate }.toSet(), "a workout ending after 20:00", "sleep after late workouts")
        // Alcohol vs next-morning HRV.
        val drinkDays = intake.filter { (it.alcoholUnits ?: 0.0) > 0 }.map { it.localDate }.toSet()
        val hrvNext = dates.mapNotNull { d -> daily[LocalDate.parse(d).plusDays(1).toString()]?.hrvMs?.let { (d in drinkDays) to it } }
        val hOn = hrvNext.filter { it.first }.map { it.second }; val hOff = hrvNext.filter { !it.first }.map { it.second }
        if (hOn.size >= 3 && hOff.size >= 10) {
            val pct = ((hOn.average() - hOff.average()) / hOff.average() * 100).roundToInt()
            if (abs(pct) >= 5) out += Finding("health.alcohol_hrv", "Alcohol and recovery",
                "The morning after drinking your HRV is ${abs(pct)}% ${if (pct < 0) "lower" else "higher"} (${hOn.average().roundToInt()} vs ${hOff.average().roundToInt()} ms; ${hOn.size} vs ${hOff.size} mornings).",
                hOn.size + hOff.size, group = "Connections", big = "${if (pct < 0) "−" else "+"}${abs(pct)}%", small = "HRV after drinking")
        }
        // Recovery average.
        val rec = data.recovery(fromDate).mapNotNull { it.score }
        if (rec.size >= 7) out += Finding("health.recovery", "Recovery",
            "Your morning recovery averages ${rec.average().roundToInt()}/100 over ${rec.size} days; ${rec.count { it < 50 }} were low (under 50).",
            rec.size, group = "Health", big = "${rec.average().roundToInt()}", small = "average recovery /100")

        // ---------- Commute ----------
        val commutes = data.commutes()
        val toWork = commutes.filter { it.toOffice }; val toHome = commutes.filter { !it.toOffice }
        if (toWork.size >= 3) {
            val m = Stats.median(toWork.map { it.minutes.toDouble() })!!.roundToInt()
            val leave = Stats.median(toWork.map { (LyfraTime.hourOfDay(it.start) * 60 + ((it.start - LyfraTime.hourStart(it.start)) / 60_000)).toDouble() })!!.roundToInt()
            out += Finding("work.commute", "Commute",
                "Your drive to the office takes about $m min (median of ${toWork.size})" +
                    (if (toHome.size >= 3) ", and ${Stats.median(toHome.map { it.minutes.toDouble() })!!.roundToInt()} min home" else "") +
                    ". You usually leave home around %02d:%02d.".format(leave / 60, leave % 60),
                commutes.size, group = "Work", big = "$m min", small = "drive to office")
        }
        return out
    }

    /**
     * Typical spending day, not an average: one big purchase (e.g. ₹1.38L on one Saturday) would
     * otherwise read as "₹12k a day". Purchases over ₹10,000 are reported separately as one-offs,
     * refunds are netted, and the comparison uses the median of days with any spending.
     */
    fun moneyRhythm(dates: List<String>, txns: List<app.lyfra.core.data.entity.TxnEntity>): Finding? {
        val big = 10_000_00L
        val net = txns.filter { it.direction == "DEBIT" || it.direction == "REFUND" }
        val refunds = net.filter { it.direction == "REFUND" }
        val refunded = net.filter { d -> d.direction == "DEBIT" && refunds.any { r -> r.amountPaise == d.amountPaise && r.merchantNorm == d.merchantNorm } }.toSet()
        val oneOffs = net.filter { it.direction == "DEBIT" && it.amountPaise >= big && it !in refunded }
        val everyday = net.filter { !(it.direction == "DEBIT" && it.amountPaise >= big) && it !in refunded &&
            !(it.direction == "REFUND" && it.amountPaise >= big) }
        val perDay = dates.associateWith { d ->
            everyday.filter { it.localDate == d }.sumOf { if (it.direction == "REFUND") -it.amountPaise else it.amountPaise }.coerceAtLeast(0)
        }
        val spendDays = perDay.filterValues { it > 0 }
        if (spendDays.size < 10) return null
        fun med(l: Collection<Long>) = Stats.median(l.map { it.toDouble() })?.let { (it / 100).roundToInt() } ?: 0
        val we = spendDays.filterKeys { !isWorkday(it) }.values
        val wd = spendDays.filterKeys { isWorkday(it) }.values
        val body = StringBuilder()
        body.append("On a typical day you spend about ₹${"%,d".format(med(spendDays.values))}")
        if (we.size >= 3 && wd.size >= 3) body.append(" (weekends ₹${"%,d".format(med(we))}, weekdays ₹${"%,d".format(med(wd))})")
        body.append(". You spent something on ${spendDays.size} of ${dates.size} days.")
        if (oneOffs.isNotEmpty()) {
            body.append(" Not counted above: ${oneOffs.size} big purchase${if (oneOffs.size > 1) "s" else ""} over ₹10,000 totalling ₹${"%,d".format(oneOffs.sumOf { it.amountPaise } / 100)}")
            val top = oneOffs.groupBy { it.merchantNorm ?: "Unknown" }.mapValues { (_, l) -> l.sumOf { it.amountPaise } }.maxBy { it.value }
            body.append(" (largest: ${top.key} ₹${"%,d".format(top.value / 100)}).")
        }
        return Finding("money.weekend", "Spending rhythm", body.toString(), spendDays.size, group = "Money",
            big = "₹${"%,d".format(med(spendDays.values))}", small = "typical spending day")
    }

    private fun recurring(debits: List<app.lyfra.core.data.entity.TxnEntity>): Finding? {
        val subs = debits.filter { it.merchantNorm != null && it.merchantNorm != "Unknown" }
            .groupBy { it.merchantNorm!! }
            // Subscriptions/bills: once a month, near-identical amount, not everyday spending categories
            // (two ₹1,500 fuel fills in two months are not a subscription).
            .filter { (_, l) ->
                val months = l.map { it.localDate.take(7) }.distinct()
                months.size >= 2 && l.size == months.size &&
                    l.first().category !in setOf("Fuel", "Local shops", "Food delivery", "Groceries", "Dining out", "Shopping", "Transfers", "Cash", "Vehicle") &&
                    l.map { it.amountPaise }.let { a -> a.max() - a.min() <= a.max() / 20 }
            }
            .map { (m, l) -> m to l.last().amountPaise }
            .sortedByDescending { it.second }
        if (subs.isEmpty()) return null
        return Finding("money.recurring", "Recurring payments",
            "Looks like regular monthly payments: " + subs.take(6).joinToString(", ") { "${it.first} ₹${"%,d".format(it.second / 100)}" } +
                ". Total ≈ ₹${"%,d".format(subs.sumOf { it.second } / 100)}/month.", subs.size, group = "Money",
            big = "₹${"%,d".format(subs.sumOf { it.second } / 100)}", small = "recurring a month")
    }

    companion object {
        private val IGNORED: Set<String> get() = setOf("com.sec.android.app.launcher", "com.android.systemui") + app.lyfra.core.model.OwnApp.ids
        fun isWorkday(date: String) = LocalDate.parse(date).dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        /** A "work night" is the night before a workday (date = the morning after). */
        fun isWorkNight(date: String) = isWorkday(date)
        fun pretty(d: DayOfWeek) = d.name.lowercase().replaceFirstChar { it.uppercase() }
    }
}

private fun appName(pkg: String) = when (pkg) {
    "com.instagram.android" -> "Instagram"; "com.whatsapp" -> "WhatsApp"; "com.google.android.youtube" -> "YouTube"
    "com.anthropic.claude" -> "Claude"; "com.android.chrome" -> "Chrome"; "com.twitter.android" -> "X"
    else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
}
