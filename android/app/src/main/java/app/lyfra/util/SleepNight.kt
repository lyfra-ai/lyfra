package app.lyfra.util

import app.lyfra.core.data.entity.SleepSessionEntity

/**
 * A night can arrive as more than one session (woke up, went back to sleep; or a band that splits it). The page shows
 * the night: time asleep and stages added up, from the first bedtime to the last wake-up.
 */
object SleepNight {
    /** [date]'s sessions as one night; when that date has none, the most recent date that has. Null with no sessions. */
    fun of(sessions: List<SleepSessionEntity>, date: String): SleepSessionEntity? {
        val day = sessions.filter { it.localDate == date }.ifEmpty { sessions.lastOrNull()?.let { l -> sessions.filter { it.localDate == l.localDate } }.orEmpty() }
        val main = day.maxByOrNull { it.durationMin } ?: return null
        if (day.size == 1) return main
        return main.copy(
            start = day.minOf { it.start }, end = day.maxOf { it.end }, durationMin = day.sumOf { it.durationMin },
            deepMin = day.sumOf { it.deepMin }, lightMin = day.sumOf { it.lightMin }, remMin = day.sumOf { it.remMin }, awakeMin = day.sumOf { it.awakeMin },
        )
    }
}
