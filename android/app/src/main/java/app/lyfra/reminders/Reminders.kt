package app.lyfra.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import app.lyfra.R
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.ReminderEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import javax.inject.Inject

/** Reminders and messages from Claude: scheduling, smart skips, and posting. */
object Reminders {
    private const val TAG = "Lyfra/Reminders"
    const val CH_REMINDERS = "reminders"
    const val CH_CLAUDE = "claude"
    const val EXTRA_ID = "reminder_id"

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Water, meals, walks and other reminders you or your AI set"
        })
        nm.createNotificationChannel(NotificationChannel(CH_CLAUDE, "From your AI", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Messages your AI sends to your phone"
        })
    }

    /** A reminder your AI set (it arrived through the relay) says so, like its messages do, so it can't pose as another app or as one of your own. */
    fun shownTitle(title: String, createdBy: String?): String = if (createdBy == "claude" && !title.startsWith(AI_MARK)) AI_MARK + title else title
    const val AI_MARK = "AI · "

    private fun icon(kind: String?) = when (kind) { "walk" -> "🚶 "; "water" -> "💧 "; "food" -> "🍽 "; "screen" -> "📵 "; "sleep" -> "🌙 "; else -> "" }

    fun post(ctx: Context, channel: String, id: Int, title: String, body: String?, kind: String? = null) {
        channels(ctx)
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        ctx.getSystemService(NotificationManager::class.java).notify(id, NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_lens)
            .setContentTitle(icon(kind) + title)
            .apply { body?.let { setContentText(it).setStyle(NotificationCompat.BigTextStyle().bigText(it)) } }
            .setContentIntent(open).setAutoCancel(true)
            .build())
    }

    /** Next time this reminder should fire after [after], or null if never again. */
    fun next(r: ReminderEntity, after: ZonedDateTime): ZonedDateTime? {
        val start = LocalTime.parse(r.time.padStart(5, '0'))
        val end = r.endTime?.let { LocalTime.parse(it.padStart(5, '0')) } ?: LocalTime.of(22, 0)
        val days = r.days; val every = r.everyMin
        fun dayOk(d: LocalDate) = when {
            r.date != null -> d.toString() == r.date
            days == null || days == "daily" -> true
            days == "weekdays" -> d.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
            days == "weekends" -> d.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
            else -> d.dayOfWeek.name.take(3).lowercase() in days.split(",")
        }
        for (i in 0..8) {
            val d = after.toLocalDate().plusDays(i.toLong())
            if (!dayOk(d)) continue
            val times = if (every != null) generateSequence(start) { it.plusMinutes(every.toLong()).takeIf { t -> t > it && t <= end } } else sequenceOf(start)
            times.map { d.atTime(it).atZone(after.zone) }.firstOrNull { it.isAfter(after) }?.let { return it }
        }
        return null
    }

    private fun pending(ctx: Context, id: String) = PendingIntent.getBroadcast(
        ctx, id.hashCode(), Intent(ctx, ReminderReceiver::class.java).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun schedule(ctx: Context, r: ReminderEntity, after: ZonedDateTime = ZonedDateTime.now(LyfraTime.ZONE)) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, r.id)
        am.cancel(pi)
        if (!r.active) return
        val at = next(r, after) ?: return
        val ms = at.toInstant().toEpochMilli()
        if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        Log.i(TAG, "${r.id} next at $at")
    }

    // One reminder with a time that can't be read must not stop the others from being set again.
    suspend fun rescheduleAll(ctx: Context, db: LyfraDatabase) = db.plans().allReminders().forEach { r -> runCatching { schedule(ctx, r) } }

    /** Smart skip: don't nag about something already done. */
    suspend fun shouldSkip(ctx: Context, db: LyfraDatabase, r: ReminderEntity, now: Long): Boolean = when (r.skipIf) {
        "water_logged" -> db.intake().fromDate(LyfraTime.localDate(now)).any { (it.waterMl ?: 0.0) > 0 && it.ts > now - 60 * 60_000L }
        "ate" -> db.intake().fromDate(LyfraTime.localDate(now)).any { it.kind == "food" && it.ts > now - 2 * 3_600_000L }
        "walked" -> (app.lyfra.util.HealthReads.steps(ctx, now - 3_600_000L, now) ?: 0L) >= 1000
        else -> false
    }
}

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var db: LyfraDatabase
    @Inject lateinit var sync: app.lyfra.sync.RelaySync

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(Reminders.EXTRA_ID) ?: return
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val r = db.plans().reminder(id) ?: return@launch
                if (!r.active) return@launch
                val now = System.currentTimeMillis()
                // A "nag until done" task: the nag notification (with Done / Snooze / Tomorrow) replaces the plain one.
                val nagTodo = if (id.startsWith("todo-")) db.plans().allTodos().firstOrNull { it.id == id.removePrefix("todo-") && it.nagEveryMin != null } else null
                if (nagTodo != null) app.lyfra.notes.Nag.begin(context, db, sync, nagTodo.id)
                else if (!Reminders.shouldSkip(context, db, r, now)) Reminders.post(context, Reminders.CH_REMINDERS, 5000 + (id.hashCode() and 0xfff), Reminders.shownTitle(r.title, r.createdBy), r.body,
                    when { id.contains("water") || r.skipIf == "water_logged" -> "water"; id.contains("walk") || r.skipIf == "walked" -> "walk"; r.skipIf == "ate" || id.contains("lunch") || id.contains("meal") -> "food"; else -> null })
                // One-offs end here; others get their next alarm.
                if (r.date != null) db.plans().upsertReminder(r.copy(active = false, updatedAt = now))
                else Reminders.schedule(context, r, ZonedDateTime.now(LyfraTime.ZONE).plusSeconds(30))
            } finally { done.finish() }
        }
    }
}
