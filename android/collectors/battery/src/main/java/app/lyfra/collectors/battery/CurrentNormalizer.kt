package app.lyfra.collectors.battery

import kotlin.math.abs

/**
 * BATTERY_PROPERTY_CURRENT_NOW should be µA with negative = discharging, but OEMs differ:
 * some report mA, some flip the sign. We detect both from the phone's own discharge samples.
 */
object CurrentNormalizer {
    data class Calibration(
        /** 1 if the phone reports µA, 1000 if it reports mA. */
        val unitMultiplier: Int,
        val signFlipped: Boolean,
        val samples: Int,
        val note: String,
    )

    val DEFAULT = Calibration(1, false, 0, "Not enough data yet; assuming Android standard (µA, negative = discharging)")

    /**
     * @param dischargeRaws raw readings taken while unplugged (zeros excluded).
     * A phone draws ≥ 2 mA whenever it is awake enough to sample, so a median below
     * 2,000 can only be milliamps; µA readings are always far above that.
     */
    fun detect(dischargeRaws: List<Long>): Calibration {
        val raws = dischargeRaws.filter { it != 0L }
        if (raws.size < 10) return DEFAULT.copy(samples = raws.size)
        val sorted = raws.map { abs(it) }.sorted()
        val median = sorted[sorted.size / 2]
        val unit = if (median < 2_000) 1000 else 1
        val positives = raws.count { it > 0 }
        val flipped = positives > raws.size * 0.7
        val note = buildString {
            append(if (unit == 1000) "Reports mA (converted to µA)" else "Reports µA")
            append(if (flipped) ", sign flipped (positive while discharging)" else ", standard sign")
            append(" — from ${raws.size} samples")
        }
        return Calibration(unit, flipped, raws.size, note)
    }

    /** µA, negative = discharging; null if the raw reading is missing. */
    fun normalize(raw: Long?, cal: Calibration): Long? {
        if (raw == null || raw == 0L) return null
        val scaled = raw * cal.unitMultiplier
        return if (cal.signFlipped) -scaled else scaled
    }
}
