package app.lyfra.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.lyfra.core.data.AppPrefs
import app.lyfra.work.WorkScheduler
import kotlinx.coroutines.launch

/** Restarts collection after reboot or an app update (sideload reinstall). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = AppPrefs(context)
        WorkScheduler.ensureScheduled(context)
        // Alarms don't survive a reboot or update: set the reminders again.
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val db = dagger.hilt.android.EntryPointAccessors.fromApplication(context, app.lyfra.widget.WidgetEntryPoint::class.java).db()
                app.lyfra.reminders.Reminders.rescheduleAll(context, db)
                runCatching { app.lyfra.automation.Automations.changed(context) }
            } catch (_: Exception) { } finally { pending.finish() }
        }
        if (prefs.onboardingDone && !prefs.collectionPaused) {
            CollectorService.start(context)
            // After an update, refresh data and insights right away instead of waiting for the hour.
            if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                runCatching {
                    val v = context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    app.lyfra.update.Updater.notify(context, "Lyfra updated", "Now on $v.", null)
                }
                WorkScheduler.syncNow(context)
                app.lyfra.nudge.PatternRunner.runNow(context) // rules may have changed; it syncs the relay after
            }
        }
    }
}
