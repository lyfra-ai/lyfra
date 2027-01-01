package app.lyfra.util

import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.MoodDailyEntity
import app.lyfra.core.data.entity.MoodLogEntity
import app.lyfra.core.model.LyfraTime
import kotlin.math.roundToInt

/** The user can set their mood any time; every pick is kept, and the day's value is the average of its picks. */
object MoodLog {
    suspend fun record(db: LyfraDatabase, mood: Int, now: Long = System.currentTimeMillis()) {
        val day = LyfraTime.localDate(now)
        val s = db.signals()
        s.insertMoodLog(MoodLogEntity(now, day, mood))
        val all = s.moodLogOn(day).map { it.mood }
        s.upsertMood(MoodDailyEntity(day, all.average().roundToInt().coerceIn(1, 5), now))
    }
}
