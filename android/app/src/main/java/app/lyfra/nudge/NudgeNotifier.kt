package app.lyfra.nudge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.lyfra.R
import app.lyfra.rules.Notifier
import app.lyfra.rules.Nudge
import app.lyfra.rules.RulesEngine
import app.lyfra.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Posts nudges with "Snooze a week" / "Never again" actions; swipe-away counts as ignored. */
class NudgeNotifier(private val ctx: Context) : Notifier {
    init {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Nudges", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Briefings, reminders and alerts from Lyfra rules"
            },
        )
    }

    override fun post(insightId: Long, ruleId: String, nudge: Nudge) {
        val nid = (insightId % Int.MAX_VALUE).toInt() + 1000
        fun action(a: String) = PendingIntent.getBroadcast(
            ctx, nid * 10 + a.hashCode() % 10,
            Intent(ctx, NudgeActionReceiver::class.java).setAction(a).putExtra(EXTRA_ID, insightId).putExtra(EXTRA_NID, nid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            ctx, nid,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_ID, insightId).putExtra(EXTRA_TOKEN, tapToken(ctx)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lens)
            .setContentTitle(nudge.title)
            .setContentText(nudge.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(nudge.body))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setDeleteIntent(action(ACTION_DISMISS))
            .addAction(0, "Snooze a week", action(ACTION_SNOOZE))
            .addAction(0, "Never again", action(ACTION_NEVER))
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(nid, n)
    }

    companion object {
        const val CHANNEL = "nudges"
        const val EXTRA_TOKEN = "tap_token"

        /** Per-install secret on our own notification taps, so another app can't fake "tapped" feedback. */
        fun tapToken(ctx: Context): String {
            val p = ctx.getSharedPreferences("lyfra_tap", Context.MODE_PRIVATE)
            return p.getString("t", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("t", it).apply() }
        }
        const val EXTRA_ID = "insight_id"
        const val EXTRA_NID = "notification_id"
        const val ACTION_DISMISS = "app.lyfra.NUDGE_DISMISS"
        const val ACTION_SNOOZE = "app.lyfra.NUDGE_SNOOZE"
        const val ACTION_NEVER = "app.lyfra.NUDGE_NEVER"
    }
}

@AndroidEntryPoint
class NudgeActionReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: RulesEngine

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(NudgeNotifier.EXTRA_ID, -1)
        if (id < 0) return
        val action = when (intent.action) {
            NudgeNotifier.ACTION_DISMISS -> "dismissed"
            NudgeNotifier.ACTION_SNOOZE -> "snoozed"
            NudgeNotifier.ACTION_NEVER -> "never"
            else -> return
        }
        if (action != "dismissed") {
            context.getSystemService(NotificationManager::class.java).cancel(intent.getIntExtra(NudgeNotifier.EXTRA_NID, 0))
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { engine.feedback(id, action) } finally { pending.finish() }
        }
    }
}
