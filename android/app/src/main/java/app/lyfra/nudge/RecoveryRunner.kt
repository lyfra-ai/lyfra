package app.lyfra.nudge

import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.RecoveryDailyEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.Recovery
import java.time.LocalDate

/** Fills recovery_daily: the last 3 days every hour, 90 days the first time. */
object RecoveryRunner {
    const val DEFAULT_NEED_MIN = 450 // 7h 30m until you set a sleep goal

    suspend fun run(db: LyfraDatabase, prefs: AppPrefs, now: Long = System.currentTimeMillis()) {
        val days = if (prefs.raw.getBoolean("recovery_backfilled", false)) 3L else 90L
        val today = LocalDate.now(LyfraTime.ZONE)
        val from = today.minusDays(days + 31).toString()
        val daily = db.health().dailyFrom(from).associateBy { it.localDate }
        val sessions = db.health().sleepFrom(from)
        val sleep = Recovery.sleepByDate(sessions)
        val need = db.plans().goal("sleep")?.takeIf { it.active }?.target?.toInt() ?: DEFAULT_NEED_MIN
        val rows = (0 until days).map { today.minusDays(it).toString() }.map { d ->
            val r = Recovery.day(d, daily, sleep, need)
            val wake = Recovery.usualWake(sessions, d, LyfraTime.ZONE)
            RecoveryDailyEntity(d, r.score, r.hrv, r.hrvBase, r.rhr, r.rhrBase, r.sleepMin, need, Recovery.debt(d, sleep, need), wake?.let { Recovery.bedtime(it, need) })
        }
        db.plans().upsertRecovery(rows)
        prefs.raw.edit().putBoolean("recovery_backfilled", true).apply()
    }
}
