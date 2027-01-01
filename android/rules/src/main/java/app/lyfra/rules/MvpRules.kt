package app.lyfra.rules

import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.AppGroups
import app.lyfra.insights.Rhythm
import app.lyfra.insights.Stats
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN = 60_000L
private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

private fun rupees(p: Long) = "₹" + "%,d".format(p / 100)
private fun dateOf(ts: Long) = Instant.ofEpochMilli(ts).atZone(LyfraTime.ZONE).toLocalDate()
private fun minuteOfDay(ts: Long) = LyfraTime.hourOfDay(ts) * 60 + ((ts - LyfraTime.hourStart(ts)) / MIN).toInt()
private fun isWorkday(d: LocalDate) = d.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
private fun isWfh(ctx: RuleContext, d: LocalDate) = isWorkday(d) && d.dayOfWeek.value !in ctx.officeDays

/** 1. Morning briefing: first screen-on after 06:30, or the hourly run if the phone wasn't touched. */
object MorningBriefing : Rule {
    override val id = "morning_briefing"
    override val name = "Morning briefing"
    override val description = "First pickup after 06:30: last night's sleep, resting HR, today's meetings, yesterday's spend."
    override val triggers = setOf(Trigger.SCREEN_ON, Trigger.HOURLY)
    override val cooldownMs = 18 * HOUR

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val m = minuteOfDay(ctx.now)
        if (m < 6 * 60 + 30 || m > 11 * 60) return null
        if (ctx.trigger == Trigger.HOURLY && m < 8 * 60) return null
        val today = dateOf(ctx.now)
        val dayStart = LyfraTime.dayStart(ctx.now)
        val parts = mutableListOf<String>()
        ctx.data.recovery(LyfraTime.localDate(ctx.now)).firstOrNull { it.localDate == LyfraTime.localDate(ctx.now) }?.score?.let { sc ->
            parts += "Recovery $sc" + when { sc >= 75 -> " (ready)"; sc >= 50 -> ""; else -> " (go easy)" }
        }

        val sleeps = ctx.data.sleep(today.minusDays(7).toString())
        val byDate = sleeps.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin } }
        byDate[today.toString()]?.let { last ->
            val prev = byDate.filterKeys { it != today.toString() }.values
            val diff = if (prev.isNotEmpty()) last - prev.average() else null
            parts += "Slept ${LyfraTime.hm(last * 60L)}" + (diff?.let { d ->
                if (abs(d) < 10) " (about your avg)" else " (${LyfraTime.hm(abs(d).toLong() * 60)} ${if (d < 0) "below" else "above"} avg)"
            } ?: "")
        }
        val daily = ctx.data.daily(today.minusDays(7).toString())
        val rhr = daily.firstOrNull { it.localDate == today.toString() }?.restingHr
        val rhrAvg = daily.filter { it.localDate != today.toString() }.mapNotNull { it.restingHr }.takeIf { it.isNotEmpty() }?.average()
        if (rhr != null && rhrAvg != null && abs(rhr - rhrAvg) >= 3) parts += "Resting HR ${rhr.roundToInt()} (usually ${rhrAvg.roundToInt()})"

        val meetings = app.lyfra.insights.Meetings.of(ctx.data.calendar(dayStart, dayStart + DAY))
        parts += when (meetings.size) {
            0 -> "No meetings today"
            1 -> "1 meeting at ${LyfraTime.clock(meetings.first().start)}"
            else -> "${meetings.size} meetings, first at ${LyfraTime.clock(meetings.minOf { it.start })}"
        } + if (isWorkday(today)) (if (isWfh(ctx, today)) " · WFH" else " · office day") else ""

        val todayEvents = ctx.data.calendar(dayStart, dayStart + DAY)
        app.lyfra.insights.Meetings.travel(todayEvents).filter { it.start >= dayStart }.forEach {
            parts += "✈ ${it.title} at ${LyfraTime.clock(it.start)}"
        }
        app.lyfra.insights.Meetings.clashes(todayEvents).take(2).forEach { (a, b) ->
            parts += "Clash: ${a.title?.take(30)} and ${b.title?.take(30)} overlap at ${LyfraTime.clock(maxOf(a.start, b.start))}"
        }
        val spent = ctx.data.txns(dayStart - DAY, dayStart).sumOf { when (it.direction) { "DEBIT" -> it.amountPaise; "REFUND" -> -it.amountPaise; else -> 0 } }
        if (spent > 0) parts += "Spent ${rupees(spent)} yesterday"
        return Nudge("Good morning", parts.joinToString(". ") + ".")
    }
}

/** 2. Lunch guard: back-to-back meetings over lunch and no food ordered since 11:00. */
object LunchGuard : Rule {
    override val id = "lunch_guard"
    override val name = "Lunch guard"
    override val description = "12:00–14:30 on meeting-packed days when nothing's been ordered since 11:00."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 20 * HOUR

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val m = minuteOfDay(ctx.now)
        if (m < 11 * 60 + 30 || m > 14 * 60 + 30) return null
        val dayStart = LyfraTime.dayStart(ctx.now)
        val lunchFrom = dayStart + 12 * HOUR; val lunchTo = dayStart + 14 * HOUR
        val meetings = app.lyfra.insights.Meetings.of(ctx.data.calendar(lunchFrom, lunchTo))
        // Minutes of the 12–14 window covered by meetings (merged).
        var covered = 0L; var cursor = lunchFrom
        for (e in meetings.sortedBy { it.start }) {
            val s = maxOf(e.start, cursor); val t = minOf(e.end, lunchTo)
            if (t > s) { covered += t - s; cursor = t }
        }
        if (covered < 90 * MIN) return null
        val since = dayStart + 11 * HOUR
        val ordered = ctx.data.notifications(since, ctx.now).any { it.pkg in AppGroups.FOOD_APPS && it.parsedType in setOf("OrderPlaced", "OrderUpdate", "OrderDelivered") } ||
            ctx.data.txns(since, ctx.now).any { it.category == "Food delivery" || it.category == "Dining out" }
        if (ordered) return null
        val until = meetings.maxOf { it.end }
        return Nudge("Lunch?", "Meetings till ${LyfraTime.clock(until)}. Order lunch now or block 20 min?")
    }
}

/** 3. Spend pace: a category is running well ahead of the same point last month. */
object SpendPace : Rule {
    override val id = "spend_pace"
    override val name = "Spend pace"
    override val description = "When a category's month-to-date spend passes 1.3× the same point last month."
    override val triggers = setOf(Trigger.TXN)
    override val cooldownMs = 3 * DAY
    override val defaultThreshold = 1.3
    override val thresholdLabel = "× last month"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val t = ctx.txn ?: return null
        if (t.direction != "DEBIT" || t.category in setOf("Other", "Transfers", "Cash")) return null
        val today = dateOf(ctx.now)
        val monthStart = today.withDayOfMonth(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val lastStart = today.minusMonths(1).withDayOfMonth(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        fun net(l: List<app.lyfra.core.data.entity.TxnEntity>) =
            l.filter { it.category == t.category }.sumOf { when (it.direction) { "DEBIT" -> it.amountPaise; "REFUND" -> -it.amountPaise; else -> 0 } }
        val mtd = net(ctx.data.txns(monthStart, ctx.now + 1))
        val prev = net(ctx.data.txns(lastStart, lastStart + (ctx.now - monthStart)))
        val factor = ctx.threshold ?: defaultThreshold
        // Needs a real baseline: ₹5,999 gym fees vs a ₹432 month is "14×" but means nothing.
        if (mtd < 1_000_00 || prev < 1_000_00 || mtd < prev * factor) return null
        val x = mtd.toDouble() / prev
        return Nudge("${t.category} is running high",
            "${rupees(mtd)} on ${t.category.lowercase()} so far this month, about ${"%.1f".format(x)}× the same point last month (${rupees(prev)}).",
            mapOf("category" to t.category))
    }
}

/** 4. Big transaction. */
object BigTransaction : Rule {
    override val id = "big_txn"
    override val name = "Big transaction"
    override val description = "Any purchase above the threshold."
    override val triggers = setOf(Trigger.TXN)
    override val cooldownMs = 0L
    override val defaultThreshold = 5000.0
    override val thresholdLabel = "₹"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val t = ctx.txn ?: return null
        if (t.direction != "DEBIT") return null
        if (t.amountPaise < (ctx.threshold ?: defaultThreshold) * 100) return null
        val where = t.merchantNorm?.takeIf { it != "Unknown" }?.let { " at $it" } ?: ""
        val via = when {
            t.channel == "CARD" && t.accountLast4 != null -> " on card ··${t.accountLast4}"
            t.accountLast4 != null -> " from a/c ··${t.accountLast4}"
            else -> ""
        }
        return Nudge("${rupees(t.amountPaise)} spent", "${rupees(t.amountPaise)} spent$via$where. Not you? Check with your bank.")
    }
}

/** 5. Move nudge: WFH day, barely moved in 2 hours. */
object MoveNudge : Rule {
    override val id = "move_nudge"
    override val name = "Move nudge"
    override val description = "10:00–19:00 on work-from-home days, if you've taken fewer steps than this in 2 hours."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 3 * HOUR
    override val defaultThreshold = 250.0
    override val thresholdLabel = "steps / 2h"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val h = LyfraTime.hourOfDay(ctx.now)
        if (h !in 10..18) return null
        if (!isWfh(ctx, dateOf(ctx.now))) return null
        val steps = ctx.data.stepsBetween(ctx.now - 2 * HOUR, ctx.now) ?: return null
        if (steps >= (ctx.threshold ?: defaultThreshold)) return null
        return Nudge("Quick walk?", "Only $steps steps since ${LyfraTime.clock(ctx.now - 2 * HOUR)}. A 10-minute walk?")
    }
}

/** 6. Sleep wind-down: late scrolling after a short night. Allowed in quiet hours. */
object SleepWindDown : Rule {
    override val id = "sleep_winddown"
    override val name = "Sleep wind-down"
    override val description = "22:30–00:30, on social/video apps, after a night under the threshold."
    override val triggers = setOf(Trigger.SCREEN_ON, Trigger.HOURLY)
    override val cooldownMs = 20 * HOUR
    override val quietExempt = true
    override val defaultThreshold = 6.5
    override val thresholdLabel = "hours slept"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val m = minuteOfDay(ctx.now)
        if (!(m >= 22 * 60 + 30 || m < 30)) return null
        val app = ctx.data.foregroundApp()
        val recentSocial = ctx.data.usage(ctx.now - HOUR, ctx.now + 1).filter { it.pkg in AppGroups.SOCIAL_VIDEO }.sumOf { it.fgSeconds }
        if (app !in AppGroups.SOCIAL_VIDEO && recentSocial < 10 * 60) return null
        val morning = if (m < 30) dateOf(ctx.now).minusDays(1) else dateOf(ctx.now)
        val lastNight = ctx.data.sleep(morning.toString()).filter { it.localDate == morning.toString() }.sumOf { it.durationMin }
        if (lastNight == 0 || lastNight >= (ctx.threshold ?: defaultThreshold) * 60) return null
        return Nudge("Wind down?", "You slept ${LyfraTime.hm(lastNight * 60L)} last night. Put the phone down soon?")
    }
}

/** 7. Doom-scroll check: ≥ 45 min of one social/video app in an hour during work hours. */
object DoomScroll : Rule {
    override val id = "doomscroll"
    override val name = "Doom-scroll check"
    override val description = "10:00–18:00 on workdays, when one social/video app took most of the last hour."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 3 * HOUR
    override val defaultThreshold = 45.0
    override val thresholdLabel = "minutes"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val h = LyfraTime.hourOfDay(ctx.now)
        if (h !in 11..18 || !isWorkday(dateOf(ctx.now))) return null
        val hourStart = LyfraTime.hourStart(ctx.now) - HOUR
        val top = ctx.data.usage(hourStart, hourStart + HOUR).filter { it.pkg in AppGroups.SOCIAL_VIDEO && it.pkg != "com.whatsapp" }
            .maxByOrNull { it.fgSeconds } ?: return null
        val limit = (ctx.threshold ?: defaultThreshold) * 60
        if (top.fgSeconds < limit) return null
        return Nudge("Still scrolling?", "${top.fgSeconds / 60} min on ${appName(top.pkg)} between ${LyfraTime.clock(hourStart)} and ${LyfraTime.clock(hourStart + HOUR)}.",
            mapOf("package" to top.pkg))
    }
}

/** 8. Weekly review, Sunday evening. */
object WeeklyReview : Rule {
    override val id = "weekly_review"
    override val name = "Weekly review"
    override val description = "Sunday from 19:00: sleep, steps, spend and screen time vs the week before."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 6 * DAY

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val today = dateOf(ctx.now)
        if (today.dayOfWeek != DayOfWeek.SUNDAY || LyfraTime.hourOfDay(ctx.now) !in 19..21) return null
        val thisFrom = today.minusDays(6); val lastFrom = today.minusDays(13)
        fun inThis(d: String) = d >= thisFrom.toString()
        val parts = mutableListOf<String>()

        val sleep = ctx.data.sleep(lastFrom.toString()).groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin }.toDouble() }
        val sThis = sleep.filterKeys(::inThis).values; val sLast = sleep.filterKeys { !inThis(it) }.values
        if (sThis.isNotEmpty()) parts += "sleep ${LyfraTime.hm((sThis.average() * 60).toLong())}/night" + arrow(sThis.average(), sLast.takeIf { it.isNotEmpty() }?.average())

        val daily = ctx.data.daily(lastFrom.toString())
        val stThis = daily.filter { inThis(it.localDate) }.mapNotNull { it.steps?.toDouble() }
        val stLast = daily.filter { !inThis(it.localDate) }.mapNotNull { it.steps?.toDouble() }
        if (stThis.isNotEmpty()) parts += "steps ${"%,d".format(stThis.average().roundToInt())}/day" + pctChange(stThis.average(), stLast.takeIf { it.isNotEmpty() }?.average())

        val from = thisFrom.atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val tx = ctx.data.txns(from, ctx.now + 1).filter { it.direction == "DEBIT" }
        if (tx.isNotEmpty()) {
            val top = tx.groupBy { it.category }.mapValues { (_, l) -> l.sumOf { it.amountPaise } }.maxBy { it.value }
            parts += "spent ${rupees(tx.sumOf { it.amountPaise })} (most on ${top.key.lowercase()}, ${rupees(top.value)})"
        }
        val screen = ctx.data.usage(from, ctx.now + 1).filter { it.pkg !in setOf("com.sec.android.app.launcher", "com.android.systemui") }.sumOf { it.fgSeconds }
        if (screen > 0) parts += "screen ${LyfraTime.hm(screen / 7)}/day"

        val beds = Rhythm.nights((0..6).map { today.minusDays(it.toLong()).toString() }, ctx.data.sleep(thisFrom.toString()), emptyList(), emptyList())
            .mapNotNull { it.bedtime }.map(Rhythm::eveningMinutes)
        Stats.median(beds)?.let { parts += "bedtime ~${Rhythm.formatEvening(it)}" }
        if (parts.isEmpty()) return null
        return Nudge("Your week", parts.joinToString(" · ").replaceFirstChar { it.uppercase() } + ".")
    }

    private fun arrow(now: Double, before: Double?) = when {
        before == null -> ""
        now > before * 1.03 -> " ↑"
        now < before * 0.97 -> " ↓"
        else -> ""
    }
    private fun pctChange(now: Double, before: Double?) =
        if (before == null || before == 0.0) "" else ((now - before) / before * 100).roundToInt().let { if (abs(it) < 3) "" else if (it > 0) " (↑$it%)" else " (↓${-it}%)" }
}

/** 9. Date idea, Friday evening: a restaurant you liked but haven't ordered from in a while. */
object DateIdea : Rule {
    override val id = "date_idea"
    override val name = "Date idea"
    override val description = "Friday 17:00–20:00: a restaurant from your history you haven't ordered from in 30+ days."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 6 * DAY
    override val defaultThreshold = 30.0
    override val thresholdLabel = "days since"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val today = dateOf(ctx.now)
        if (today.dayOfWeek != DayOfWeek.FRIDAY || LyfraTime.hourOfDay(ctx.now) !in 17..19) return null
        val minDays = (ctx.threshold ?: defaultThreshold).toLong()
        val pick = ctx.data.places().filter { it.type == "restaurant" && ctx.now - it.lastSeen >= minDays * DAY }
            .maxWithOrNull(compareBy({ it.visitCount }, { -it.lastSeen })) ?: return null
        val weeks = (ctx.now - pick.lastSeen) / (7 * DAY)
        val ago = if (weeks >= 2) "$weeks weeks" else "${(ctx.now - pick.lastSeen) / DAY} days"
        return Nudge("Date night?", "It's been $ago since ${pick.nameNorm}. Book for Saturday?", mapOf("place" to pick.nameNorm))
    }
}

/** 10. Bedtime drift: learned from Fitbit sleep, last phone use and night-time charging. */
object BedtimeDrift : Rule {
    override val id = "bedtime_drift"
    override val name = "Bedtime drift"
    override val description = "21:00–22:30 when your last 3 bedtimes are well past your usual (from sleep, phone use and charging)."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 4 * DAY
    override val defaultThreshold = 45.0
    override val thresholdLabel = "minutes later"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val m = minuteOfDay(ctx.now)
        if (m < 21 * 60 || m > 22 * 60 + 29) return null
        val today = dateOf(ctx.now)
        // Same 30-night baseline as the "sleep window" insight, so the two never disagree.
        val dates = (30 downTo 1).map { today.minusDays(it.toLong() - 1).toString() }
        val from = LyfraTime.dayStartOf(dates.first()) - DAY
        val nights = Rhythm.nights(dates, ctx.data.sleep(dates.first()), ctx.data.screenSessions(from, ctx.now), ctx.data.battery(from))
        val beds = nights.map { n -> n.bedtime?.let(Rhythm::eveningMinutes) }
        val recent = beds.takeLast(3).filterNotNull()
        val usual = beds.dropLast(3).filterNotNull()
        if (recent.size < 3 || usual.size < 5) return null
        val r = Stats.median(recent)!!; val u = Stats.median(usual)!!
        val limit = ctx.threshold ?: defaultThreshold
        if (r - u < limit) return null
        // Don't nag if last night was already back to normal.
        if (recent.last() - u < limit / 2) return null
        return Nudge("Bedtime drifting", "Your last 3 bedtimes were around ${Rhythm.formatEvening(r)} (usually ${Rhythm.formatEvening(u)}). Aim for lights out by ${Rhythm.formatEvening(u)} tonight?")
    }
}

/** 11. Travel day, the evening before: what's booked and which meetings it collides with. */
object TravelDay : Rule {
    override val id = "travel_day"
    override val name = "Travel day"
    override val description = "19:00–22:00 the evening before a flight or train: times, plus meetings that clash with it."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 20 * HOUR

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        if (LyfraTime.hourOfDay(ctx.now) !in 19..21) return null
        val tomorrow = LyfraTime.dayStart(ctx.now) + DAY
        val events = ctx.data.calendar(tomorrow, tomorrow + DAY)
        val trips = app.lyfra.insights.Meetings.travel(events).filter { it.start >= tomorrow }.sortedBy { it.start }
        if (trips.isEmpty()) return null
        val meetings = app.lyfra.insights.Meetings.of(events)
        val parts = trips.map { t ->
            val hit = meetings.filter { it.start < t.end && it.end > t.start }
            "${t.title} ${LyfraTime.clock(t.start)}–${LyfraTime.clock(t.end)}" +
                if (hit.isEmpty()) "" else " (clashes with ${hit.joinToString { "${it.title?.trim()?.take(25)} ${LyfraTime.clock(it.start)}" }})"
        }
        val overlappingTrips = trips.zipWithNext().any { (a, b) -> b.start < a.end }
        return Nudge("Travelling tomorrow", "✈ " + parts.joinToString("; ") +
            (if (overlappingTrips) ". Two bookings overlap: one may be outdated." else "") + " Decline or move clashing meetings tonight?")
    }
}

/** 12. Calendar clash, 1–3 h before two meetings that overlap. */
object CalendarClash : Rule {
    override val id = "calendar_clash"
    override val name = "Calendar clash"
    override val description = "A heads-up 1–3 h before two meetings (or a meeting and a trip) overlap."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 3 * HOUR

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val events = ctx.data.calendar(ctx.now, ctx.now + 3 * HOUR + 30 * MIN)
        val (a, b) = app.lyfra.insights.Meetings.clashes(events)
            .firstOrNull { (a, b) -> maxOf(a.start, b.start) - ctx.now in HOUR..3 * HOUR } ?: return null
        return Nudge("Meetings overlap",
            "${a.title?.trim()?.take(35)} (${LyfraTime.clock(a.start)}–${LyfraTime.clock(a.end)}) overlaps ${b.title?.trim()?.take(35)} (${LyfraTime.clock(b.start)}). Pick one?")
    }
}

/** 13. Charge before you leave: trip in the next 1–4 h and the battery is low and not charging. */
object ChargeBeforeLeaving : Rule {
    override val id = "charge_before_leaving"
    override val name = "Charge before you leave"
    override val description = "A flight or train in the next 1–4 h and the battery is below the threshold and unplugged."
    override val triggers = setOf(Trigger.HOURLY, Trigger.SCREEN_ON)
    override val cooldownMs = 6 * HOUR
    override val defaultThreshold = 60.0
    override val thresholdLabel = "% battery"

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val trip = app.lyfra.insights.Meetings.travel(ctx.data.calendar(ctx.now, ctx.now + 4 * HOUR))
            .firstOrNull { it.start - ctx.now in HOUR..4 * HOUR } ?: return null
        val b = ctx.data.battery(ctx.now - 2 * HOUR).maxByOrNull { it.ts } ?: return null
        if (b.plugged != "NONE" || b.level >= (ctx.threshold ?: defaultThreshold)) return null
        return Nudge("Charge before you leave", "${trip.title?.trim()} at ${LyfraTime.clock(trip.start)} and you're at ${b.level}%. Plug in now?")
    }
}

private fun appName(pkg: String) = when (pkg) {
    "com.instagram.android" -> "Instagram"
    "com.google.android.youtube" -> "YouTube"
    "com.facebook.katana" -> "Facebook"
    "com.twitter.android" -> "X"
    "com.reddit.frontpage" -> "Reddit"
    "com.linkedin.android" -> "LinkedIn"
    "com.netflix.mediaclient" -> "Netflix"
    "in.startv.hotstar" -> "Hotstar"
    "com.snapchat.android" -> "Snapchat"
    else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
}

/** 14. Monthly review on the 1st: last month vs the month before. */
object MonthlyReview : Rule {
    override val id = "monthly_review"
    override val name = "Monthly review"
    override val description = "On the 1st (09:00–12:00): last month's spending, sleep, steps, screen time and mood vs the month before."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 20 * DAY

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val today = dateOf(ctx.now)
        if (today.dayOfMonth != 1 || LyfraTime.hourOfDay(ctx.now) !in 9..11) return null
        val r = app.lyfra.insights.MonthReports.build(ctx.data, java.time.YearMonth.from(today).minusMonths(1))
        if (r.rows.size < 2) return null
        val body = r.rows.filter { it.label != "Rainy days" }.joinToString(" · ") { row ->
            "${row.label.lowercase()} ${row.now}" + (row.changePct?.takeIf { abs(it) >= 3 }?.let { if (it > 0) " (↑$it%)" else " (↓${-it}%)" } ?: "")
        }
        return Nudge("${r.title} in review", body.replaceFirstChar { it.uppercase() } + ". Open Insights for the full report.")
    }
}

/** 15. Leave for the office: around your usual departure time, still at home, on a workday. */
object CommuteLeaveNow : Rule {
    override val id = "commute_leave"
    override val name = "Time to leave"
    override val description = "On office days, near the time you usually leave home (learned from your drives), if you're still at home."
    override val triggers = setOf(Trigger.HOURLY, Trigger.SCREEN_ON)
    override val cooldownMs = 12 * 3_600_000L

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val today = dateOf(ctx.now)
        if (today.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) return null
        if (ctx.officeDays.isNotEmpty() && today.dayOfWeek.value !in ctx.officeDays) return null
        val toWork = ctx.data.commutes().filter { it.toOffice }
        if (toWork.size < 3) return null
        fun minuteOf(t: Long) = LyfraTime.hourOfDay(t) * 60 + ((t - LyfraTime.hourStart(t)) / 60_000).toInt()
        val leave = Stats.median(toWork.map { minuteOf(it.start).toDouble() })!!.roundToInt()
        val drive = Stats.median(toWork.map { it.minutes.toDouble() })!!.roundToInt()
        val nowMin = minuteOf(ctx.now)
        if (nowMin !in (leave - 15)..(leave + 5)) return null
        if (ctx.data.whereNow() != "home") return null
        val dayStart = LyfraTime.dayStart(ctx.now)
        val first = app.lyfra.insights.Meetings.of(ctx.data.calendar(ctx.now, dayStart + DAY)).firstOrNull { it.start > ctx.now }
        val meeting = first?.let {
            val by = it.start - (drive + 10) * 60_000L
            " First meeting at ${LyfraTime.clock(it.start)}" + if (by < ctx.now) ", so you're already cutting it close." else "; leave by ${LyfraTime.clock(by)}."
        } ?: ""
        return Nudge("Time to head out?", "You usually leave around %02d:%02d and the drive takes about $drive min.".format(leave / 60, leave % 60) + meeting)
    }
}

private val HIDDEN_PKGS: Set<String> get() = setOf("com.sec.android.app.launcher", "com.android.systemui", "com.samsung.android.honeyboard") + app.lyfra.core.model.OwnApp.ids

/** 16. Step goal, evening: well short of the goal you set. */
object StepGoal : Rule {
    override val id = "goal_steps"
    override val name = "Step goal"
    override val description = "20:00–21:59: if you're under 70% of your step goal."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 20 * 3_600_000L

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val goal = ctx.data.goals().firstOrNull { it.metric == "steps" } ?: return null
        if (LyfraTime.hourOfDay(ctx.now) !in 20..21) return null
        val d = LyfraTime.localDate(ctx.now)
        val steps = ctx.data.daily(d).firstOrNull { it.localDate == d }?.steps ?: return null
        if (steps >= goal.target * 0.7) return null
        val left = (goal.target - steps).roundToInt()
        return Nudge("Steps: ${"%,d".format(steps)} of ${"%,d".format(goal.target.roundToInt())}",
            "About ${"%,d".format(left)} to go, roughly ${(left / 110.0).roundToInt()} min of walking.")
    }
}

/** 17. Screen-time limit: past the daily limit you set. */
object ScreenGoal : Rule {
    override val id = "goal_screen"
    override val name = "Screen-time limit"
    override val description = "Once a day, when today's screen time passes the limit you set."
    override val triggers = setOf(Trigger.HOURLY, Trigger.SCREEN_ON)
    override val cooldownMs = 20 * 3_600_000L

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val goal = ctx.data.goals().firstOrNull { it.metric == "screen" } ?: return null
        val start = LyfraTime.dayStart(ctx.now)
        val usage = ctx.data.usage(start, ctx.now + 1).filter { it.pkg !in HIDDEN_PKGS }
        val sec = usage.sumOf { it.fgSeconds }
        if (sec < goal.target * 60) return null
        val top = usage.groupBy { it.pkg }.mapValues { (_, l) -> l.sumOf { it.fgSeconds } }.maxByOrNull { it.value }
        return Nudge("Screen time: ${LyfraTime.hm(sec)}", "Past your ${LyfraTime.hm((goal.target * 60).toLong())} limit for today" +
            (top?.let { " (most of it: ${it.key.substringAfterLast('.').replaceFirstChar { c -> c.uppercase() }} ${LyfraTime.hm(it.value)})" } ?: "") + ".")
    }
}

/** 18. Budget: a monthly budget passes 80% or 100% after a purchase. */
object SpendBudget : Rule {
    override val id = "goal_budget"
    override val name = "Budget alert"
    override val description = "After a purchase, when a monthly budget you set passes 80% or 100%."
    override val triggers = setOf(Trigger.TXN)
    override val cooldownMs = 2 * 3_600_000L

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val t = ctx.txn ?: return null
        if (t.direction != "DEBIT") return null
        val today = dateOf(ctx.now)
        val from = today.withDayOfMonth(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val month = ctx.data.txns(from, ctx.now + 1)
        fun spent(cat: String?) = month.filter { cat == null || it.category == cat }
            .sumOf { when (it.direction) { "DEBIT" -> it.amountPaise; "REFUND" -> -it.amountPaise; else -> 0L } }.coerceAtLeast(0)
        val daysLeft = today.lengthOfMonth() - today.dayOfMonth
        for (g in ctx.data.goals().filter { it.metric == "spend" && (it.category == null || it.category == t.category) }) {
            val now = spent(g.category); val before = now - t.amountPaise
            val budget = (g.target * 100).toLong()
            val crossed = listOf(100, 80).firstOrNull { p -> now * 100 >= budget * p && before * 100 < budget * p } ?: continue
            val what = g.category?.lowercase() ?: "overall"
            return Nudge(
                if (crossed == 100) "Over your $what budget" else "80% of your $what budget",
                "${rupees(now)} of ${rupees(budget)} this month, $daysLeft day${if (daysLeft == 1) "" else "s"} left.",
            )
        }
        return null
    }
}

/** 19. Renewals: a recurring payment is due in the next 3 days. */
object RenewalReminder : Rule {
    override val id = "renewals"
    override val name = "Upcoming renewals"
    override val description = "09:00–11:59: recurring payments expected in the next 3 days."
    override val triggers = setOf(Trigger.HOURLY)
    override val cooldownMs = 20 * 3_600_000L

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        if (LyfraTime.hourOfDay(ctx.now) !in 9..11) return null
        val today = dateOf(ctx.now)
        val due = ctx.data.subscriptions().filter { s ->
            val d = runCatching { LocalDate.parse(s.nextDue) }.getOrNull() ?: return@filter false
            !d.isBefore(today.plusDays(1)) && !d.isAfter(today.plusDays(3))
        }
        if (due.isEmpty()) return null
        return Nudge(if (due.size == 1) "Renewal coming up" else "${due.size} renewals coming up",
            due.joinToString("; ") { s ->
                val days = java.time.temporal.ChronoUnit.DAYS.between(today, LocalDate.parse(s.nextDue))
                "${s.merchant} ${rupees(s.amountPaise)} ${if (days == 1L) "tomorrow" else "in $days days"}"
            } + ".")
    }
}

/** 20. Low recovery, in the morning: HRV, resting HR or sleep well off your normal. */
object RecoveryLow : Rule {
    override val id = "recovery_low"
    override val name = "Low recovery"
    override val description = "06:30–10:59: when your recovery score is under 50 (HRV, resting HR, sleep vs your 30-day normal)."
    override val triggers = setOf(Trigger.HOURLY, Trigger.SCREEN_ON)
    override val cooldownMs = 20 * 3_600_000L

    override suspend fun evaluate(ctx: RuleContext): Nudge? {
        val m = LyfraTime.hourOfDay(ctx.now) * 60 + ((ctx.now - LyfraTime.hourStart(ctx.now)) / 60_000).toInt()
        if (m !in 390..659) return null
        val d = LyfraTime.localDate(ctx.now)
        val r = ctx.data.recovery(d).firstOrNull { it.localDate == d } ?: return null
        val score = r.score ?: return null
        if (score >= 50) return null
        val hrv = r.hrvMs; val hrvB = r.hrvBase; val rhr = r.restingHr; val rhrB = r.rhrBase; val slept = r.sleepMin
        val why = listOfNotNull(
            if (hrv != null && hrvB != null && hrv < hrvB * 0.9) "HRV ${hrv.roundToInt()} ms (usually ${hrvB.roundToInt()})" else null,
            if (rhr != null && rhrB != null && rhr > rhrB + 2) "resting HR ${rhr.roundToInt()} (usually ${rhrB.roundToInt()})" else null,
            if (slept != null && slept < r.needMin - 45) "slept ${LyfraTime.hm(slept * 60L)}" else null,
        )
        return Nudge("Recovery $score: take it easier today",
            (if (why.isNotEmpty()) why.joinToString(", ").replaceFirstChar { it.uppercase() } + ". " else "") +
                "A lighter workout and an earlier night" + (r.bedtimeTarget?.let { " (asleep by $it)" } ?: "") + " would help.")
    }
}

object MvpRules {
    val all: List<Rule> = listOf(
        MorningBriefing, LunchGuard, SpendPace, BigTransaction, MoveNudge,
        SleepWindDown, DoomScroll, WeeklyReview, DateIdea, BedtimeDrift,
        TravelDay, CalendarClash, ChargeBeforeLeaving, MonthlyReview, CommuteLeaveNow,
        StepGoal, ScreenGoal, SpendBudget, RenewalReminder, RecoveryLow,
    )
}
