package app.lyfra.nudge

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.InsightEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.LifeData
import app.lyfra.insights.PatternEngine
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Computes "what I've learned about you" and stores each finding as a pattern:* insight. */
@Singleton
class PatternRunner @Inject constructor(
    private val db: LyfraDatabase,
    private val data: LifeData,
    private val prefs: app.lyfra.core.data.AppPrefs,
) {
    var lastRun: Long
        get() = prefs.raw.getLong("patterns_last_run", 0)
        private set(v) = prefs.raw.edit().putLong("patterns_last_run", v).apply()

    /** The nightly charging run can be a day away; never leave Insights empty that long. */
    fun due(now: Long = System.currentTimeMillis()) = now - lastRun > 26 * 3_600_000L

    suspend fun run(): Int {
        val now = System.currentTimeMillis()
        val findings = PatternEngine(data).run(now)
        val dao = db.insights()
        // Replace the whole set: a finding that no longer holds (or was retired) must disappear.
        dao.deleteAllPatterns()
        for (f in findings) {
            dao.insert(
                InsightEntity(
                    ts = now, localDate = LyfraTime.localDate(now), ruleId = "pattern:${f.key}", title = f.title, body = f.body,
                    dataJson = org.json.JSONObject().apply {
                        put("group", f.group); put("n", f.n); f.r?.let { put("r", Math.round(it * 100) / 100.0) }
                        f.big?.let { put("big", it) }; f.small?.let { put("small", it) }
                    }.toString(),
                    userAction = "silent",
                ),
            )
        }
        // Recurring payments over 6 months, for Money → Subscriptions and renewal reminders.
        runCatching {
            val subs = app.lyfra.insights.Subscriptions.detect(data.txns(now - 190 * 86_400_000L, now + 1))
            db.plans().clearSubscriptions(); db.plans().upsertSubscriptions(subs)
        }.onFailure { Log.w("Lyfra/Patterns", "subscriptions failed", it) }
        Log.i("Lyfra/Patterns", "${findings.size} findings: " + findings.joinToString { it.key })
        findings.forEach { Log.d("Lyfra/Patterns", "${it.key} | ${it.body}") }
        lastRun = now
        return findings.size
    }

    companion object {
        /** Nightly while charging on Wi-Fi (spec 8: heavy work only then). */
        fun schedule(ctx: Context) {
            val c = Constraints.Builder().setRequiresCharging(true).setRequiredNetworkType(NetworkType.UNMETERED).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "patterns", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PatternWorker>(24, TimeUnit.HOURS).setConstraints(c).build(),
            )
        }

        fun runNow(ctx: Context) = WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<PatternWorker>().build())
    }
}

@HiltWorker
class PatternWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val runner: PatternRunner,
    private val selfCost: SelfCostTracker,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        selfCost.trackJob("patterns") { runner.run() }
        app.lyfra.sync.RelaySync.syncNow(applicationContext) // new insights reach Claude now
        return Result.success()
    }
}
