package app.lyfra.notes

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import app.lyfra.R
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.TodoEntity
import app.lyfra.sync.RelaySync
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/**
 * "Nag until done" tasks: after the task's reminder, it comes back every N minutes until it's done,
 * snoozed or moved. Snoozes are limited; after the last one the reminder can't be swiped away and, where
 * Android allows it, opens a full-screen card (Start / Done / Tomorrow). Every nag, snooze and dismissal
 * is counted on the task, so the coach can see what was ignored.
 */
object Nag {
    private const val TAG = "Lyfra/Nag"
    const val CH = "nag"
    const val EXTRA_ID = "todo_id"
    const val A_FIRE = "app.lyfra.nag.FIRE"; const val A_DONE = "app.lyfra.nag.DONE"; const val A_SNOOZE = "app.lyfra.nag.SNOOZE"
    const val A_TOMORROW = "app.lyfra.nag.TOMORROW"; const val A_DISMISS = "app.lyfra.nag.DISMISS"; const val A_START = "app.lyfra.nag.START"
    const val DEFAULT_MAX_SNOOZES = 2

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_nag", Context.MODE_PRIVATE)
    fun notifId(id: String) = 7000 + (id.hashCode() and 0xfff)
    fun maxSnoozes(t: TodoEntity) = t.maxSnoozes ?: DEFAULT_MAX_SNOOZES

    /** Tasks nagging right now (after their reminder, not done, not snoozed): shown on the widget. */
    suspend fun active(ctx: Context, db: LyfraDatabase, now: Long = System.currentTimeMillis()): List<TodoEntity> {
        val p = prefs(ctx)
        return db.plans().allTodos().filter { t ->
            !t.deleted && t.status != "done" && t.nagEveryMin != null && p.getBoolean("on_${t.id}", false) &&
                p.getLong("snoozed_${t.id}", 0) <= now && (t.dueDate == null || t.dueDate!! <= Todos.today())
        }
    }

    private fun intent(ctx: Context, action: String, id: String) = PendingIntent.getBroadcast(
        ctx, (action + id).hashCode(), Intent(ctx, NagReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun alarm(ctx: Context, id: String, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = intent(ctx, A_FIRE, id)
        am.cancel(pi)
        if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun stop(ctx: Context, id: String) {
        ctx.getSystemService(AlarmManager::class.java).cancel(intent(ctx, A_FIRE, id))
        ctx.getSystemService(NotificationManager::class.java).cancel(notifId(id))
        prefs(ctx).edit().remove("on_$id").remove("snoozed_$id").apply()
    }

    /** The task's reminder just went off: start nagging (the reminder itself is the first nag). */
    suspend fun begin(ctx: Context, db: LyfraDatabase, sync: RelaySync?, todoId: String) {
        val t = db.plans().allTodos().firstOrNull { it.id == todoId } ?: return
        if (t.nagEveryMin == null || t.status == "done" || t.deleted) return
        prefs(ctx).edit().putBoolean("on_${t.id}", true).remove("snoozed_${t.id}").apply()
        fire(ctx, db, sync, t.id)
    }

    suspend fun fire(ctx: Context, db: LyfraDatabase, sync: RelaySync?, id: String) {
        val t = db.plans().allTodos().firstOrNull { it.id == id }
        val now = System.currentTimeMillis()
        if (t == null || t.deleted || t.status == "done" || t.nagEveryMin == null || (t.dueDate != null && t.dueDate!! > Todos.today()) || !prefs(ctx).getBoolean("on_$id", false)) {
            stop(ctx, id); return
        }
        val snoozed = prefs(ctx).getLong("snoozed_$id", 0)
        if (snoozed > now) { alarm(ctx, id, snoozed); return }
        val row = t.copy(nags = t.nags + 1)
        if (sync != null) Todos.save(ctx, db, sync, row) else db.plans().upsertTodos(listOf(row.copy(updatedAt = now)))
        post(ctx, row)
        alarm(ctx, id, now + row.nagEveryMin!!.coerceIn(5, 240) * 60_000L)
        app.lyfra.widget.MessageWidget.refresh(ctx)
    }

    private fun post(ctx: Context, t: TodoEntity) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nag until done", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Tasks that keep reminding you until you act on them"
        })
        val out = t.snoozes >= maxSnoozes(t)
        val every = t.nagEveryMin ?: 15
        val open = PendingIntent.getActivity(ctx, notifId(t.id), Intent(ctx, NagActivity::class.java).putExtra(EXTRA_ID, t.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_lens)
            .setContentTitle("📝 " + t.title.take(60))
            .setContentText(when {
                out -> "No snoozes left. Start it, finish it, or move it to tomorrow."
                t.nags > 1 -> "Reminder ${t.nags}. Back every $every min until it's done."
                else -> "Back every $every min until it's done · ${maxSnoozes(t) - t.snoozes} snooze${if (maxSnoozes(t) - t.snoozes == 1) "" else "s"} left"
            })
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(if (out) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open).setOnlyAlertOnce(false)
            .addAction(0, "Done", intent(ctx, A_DONE, t.id))
            .apply { if (!out) addAction(0, "Snooze $every min", intent(ctx, A_SNOOZE, t.id)) else addAction(0, "Start", intent(ctx, A_START, t.id)) }
            .addAction(0, "Tomorrow", intent(ctx, A_TOMORROW, t.id))
            .setDeleteIntent(intent(ctx, A_DISMISS, t.id))
        if (out) {
            b.setOngoing(true)
            val full = Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()
            if (full) b.setFullScreenIntent(open, true)
        }
        nm.notify(notifId(t.id), b.build())
    }

    suspend fun act(ctx: Context, db: LyfraDatabase, sync: RelaySync, action: String, id: String) {
        val t = db.plans().allTodos().firstOrNull { it.id == id } ?: run { stop(ctx, id); return }
        val now = System.currentTimeMillis()
        val every = (t.nagEveryMin ?: 15).coerceIn(5, 240) * 60_000L
        when (action) {
            A_DONE -> { Todos.save(ctx, db, sync, Todos.completed(t)); stop(ctx, id) }
            A_TOMORROW -> { Todos.save(ctx, db, sync, t.copy(dueDate = LocalDate.parse(Todos.today()).plusDays(1).toString())); stop(ctx, id) }
            A_SNOOZE -> {
                if (t.snoozes >= maxSnoozes(t)) { post(ctx, t); return }
                Todos.save(ctx, db, sync, t.copy(snoozes = t.snoozes + 1))
                prefs(ctx).edit().putLong("snoozed_$id", now + every).apply()
                ctx.getSystemService(NotificationManager::class.java).cancel(notifId(id))
                alarm(ctx, id, now + every)
            }
            // Started: quiet for one interval (not counted as a snooze), then it checks again.
            A_START -> {
                Todos.save(ctx, db, sync, t.copy(status = "doing"))
                prefs(ctx).edit().putLong("snoozed_$id", now + every).apply()
                ctx.getSystemService(NotificationManager::class.java).cancel(notifId(id))
                alarm(ctx, id, now + every)
            }
            A_DISMISS -> Todos.save(ctx, db, sync, t.copy(dismissals = t.dismissals + 1)) // swiped away: it still comes back at the next nag
        }
        app.lyfra.widget.MessageWidget.refresh(ctx)
        Log.i(TAG, "$action ${t.id}")
    }
}

@AndroidEntryPoint
class NagReceiver : BroadcastReceiver() {
    @Inject lateinit var db: LyfraDatabase
    @Inject lateinit var sync: RelaySync

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(Nag.EXTRA_ID) ?: return
        val action = intent.action ?: return
        val done = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (action == Nag.A_FIRE) Nag.fire(context, db, sync, id) else Nag.act(context, db, sync, action, id)
            } catch (e: Exception) { Log.w("Lyfra/Nag", "failed", e) } finally { done.finish() }
        }
    }
}
