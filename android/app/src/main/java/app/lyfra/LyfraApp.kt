package app.lyfra

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.lyfra.service.Notifications
import app.lyfra.work.WorkScheduler
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltAndroidApp
class LyfraApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        app.lyfra.util.CrashLog.install(this)
        app.lyfra.core.model.OwnApp.ids = setOf("app.lyfra", packageName)
        // Background jobs saved under old class names (before a package rename) can't start: re-register once.
        val wp = getSharedPreferences("lyfra_work", MODE_PRIVATE)
        if (wp.getInt("schema", 1) < 2) {
            androidx.work.WorkManager.getInstance(this).cancelAllWork()
            wp.edit().putInt("schema", 2).apply()
        }
        Notifications.createChannels(this)
        WorkScheduler.ensureScheduled(this)
        app.lyfra.nudge.PatternRunner.schedule(this)
        app.lyfra.sync.RelaySync.schedule(this)
        // Sunday 19:00: "your week is ready" (once; the user can turn it off like any reminder).
        if (!wp.getBoolean("weekly_report_reminder", false)) {
            wp.edit().putBoolean("weekly_report_reminder", true).apply()
            val db = dagger.hilt.android.EntryPointAccessors.fromApplication(this, app.lyfra.widget.WidgetEntryPoint::class.java).db()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                val r = app.lyfra.core.data.entity.ReminderEntity("weekly-report", "📊 Your week is ready", "Open Insights for this week's report card and one focus for next week.",
                    "19:00", null, null, "sun", null, null, true, "app", System.currentTimeMillis())
                db.plans().upsertReminder(r)
                runCatching { app.lyfra.reminders.Reminders.schedule(this@LyfraApp, r) }
            }
        }
    }
}
