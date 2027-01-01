package app.lyfra.nudge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.lyfra.ui.MainActivity
import app.lyfra.R
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.model.LyfraTime
import app.lyfra.core.data.entity.MoodDailyEntity
import app.lyfra.util.MoodScale
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One-tap "how was today?" at 21:00–22:59 if not answered yet. Your rating, never inferred. */
object MoodCheckIn {
    private const val CHANNEL = "checkin"
    private const val NID = 77
    const val EXTRA_MOOD = "mood"

    fun enabled(prefs: AppPrefs) = prefs.raw.getBoolean("mood_checkin", true)

    suspend fun maybePost(ctx: Context, db: LyfraDatabase, prefs: AppPrefs, now: Long = System.currentTimeMillis()) {
        if (!enabled(prefs) || LyfraTime.hourOfDay(now) !in 21..22) return
        val today = LyfraTime.localDate(now)
        if (prefs.raw.getString("mood_posted", null) == today) return
        if (db.signals().moodFrom(today).any { it.localDate == today }) return
        post(ctx)
        prefs.raw.edit().putString("mood_posted", today).apply()
    }

    fun post(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Evening check-in", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "One tap to rate your day; used to find what goes with your good days"
        })
        fun rate(v: Int) = PendingIntent.getBroadcast(
            ctx, 700 + v, Intent(ctx, MoodReceiver::class.java).putExtra(EXTRA_MOOD, v),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(ctx, 699, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NID, NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lens)
            .setContentTitle("How was today?")
            .setContentText("Tap one, or open the app for the 5-point scale.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, "${MoodScale.faces[0]} ${MoodScale.words[0]}", rate(1))
            .addAction(0, "${MoodScale.faces[2]} ${MoodScale.words[2]}", rate(3))
            .addAction(0, "${MoodScale.faces[4]} ${MoodScale.words[4]}", rate(5))
            .build())
    }

    fun cancel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(NID)
}

@AndroidEntryPoint
class MoodReceiver : BroadcastReceiver() {
    @Inject lateinit var db: LyfraDatabase

    override fun onReceive(context: Context, intent: Intent) {
        val v = intent.getIntExtra(MoodCheckIn.EXTRA_MOOD, 0).takeIf { it in 1..5 } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                app.lyfra.util.MoodLog.record(db, v, now)
                MoodCheckIn.cancel(context)
            } finally { pending.finish() }
        }
    }
}
