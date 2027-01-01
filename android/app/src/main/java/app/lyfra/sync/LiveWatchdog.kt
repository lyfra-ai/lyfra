package app.lyfra.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Keeps Claude's live link up: every ~10 minutes (allowed even in Doze) check the connection and
 * reconnect if it dropped. Cheap: it does nothing when already connected.
 */
@AndroidEntryPoint
class LiveWatchdog : BroadcastReceiver() {
    @Inject lateinit var live: LiveLink

    override fun onReceive(context: Context, intent: Intent) {
        live.ensure()
        schedule(context)
    }

    companion object {
        private const val INTERVAL_MS = 10 * 60_000L

        fun schedule(ctx: Context) {
            val pi = PendingIntent.getBroadcast(ctx, 4242, Intent(ctx, LiveWatchdog::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ctx.getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + INTERVAL_MS, pi)
        }
    }
}
