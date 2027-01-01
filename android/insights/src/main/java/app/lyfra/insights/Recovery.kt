package app.lyfra.insights

import app.lyfra.core.data.entity.HealthDailyEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Morning recovery from real measurements only, each against YOUR baseline (median of the 30 days
 * before): overnight HRV (higher = better), resting HR (lower = better), and last night's sleep vs
 * your need. Each part maps to 0–100 (50 = your normal); the score is the mean of the parts present,
 * and needs at least two of them. No part is invented when a measurement is missing.
 */
object Recovery {
    data class Day(
        val date: String, val score: Int?, val hrv: Double?, val hrvBase: Double?, val rhr: Double?, val rhrBase: Double?,
        val sleepMin: Int?, val needMin: Int, val hrvPart: Int?, val rhrPart: Int?, val sleepPart: Int?,
    ) {
        val label: String get() = when { score == null -> "Not enough data"; score >= 75 -> "Ready"; score >= 50 -> "Moderate"; else -> "Take it easy" }
    }

    private fun clamp(x: Double) = x.coerceIn(0.0, 100.0).roundToInt()

    fun sleepByDate(sessions: List<SleepSessionEntity>) = sessions.groupBy { it.localDate }.mapValues { (_, l) -> l.sumOf { it.durationMin } }

    fun day(date: String, daily: Map<String, HealthDailyEntity>, sleep: Map<String, Int>, needMin: Int): Day {
        val d = LocalDate.parse(date)
        val prior = (1..30).map { d.minusDays(it.toLong()).toString() }
        val hrvBase = prior.mapNotNull { daily[it]?.hrvMs }.takeIf { it.size >= 10 }?.let { Stats.median(it) }
        val rhrBase = prior.mapNotNull { p -> daily[p]?.takeIf { !it.restingHrEstimated }?.restingHr }.takeIf { it.size >= 10 }?.let { Stats.median(it) }
        val hrv = daily[date]?.hrvMs
        val rhr = daily[date]?.takeIf { !it.restingHrEstimated }?.restingHr
        val slept = sleep[date]
        // ±25% HRV, ±5 bpm resting HR and 0–100% of sleep need span the 0–100 range.
        val hrvPart = if (hrv != null && hrvBase != null && hrvBase > 0) clamp(50 + 50 * (hrv / hrvBase - 1) / 0.25) else null
        val rhrPart = if (rhr != null && rhrBase != null) clamp(50 - 50 * (rhr - rhrBase) / 5) else null
        val sleepPart = slept?.let { clamp(100.0 * it / needMin) }
        val parts = listOfNotNull(hrvPart, rhrPart, sleepPart)
        return Day(date, if (parts.size >= 2) parts.average().roundToInt() else null, hrv, hrvBase, rhr, rhrBase, slept, needMin, hrvPart, rhrPart, sleepPart)
    }

    /** Minutes short of your need over the last 7 nights ending [date] (nights without data are skipped). */
    fun debt(date: String, sleep: Map<String, Int>, needMin: Int): Int =
        (0..6).mapNotNull { sleep[LocalDate.parse(date).minusDays(it.toLong()).toString()] }.sumOf { (needMin - it).coerceAtLeast(0) }

    /** Usual wake time on workdays (minute of day), from the main sleep's end over the last 14 nights. */
    fun usualWake(sessions: List<SleepSessionEntity>, date: String, zone: java.time.ZoneId): Int? {
        val from = LocalDate.parse(date).minusDays(14).toString()
        val ends = sessions.filter { it.localDate >= from && LocalDate.parse(it.localDate).dayOfWeek.value <= 5 }
            .groupBy { it.localDate }.mapNotNull { (_, l) -> l.maxByOrNull { it.end - it.start }?.end }
            .map { java.time.Instant.ofEpochMilli(it).atZone(zone).let { z -> z.hour * 60 + z.minute } }
            .filter { it in 240..720 }
        return if (ends.size >= 5) Stats.median(ends.map { it.toDouble() })!!.roundToInt() else null
    }

    /** "Be asleep by": usual wake minus your need, as HH:MM. */
    fun bedtime(wakeMin: Int, needMin: Int): String = ((wakeMin - needMin + 1440) % 1440).let { "%02d:%02d".format(java.util.Locale.ROOT, it / 60, it % 60) }
}
