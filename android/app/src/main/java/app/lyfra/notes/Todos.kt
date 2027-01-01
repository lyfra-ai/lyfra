package app.lyfra.notes

import android.content.Context
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.ReminderEntity
import app.lyfra.core.data.entity.TodoEntity
import app.lyfra.core.model.LyfraTime
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Notes tab: shared by the app and Claude. Each change goes to the app DB, Claude's copy and the reminder schedule. */
object Todos {
    data class Check(val text: String, val done: Boolean)

    fun checklist(t: TodoEntity): List<Check> = runCatching {
        val a = JSONArray(t.checklistJson ?: "[]"); (0 until a.length()).map { a.getJSONObject(it).let { o -> Check(o.getString("text"), o.optBoolean("done")) } }
    }.getOrDefault(emptyList())

    fun checklistJson(l: List<Check>): String? =
        if (l.isEmpty()) null else JSONArray().apply { l.forEach { put(JSONObject().put("text", it.text).put("done", it.done)) } }.toString()

    fun today(): String = LyfraTime.localDate(System.currentTimeMillis())
    fun overdue(t: TodoEntity) = t.status != "done" && t.dueDate != null && t.dueDate!! < today()
    fun dueToday(t: TodoEntity) = t.status != "done" && t.dueDate == today()

    fun fromJson(o: JSONObject): TodoEntity {
        fun s(k: String) = if (!o.has(k) || o.isNull(k)) null else o.optString(k)
        return TodoEntity(
            id = o.getString("id"), title = o.optString("title"), description = s("description"), status = s("status") ?: "todo",
            dueDate = s("due_date"), priority = if (o.isNull("priority") || !o.has("priority")) null else o.getInt("priority"), remindAt = s("remind_at"),
            tags = s("tags"), repeat = s("repeat"), checklistJson = s("checklist_json"), linkKind = s("link_kind"), linkId = s("link_id"),
            createdAt = o.optLong("created_at", System.currentTimeMillis()), completedAt = if (o.isNull("completed_at") || !o.has("completed_at")) null else o.getLong("completed_at"),
            deleted = o.optInt("deleted") == 1, updatedAt = o.getLong("updated_at"),
            nagEveryMin = if (o.isNull("nag_every_min") || !o.has("nag_every_min")) null else o.getInt("nag_every_min"),
            maxSnoozes = if (o.isNull("max_snoozes") || !o.has("max_snoozes")) null else o.getInt("max_snoozes"),
            nags = o.optInt("nags"), snoozes = o.optInt("snoozes"), dismissals = o.optInt("dismissals"),
            streak = o.optInt("streak"), bestStreak = o.optInt("best_streak"), lastDone = s("last_done"),
        )
    }

    fun toJson(t: TodoEntity): JSONObject = JSONObject().apply {
        put("id", t.id); put("title", t.title); put("description", t.description ?: JSONObject.NULL); put("status", t.status)
        put("due_date", t.dueDate ?: JSONObject.NULL); put("priority", t.priority ?: JSONObject.NULL); put("remind_at", t.remindAt ?: JSONObject.NULL)
        put("tags", t.tags ?: JSONObject.NULL); put("repeat", t.repeat ?: JSONObject.NULL); put("checklist_json", t.checklistJson ?: JSONObject.NULL)
        put("link_kind", t.linkKind ?: JSONObject.NULL); put("link_id", t.linkId ?: JSONObject.NULL); put("created_at", t.createdAt)
        put("completed_at", t.completedAt ?: JSONObject.NULL); put("deleted", if (t.deleted) 1 else 0); put("updated_at", t.updatedAt)
        put("nag_every_min", t.nagEveryMin ?: JSONObject.NULL); put("max_snoozes", t.maxSnoozes ?: JSONObject.NULL)
        put("nags", t.nags); put("snoozes", t.snoozes); put("dismissals", t.dismissals)
        put("streak", t.streak); put("best_streak", t.bestStreak); put("last_done", t.lastDone ?: JSONObject.NULL)
    }

    /** Save a change made in the app. */
    suspend fun save(ctx: Context, db: LyfraDatabase, sync: app.lyfra.sync.RelaySync, t: TodoEntity) {
        val row = t.copy(updatedAt = System.currentTimeMillis())
        db.plans().upsertTodos(listOf(row))
        sync.pushToMirror("todo", listOf(toJson(row)))
        scheduleReminder(ctx, db, row)
        app.lyfra.widget.MessageWidget.refresh(ctx)
    }

    /** Tick it off; a repeating one comes back for its next day / week and its streak moves on. */
    fun completed(t: TodoEntity, now: Long = System.currentTimeMillis()): TodoEntity {
        val r = t.repeat ?: return t.copy(status = "done", completedAt = now)
        val step = if (r == "daily") 1L else 7L
        val day = LyfraTime.localDate(now)
        var next = LocalDate.parse(t.dueDate ?: day).plusDays(step)
        while (next.toString() <= day) next = next.plusDays(step)
        val streak = streakAfter(t.lastDone, t.streak, day, r)
        return t.copy(status = "todo", dueDate = next.toString(), completedAt = now, checklistJson = checklistJson(checklist(t).map { it.copy(done = false) }),
            streak = streak, bestStreak = maxOf(t.bestStreak, streak), lastDone = day)
    }

    /** Streak after doing a repeating task on [day]: +1 if the last time was the day (or week) before, same if already done today, else starts at 1. */
    fun streakAfter(lastDone: String?, streak: Int, day: String, repeat: String): Int {
        if (lastDone == null) return 1
        val gap = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(lastDone), LocalDate.parse(day))
        return when {
            gap <= 0L -> maxOf(streak, 1)
            repeat == "daily" && gap == 1L -> streak + 1
            repeat == "weekly" && gap in 1L..13L -> streak + 1   // once a week: done again within the next week
            else -> 1
        }
    }

    /** The streak as it stands today: 0 once a day (or week) has been missed. */
    fun liveStreak(t: TodoEntity, today: String = today()): Int {
        val last = t.lastDone ?: return 0
        if (t.repeat == null) return 0
        val gap = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(last), LocalDate.parse(today))
        return if (gap <= (if (t.repeat == "daily") 1L else 13L)) t.streak else 0
    }

    /** One phone reminder per note with a reminder time, kept in step with the note. */
    suspend fun scheduleReminder(ctx: Context, db: LyfraDatabase, t: TodoEntity) {
        val id = "todo-${t.id}"
        val existing = db.plans().reminder(id)
        val wanted = !t.deleted && t.status != "done" && t.remindAt != null
        if (!wanted && existing == null) return
        val day = t.dueDate ?: today()
        val r = ReminderEntity(
            id = id, title = "📝 " + t.title.take(60), body = t.description?.take(200), time = t.remindAt ?: existing?.time ?: "09:00",
            everyMin = null, endTime = null,
            days = when (t.repeat) { "daily" -> "daily"; "weekly" -> LocalDate.parse(day).dayOfWeek.name.take(3).lowercase(); else -> null },
            date = if (t.repeat == null) day else null, skipIf = null, active = wanted, createdBy = "notes", updatedAt = System.currentTimeMillis(),
        )
        db.plans().upsertReminder(r)
        app.lyfra.reminders.Reminders.schedule(ctx, r)
    }
}
