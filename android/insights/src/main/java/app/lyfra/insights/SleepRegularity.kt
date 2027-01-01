package app.lyfra.insights

import app.lyfra.core.model.LyfraTime
import app.lyfra.core.data.entity.SleepSessionEntity
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Sleep Regularity Index (Phillips et al. 2017): the chance of being in the same state (asleep or
 * awake) at any two times 24 h apart, scaled to 0–100 (100 = identical days). Computed from the
 * Fitbit sleep sessions in 5-minute bins over noon-to-noon days. Also the weekend shift of mid-sleep.
 */
object SleepRegularity {
    data class Result(val index: Int, val pairs: Int, val weekendShiftMin: Int?)

    private const val BIN = 5 * 60_000L
    private const val BINS = 288

    fun of(sessions: List<SleepSessionEntity>, dates: List<String>): Result? {
        // Day d covers noon of d-1 to noon of d, so a night belongs to the morning it ends on.
        val days = dates.associateWith { d ->
            val from = LyfraTime.dayStartOf(d) - 12 * 3_600_000L
            val bins = BooleanArray(BINS)
            var any = false
            sessions.filter { it.end > from && it.start < from + BINS * BIN }.forEach { s ->
                any = true
                val a = ((s.start - from) / BIN).toInt().coerceIn(0, BINS); val b = ((s.end - from) / BIN).toInt().coerceIn(0, BINS)
                for (i in a until b) bins[i] = true
            }
            if (any) bins else null
        }
        var same = 0L; var total = 0L; var pairs = 0
        for (i in 0 until dates.size - 1) {
            val a = days[dates[i]] ?: continue; val b = days[dates[i + 1]] ?: continue
            pairs++
            for (k in 0 until BINS) { total++; if (a[k] == b[k]) same++ }
        }
        if (pairs < 7) return null
        val sri = (200.0 * same / total - 100).roundToInt().coerceIn(0, 100)

        // Mid-sleep of the main sleep each night, minutes after the previous noon.
        fun mid(d: String): Double? {
            val from = LyfraTime.dayStartOf(d) - 12 * 3_600_000L
            val main = sessions.filter { it.end > from && it.start < from + BINS * BIN }.maxByOrNull { it.end - it.start } ?: return null
            return ((main.start + main.end) / 2 - from) / 60_000.0
        }
        val free = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val weekend = dates.filter { LocalDate.parse(it).dayOfWeek in free }.mapNotNull(::mid)
        val work = dates.filter { LocalDate.parse(it).dayOfWeek !in free }.mapNotNull(::mid)
        val shift = if (weekend.size >= 3 && work.size >= 5) (Stats.median(weekend)!! - Stats.median(work)!!).roundToInt() else null
        return Result(sri, pairs, shift)
    }
}
