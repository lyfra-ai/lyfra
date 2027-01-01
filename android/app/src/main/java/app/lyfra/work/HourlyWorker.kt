package app.lyfra.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.lyfra.collectors.battery.BatteryReader
import app.lyfra.collectors.battery.forecast.ForecastEngine
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.SelfCostRepository
import app.lyfra.core.model.PlugType
import app.lyfra.service.CollectorService
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

const val KEY_FORCE = "force"

/**
 * The single hourly job. M1: log a forecast for accuracy tracking, roll up self-cost, prune,
 * and revive the collector service if an OEM killer stopped it. Later milestones add their
 * hourly work here instead of scheduling more wake-ups.
 */
@HiltWorker
class HourlyWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val selfCost: SelfCostTracker,
    private val engine: ForecastEngine,
    private val reader: BatteryReader,
    private val batteryRepo: BatteryRepository,
    private val selfCostRepo: SelfCostRepository,
    private val prefs: AppPrefs,
    private val collectors: CollectorRunner,
    private val rules: app.lyfra.rules.RulesEngine,
    private val patterns: app.lyfra.nudge.PatternRunner,
    private val live: app.lyfra.sync.LiveLink,
    private val db: app.lyfra.core.data.LyfraDatabase,
    private val relay: app.lyfra.sync.RelaySync,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        selfCost.trackJob("hourly") {
            if (!prefs.collectionPaused && prefs.onboardingDone) {
                val snap = reader.read()
                if (snap != null && snap.plug == PlugType.NONE && snap.level > 15) {
                    engine.logForecast(snap.level)
                } else {
                    engine.model(forceRebuild = true)
                }
                if (!CollectorService.running.value) CollectorService.start(applicationContext)
            }
            val now = System.currentTimeMillis()
            batteryRepo.pruneSamples(now - 120L * 24 * 3_600_000) // keep 120 days locally
            selfCostRepo.pruneJobRuns(now - 14L * 24 * 3_600_000)
        }
        // All pull-based collectors piggyback on this single hourly wake-up.
        collectors.runAll(force = inputData.getBoolean(KEY_FORCE, false))
        runCatching { app.lyfra.nudge.RecoveryRunner.run(db, prefs) }
        // A history re-read just finished: push it to the relay now rather than in up to 3 h.
        // Otherwise keep Claude within about an hour of the phone: change-only syncs are small.
        val sinceSync = System.currentTimeMillis() - prefs.raw.getLong("sync_last_ok", 0)
        if (prefs.raw.getBoolean(CollectorRunner.K_FULL_SYNC, false) || sinceSync >= 25 * 60_000L) {
            app.lyfra.sync.RelaySync.syncNow(applicationContext)
        }
        // Time-based nudges piggyback on this wake-up (no extra alarms).
        if (!prefs.collectionPaused) runCatching { selfCost.trackJob("rules") { rules.run(app.lyfra.rules.Trigger.HOURLY) } }
        if (!prefs.collectionPaused && patterns.due()) runCatching { selfCost.trackJob("patterns") { patterns.run() } }
        live.ensure()
        runCatching { app.lyfra.update.Updater.check(applicationContext, relay) }.onFailure { android.util.Log.w("Lyfra/Update", "check failed", it) }
        if (!prefs.collectionPaused) {
            runCatching { app.lyfra.nudge.MoodCheckIn.maybePost(applicationContext, db, prefs) }
            runCatching { app.lyfra.util.KeepInTouch.maybeNudge(applicationContext, db) }
            runCatching { app.lyfra.util.SubRenewals.maybeRemind(applicationContext, db) }
            // Weather: a few times a day is plenty.
            if (System.currentTimeMillis() - prefs.raw.getLong("weather_at", 0) > 6 * 3_600_000L) {
                runCatching { app.lyfra.util.Weather.refresh(db) }
                    .onSuccess { if (it > 0) prefs.raw.edit().putLong("weather_at", System.currentTimeMillis()).apply() }
                    .onFailure { android.util.Log.w("Lyfra/Weather", "failed", it) }
            }
            runCatching { app.lyfra.widget.TodayWidget.updateAll(applicationContext) }
            runCatching { app.lyfra.backup.Backup.maybeAuto(applicationContext, db, prefs) }
        }
        selfCost.flush()
        return Result.success()
    }
}
