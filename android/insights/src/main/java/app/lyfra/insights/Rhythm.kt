package app.lyfra.insights

import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.data.entity.ScreenSessionEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import app.lyfra.core.model.LyfraTime

/**
 * One night of the user's rhythm, learned from Fitbit sleep, phone screen sessions and
 * battery charging (spec: "use battery to learn about me"). Times are epoch ms; [date] is the
 * IST date of the morning after.
 */
data class Night(
    val date: String,
    val sleepStart: Long?,
    val sleepEnd: Long?,
    /** Last time the screen turned off before the longest overnight gap. */
    val lastUse: Long?,
    /** First screen on after that gap. */
    val firstPickup: Long?,
    /** When the phone went on charge for the night (20:00–04:00). */
    val plugIn: Long?,
) {
    /** Best bedtime estimate: Fitbit sleep start, else last phone use. */
    val bedtime: Long? get() = sleepStart ?: lastUse
    val wake: Long? get() = sleepEnd ?: firstPickup
}

object Rhythm {
    private const val H = 3_600_000L

    fun nights(
        dates: List<String>,
        sleeps: List<SleepSessionEntity>,
        sessions: List<ScreenSessionEntity>,
        battery: List<BatterySampleEntity>,
    ): List<Night> = dates.map { date ->
        val morning = LyfraTime.dayStartOf(date)
        val winFrom = morning - 6 * H // 18:00 the evening before
        val winTo = morning + 12 * H  // noon
        val sleep = sleeps.filter { it.localDate == date }.maxByOrNull { it.durationMin }

        // Longest gap between screen sessions inside the window ≈ the night.
        val ss = sessions.filter { it.end > winFrom && it.start < winTo }.sortedBy { it.start }
        var bestGap = 0L; var lastUse: Long? = null; var firstPickup: Long? = null
        for (i in 0 until ss.size - 1) {
            val gapStart = ss[i].end; val gapEnd = ss[i + 1].start
            val gap = gapEnd - gapStart
            val startsAtNight = LyfraTime.hourOfDay(gapStart).let { it >= 20 || it < 5 }
            if (gap > bestGap && gap >= 3 * H && startsAtNight) { bestGap = gap; lastUse = gapStart; firstPickup = gapEnd }
        }

        // First plug-in between 20:00 and 04:00.
        var plugIn: Long? = null
        val bs = battery.filter { it.ts in (morning - 4 * H)..(morning + 4 * H) }.sortedBy { it.ts }
        for (i in 1 until bs.size) {
            if (bs[i].plugged != "NONE" && bs[i - 1].plugged == "NONE") { plugIn = bs[i].ts; break }
        }
        Night(date, sleep?.start, sleep?.end, lastUse, firstPickup, plugIn)
    }

    /** Minutes after 18:00, so 23:30 → 330 and 01:00 → 420; lets bedtimes be averaged across midnight. */
    fun eveningMinutes(ts: Long): Double {
        val h = LyfraTime.hourOfDay(ts)
        val m = ((ts - LyfraTime.hourStart(ts)) / 60_000).toInt()
        return (((h - 18 + 24) % 24) * 60 + m).toDouble()
    }

    /** Minutes after midnight for a morning time. */
    fun morningMinutes(ts: Long): Double = (LyfraTime.hourOfDay(ts) * 60 + (ts - LyfraTime.hourStart(ts)) / 60_000).toDouble()

    fun formatEvening(min: Double): String {
        val total = (min.toInt() + 18 * 60) % (24 * 60)
        return "%02d:%02d".format(java.util.Locale.ROOT, total / 60, total % 60)
    }

    fun formatMorning(min: Double): String = "%02d:%02d".format(java.util.Locale.ROOT, min.toInt() / 60, min.toInt() % 60)
}
