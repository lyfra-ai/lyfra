package app.lyfra.collectors.battery.forecast

import app.lyfra.core.model.BatteryForecast
import app.lyfra.core.model.BatteryPoint
import app.lyfra.core.model.LyfraTime
import java.time.Instant
import java.time.ZoneId
import kotlin.math.pow

/**
 * What we've learned about how this phone drains. Rates are %/hour, indexed by local hour-of-day.
 */
class DrainModel(
    val onRate: DoubleArray,
    val offRate: DoubleArray,
    /** Typical share of each hour spent with the screen on (0..1). */
    val onFraction: DoubleArray,
    val globalOnRate: Double,
    val globalOffRate: Double,
    /** Learned %/hour while charging below 100%, or null. */
    val chargeRatePerHour: Double?,
    /** Percentiles of per-session average discharge rates, for the confidence band. */
    val sessionRateP25: Double?,
    val sessionRateMedian: Double?,
    val sessionRateP75: Double?,
    val sessionCount: Int,
    val hoursOfHistory: Double,
    val builtAt: Long,
)

/**
 * Pure forecasting logic (spec 5.2). No Android dependencies so it is unit-tested on the JVM.
 *
 * Model: for each interval between samples we know screen state and plug state. A 1% level
 * step is spread over the intervals since the previous step, weighted by how fast each screen
 * state usually drains. Drops are aggregated per hour-of-day and screen state with exponential
 * time decay (half-life 2 days, 7-day window), then shrunk toward the global rate when an hour
 * bucket has little data.
 */
object BatteryForecaster {
    const val WINDOW_MS = 7L * 24 * 3_600_000
    const val MAX_GAP_MS = 3L * 3_600_000
    private const val HOUR_MS = 3_600_000L
    private const val HALF_LIFE_H = 48.0
    /** Pseudo-hours of global rate mixed into each hour bucket. */
    private const val SHRINK_K_H = 1.0
    const val DEFAULT_ON_RATE = 12.0
    const val DEFAULT_OFF_RATE = 1.0
    private const val MAX_HORIZON_MS = 14L * 24 * HOUR_MS

    private data class Iv(val start: Long, val end: Long, val screenOn: Boolean) {
        val hours get() = (end - start) / HOUR_MS.toDouble()
    }

    fun buildModel(points: List<BatteryPoint>, now: Long, zone: ZoneId = LyfraTime.ZONE): DrainModel {
        val pts = points.filter { it.ts in (now - WINDOW_MS)..now }.sortedBy { it.ts }
        fun ageWeight(ts: Long): Double = 0.5.pow(((now - ts) / HOUR_MS.toDouble()).coerceAtLeast(0.0) / HALF_LIFE_H)

        // ---- 1. Collect discharge runs (intervals between 1% level steps) ----
        val runs = mutableListOf<Pair<List<Iv>, Int>>()
        val allIvs = mutableListOf<Iv>() // every valid interval, plugged or not (for screen-on habit)
        var anchorLevel: Int? = null
        var partial = true
        val pending = mutableListOf<Iv>()
        var chargeRise = 0.0
        var chargeHours = 0.0
        val sessionRates = mutableListOf<Double>()
        var sessStartTs = -1L
        var sessStartLevel = -1
        var sessLastTs = -1L
        var sessLastLevel = -1
        var unpluggedHours = 0.0

        fun closeSession() {
            if (sessStartTs >= 0) {
                val h = (sessLastTs - sessStartTs) / HOUR_MS.toDouble()
                val drop = sessStartLevel - sessLastLevel
                if (h >= 1.0 && drop >= 3) sessionRates += drop / h
            }
            sessStartTs = -1
        }

        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val gap = b.ts - a.ts
            val valid = gap in 1..MAX_GAP_MS
            if (valid) allIvs += Iv(a.ts, b.ts, a.screenOn)

            if (!valid || a.plugged) {
                pending.clear(); anchorLevel = null; partial = true
                closeSession()
                if (valid && a.plugged && b.level > a.level && a.level < 100) {
                    chargeRise += (b.level - a.level); chargeHours += gap / HOUR_MS.toDouble()
                } else if (valid && a.plugged && a.level < 100 && b.level == a.level) {
                    chargeHours += gap / HOUR_MS.toDouble()
                }
                continue
            }
            // Unplugged, contiguous interval.
            unpluggedHours += gap / HOUR_MS.toDouble()
            if (sessStartTs < 0) { sessStartTs = a.ts; sessStartLevel = a.level }
            sessLastTs = b.ts; sessLastLevel = b.level
            if (b.plugged) closeSession()

            if (anchorLevel == null) anchorLevel = a.level
            pending += Iv(a.ts, b.ts, a.screenOn)
            if (b.level != anchorLevel) {
                val drop = anchorLevel - b.level
                // The first run after a reset starts mid-percent, so its duration is unknown: skip it.
                if (drop > 0 && !partial) runs += pending.toList() to drop
                pending.clear(); anchorLevel = b.level; partial = false
            }
        }
        closeSession()

        // ---- 2. Allocate each run's drop between screen states (two passes) ----
        fun allocate(wOn: Double, wOff: Double): List<Pair<Iv, Double>> = runs.flatMap { (ivs, drop) ->
            val denom = ivs.sumOf { it.hours * (if (it.screenOn) wOn else wOff) }
            if (denom <= 0) emptyList()
            else ivs.map { it to drop * it.hours * (if (it.screenOn) wOn else wOff) / denom }
        }
        fun globalRates(alloc: List<Pair<Iv, Double>>): Pair<Double?, Double?> {
            var onD = 0.0; var onT = 0.0; var offD = 0.0; var offT = 0.0
            for ((iv, d) in alloc) {
                val w = ageWeight(iv.end)
                if (iv.screenOn) { onD += d * w; onT += iv.hours * w } else { offD += d * w; offT += iv.hours * w }
            }
            return (if (onT > 0.25) onD / onT else null) to (if (offT > 0.25) offD / offT else null)
        }
        var alloc = allocate(DEFAULT_ON_RATE, DEFAULT_OFF_RATE)
        var (gOn, gOff) = globalRates(alloc)
        if (gOn != null && gOff != null && gOn > 0 && gOff > 0) {
            alloc = allocate(gOn, gOff)
            val refined = globalRates(alloc)
            gOn = refined.first; gOff = refined.second
        }
        val globalOn = gOn?.takeIf { it > 0 } ?: DEFAULT_ON_RATE
        val globalOff = gOff?.takeIf { it > 0 } ?: DEFAULT_OFF_RATE

        // ---- 3. Hour-of-day buckets ----
        val onDrop = DoubleArray(24); val onTime = DoubleArray(24)
        val offDrop = DoubleArray(24); val offTime = DoubleArray(24)
        for ((iv, drop) in alloc) {
            val total = (iv.end - iv.start).toDouble()
            splitByHour(iv.start, iv.end, zone) { h, s, e ->
                val frac = (e - s) / total
                val w = ageWeight(e)
                val hrs = (e - s) / HOUR_MS.toDouble()
                if (iv.screenOn) { onDrop[h] += drop * frac * w; onTime[h] += hrs * w }
                else { offDrop[h] += drop * frac * w; offTime[h] += hrs * w }
            }
        }
        val scrOn = DoubleArray(24); val scrAll = DoubleArray(24)
        for (iv in allIvs) splitByHour(iv.start, iv.end, zone) { h, s, e ->
            val w = ageWeight(e)
            val hrs = (e - s) / HOUR_MS.toDouble()
            scrAll[h] += hrs * w
            if (iv.screenOn) scrOn[h] += hrs * w
        }
        val onRate = DoubleArray(24) { (onDrop[it] + SHRINK_K_H * globalOn) / (onTime[it] + SHRINK_K_H) }
        val offRate = DoubleArray(24) { (offDrop[it] + SHRINK_K_H * globalOff) / (offTime[it] + SHRINK_K_H) }
        val onFraction = DoubleArray(24) {
            (scrOn[it] + SHRINK_K_H * defaultOnFraction(it)) / (scrAll[it] + SHRINK_K_H)
        }

        val sorted = sessionRates.sorted()
        fun pct(p: Double): Double? = if (sorted.size < 3) null else {
            val idx = p * (sorted.size - 1)
            val lo = sorted[idx.toInt()]; val hi = sorted[minOf(idx.toInt() + 1, sorted.size - 1)]
            lo + (hi - lo) * (idx - idx.toInt())
        }

        return DrainModel(
            onRate = onRate,
            offRate = offRate,
            onFraction = onFraction,
            globalOnRate = globalOn,
            globalOffRate = globalOff,
            chargeRatePerHour = if (chargeHours >= 0.5 && chargeRise > 0) chargeRise / chargeHours else null,
            sessionRateP25 = pct(0.25),
            sessionRateMedian = pct(0.5),
            sessionRateP75 = pct(0.75),
            sessionCount = sorted.size,
            hoursOfHistory = unpluggedHours,
            builtAt = now,
        )
    }

    /** Before we know the user: some screen use 07:00–23:00, almost none overnight. */
    fun defaultOnFraction(hour: Int): Double = if (hour in 7..22) 0.3 else 0.03

    fun forecast(model: DrainModel, now: Long, level: Int, zone: ZoneId = LyfraTime.ZONE): BatteryForecast {
        val p25 = model.sessionRateP25; val med = model.sessionRateMedian; val p75 = model.sessionRateP75
        val hasBand = p25 != null && med != null && p75 != null && med > 0
        return BatteryForecast(
            computedAt = now,
            level = level,
            emptyAt = walk(model, now, level, 0, null, 1.0, zone),
            at15 = if (level > 15) walk(model, now, level, 15, null, 1.0, zone) else null,
            idleEmptyAt = walk(model, now, level, 0, 0.0, 1.0, zone),
            rangeSoonestEmptyAt = if (hasBand) walk(model, now, level, 0, null, p75!! / med!!, zone) else null,
            rangeLatestEmptyAt = if (hasBand) walk(model, now, level, 0, null, p25!! / med!!, zone) else null,
            hoursOfHistory = model.hoursOfHistory,
        )
    }

    /**
     * Walks forward hour by hour, draining at
     * (screen-on fraction × on-rate + (1 − fraction) × off-rate) × scale, until [target] %.
     */
    fun walk(
        model: DrainModel, now: Long, level: Int, target: Int,
        onFractionOverride: Double?, scale: Double, zone: ZoneId = LyfraTime.ZONE,
    ): Long? {
        if (level <= target) return null
        var t = now
        var l = level.toDouble()
        val limit = now + MAX_HORIZON_MS
        while (t < limit) {
            val h = hourOfDay(t, zone)
            val next = nextHourBoundary(t, zone)
            val f = onFractionOverride ?: model.onFraction[h]
            val r = (f * model.onRate[h] + (1 - f) * model.offRate[h]) * scale
            if (r > 1e-6) {
                val dl = r * (next - t) / HOUR_MS.toDouble()
                if (l - dl <= target) return t + ((l - target) / r * HOUR_MS).toLong()
                l -= dl
            }
            t = next
        }
        return null
    }

    /** Learned fallback when the system has no charge-time estimate. */
    fun learnedFullAt(model: DrainModel, now: Long, level: Int): Long? {
        val r = model.chargeRatePerHour ?: return null
        if (level >= 100 || r <= 0) return null
        return now + ((100 - level) / r * HOUR_MS).toLong()
    }

    private fun offsetMs(ts: Long, zone: ZoneId): Long =
        zone.rules.getOffset(Instant.ofEpochMilli(ts)).totalSeconds * 1000L

    fun hourOfDay(ts: Long, zone: ZoneId): Int =
        (Math.floorMod(ts + offsetMs(ts, zone), 24 * HOUR_MS) / HOUR_MS).toInt()

    private fun nextHourBoundary(ts: Long, zone: ZoneId): Long {
        val off = offsetMs(ts, zone)
        val local = ts + off
        return Math.floorDiv(local, HOUR_MS) * HOUR_MS + HOUR_MS - off
    }

    private inline fun splitByHour(start: Long, end: Long, zone: ZoneId, f: (Int, Long, Long) -> Unit) {
        var s = start
        while (s < end) {
            val e = minOf(end, nextHourBoundary(s, zone))
            f(hourOfDay(s, zone), s, e)
            s = e
        }
    }
}
