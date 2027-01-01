package app.lyfra.automation

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.AutomationEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.util.HealthReads
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.Instant
import java.time.ZonedDateTime
import javax.inject.Inject

/**
 * Runs the automations Claude (or the user) set, on the phone and instantly: no waiting for the next hourly check.
 * Events come from the collector service (screen on, battery), the location receiver, the foreground-app watcher and
 * one exact alarm for the next timed trigger. Nothing here leaves the phone.
 */
object Automations {
    private const val TAG = "Lyfra/Auto"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    sealed class Event {
        data object ScreenOn : Event()
        data class AppOpen(val pkg: String) : Event()
        /**
         * A notification from another app (text only checked in memory, never stored by this). [textAllowed]: the app
         * is set to "Title + text" and the AI may see notification text; without it title and text are not passed in.
         */
        data class Notif(val pkg: String, val label: String?, val title: String?, val text: String?, val textAllowed: Boolean) : Event()
        data class Place(val label: String) : Event()
        data class Battery(val level: Int, val plugged: Boolean) : Event()
        data object Alarm : Event()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_automation", Context.MODE_PRIVATE)
    private fun db(ctx: Context) = dagger.hilt.android.EntryPointAccessors.fromApplication(ctx.applicationContext, app.lyfra.widget.WidgetEntryPoint::class.java).db()

    /** Whether any active rule needs the foreground-app watcher (kept in prefs so the watcher can check cheaply). */
    fun wantsAppWatch(ctx: Context) = prefs(ctx).getBoolean("app_watch", false)

    fun post(ctx: Context, e: Event) { scope.launch { runCatching { handle(ctx.applicationContext, e) }.onFailure { Log.w(TAG, "event ${e.javaClass.simpleName} failed", it) } } } // the event itself can hold notification text: never log it

    /** After rules change: refresh flags, the alarm, and the app watcher. */
    suspend fun changed(ctx: Context) {
        val rules = db(ctx).plans().activeAutomations()
        prefs(ctx).edit().putBoolean("app_watch", rules.any { type(it) == "app_open" }).apply()
        scheduleNext(ctx, rules)
        if (ctx.getSystemService(android.os.PowerManager::class.java).isInteractive)
            app.lyfra.winddown.WindDown.startWatching(ctx, scope)
    }

    private fun type(a: AutomationEntity) = runCatching { JSONObject(a.triggerJson).optString("type") }.getOrDefault("")

    // ---------- state the conditions look at ----------

    private var placesCache: Pair<Long, app.lyfra.collectors.location.PlaceLearner.Places>? = null
    private suspend fun places(ctx: Context, now: Long): app.lyfra.collectors.location.PlaceLearner.Places? {
        placesCache?.takeIf { now - it.first < 6 * 3_600_000L }?.let { return it.second }
        val p = runCatching { app.lyfra.collectors.location.LocationCollector(ctx, db(ctx)).places(now) }.getOrNull() ?: return null
        placesCache = now to p
        return p
    }

    /** Label of the latest good fix within 45 min (home / office / gym / a named place / elsewhere), or null. */
    suspend fun placeNow(ctx: Context, now: Long = System.currentTimeMillis()): String? {
        val last = db(ctx).location().samples(now - 45 * 60_000L, now + 1).lastOrNull { it.accuracyM <= 300 } ?: return null
        val p = places(ctx, now) ?: return null
        return app.lyfra.collectors.location.PlaceLearner.labelOf(p, last.lat, last.lon)
    }

    private suspend fun state(ctx: Context, now: Long, app: String? = null, event: String? = null): AutoModel.State {
        val zdt = Instant.ofEpochMilli(now).atZone(LyfraTime.ZONE)
        val steps = runCatching { HealthReads.steps(ctx, LyfraTime.dayStart(now), now) }.getOrNull()
        val cal = runCatching { db(ctx).calendar().between(now - 12 * 3_600_000L, now + 1) }.getOrDefault(emptyList())
        val meeting = cal.any { !it.allDay && it.busy && it.start <= now && it.end > now }
        val batt = db(ctx).batterySamples().latest()
        return AutoModel.State(zdt, steps, placeNow(ctx, now), meeting, batt?.let { it.plugged != "NONE" }, batt?.level, app, event)
    }

    // ---------- events ----------

    suspend fun handle(ctx: Context, e: Event) = lock.withLock {
        val now = System.currentTimeMillis()
        val rules = db(ctx).plans().activeAutomations()
        if (rules.isEmpty() && e !is Event.Alarm) return@withLock
        when (e) {
            Event.ScreenOn -> rules.filter { type(it) == "screen_on" }.forEach { fire(ctx, it, now) }
            is Event.AppOpen -> {
                val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(e.pkg, 0)).toString() }.getOrNull()
                rules.filter { type(it) == "app_open" && AutoModel.appMatches(JSONObject(it.triggerJson), e.pkg, label) }
                    .forEach { fire(ctx, it, now, app = label ?: e.pkg, pkg = e.pkg) }
            }
            is Event.Notif -> rules.filter { type(it) == "notification" && AutoModel.notifMatches(JSONObject(it.triggerJson), e.pkg, e.label, e.title, e.text, e.textAllowed) }
                .forEach { fire(ctx, it, now, app = e.label ?: e.pkg, pkg = e.pkg) }
            is Event.Place -> {
                val p = prefs(ctx); val prev = p.getString("place", null)
                if (prev == e.label) return@withLock
                p.edit().putString("place", e.label).apply()
                if (prev != null) rules.filter { type(it) == "leave" && JSONObject(it.triggerJson).optString("place").equals(prev, true) }.forEach { fire(ctx, it, now) }
                rules.filter { type(it) == "arrive" && JSONObject(it.triggerJson).optString("place").equals(e.label, true) }.forEach { fire(ctx, it, now) }
            }
            is Event.Battery -> {
                val p = prefs(ctx); val prevLevel = p.getInt("batt_level", -1); val prevPlug = if (p.contains("batt_plug")) p.getBoolean("batt_plug", false) else null
                p.edit().putInt("batt_level", e.level).putBoolean("batt_plug", e.plugged).apply()
                rules.filter { type(it) == "battery_below" }.forEach { r ->
                    val pct = JSONObject(r.triggerJson).getInt("pct")
                    if (e.level < pct && (prevLevel < 0 || prevLevel >= pct) && !e.plugged) fire(ctx, r, now)
                }
                if (prevPlug != null && prevPlug != e.plugged) rules.filter { type(it) == if (e.plugged) "plugged" else "unplugged" }.forEach { fire(ctx, it, now) }
            }
            Event.Alarm -> {
                val last = prefs(ctx).getLong("alarm_checked", now - 2 * 60_000L).coerceAtLeast(now - 15 * 60_000L)
                prefs(ctx).edit().putLong("alarm_checked", now).apply()
                // Do-not-disturb that was turned on for a while ends now.
                prefs(ctx).getLong("dnd_until", 0L).takeIf { it in 1..(now + 30_000) }?.let { dnd(ctx, false); prefs(ctx).edit().remove("dnd_until").apply() }
                for (r in rules.filter { type(it) in AutoModel.TIMED }) {
                    val t = JSONObject(r.triggerJson)
                    when (t.optString("type")) {
                        "time", "steps_below" -> {
                            val due = AutoModel.nextFixed(t, Instant.ofEpochMilli(last).atZone(LyfraTime.ZONE))?.toInstant()?.toEpochMilli() ?: continue
                            if (due > now + 30_000) continue
                            if (t.optString("type") == "steps_below") {
                                val steps = runCatching { HealthReads.steps(ctx, LyfraTime.dayStart(now), now) }.getOrNull()
                                if (steps == null) { db(ctx).plans().automationNote(r.id, "Couldn't read steps at ${LyfraTime.clock(now)}"); continue }
                                if (steps >= t.getLong("steps")) { db(ctx).plans().automationNote(r.id, "Skipped ${LyfraTime.clock(now)}: ${"%,d".format(steps)} steps, target met"); continue }
                            }
                            fire(ctx, r, now)
                        }
                        "event_start", "event_end" -> for (ev in eventsDue(ctx, t, last, now)) fire(ctx, r, now, event = ev)
                    }
                }
            }
        }
        scheduleNext(ctx, db(ctx).plans().activeAutomations())
    }

    /** Titles of calendar events whose start (minus minutes_before) or end fell in (from, to]. */
    private suspend fun eventsDue(ctx: Context, t: JSONObject, from: Long, to: Long): List<String> {
        val before = t.optInt("minutes_before", 0) * 60_000L
        val start = t.optString("type") == "event_start"
        return db(ctx).calendar().between(from - 12 * 3_600_000L, to + before + 1)
            .filter { !it.allDay && it.busy && AutoModel.eventMatches(t, it.title) }
            .filter { val at = if (start) it.start - before else it.end; at in (from + 1)..(to + 30_000) }
            .map { it.title ?: "event" }.distinct()
    }

    private suspend fun fire(ctx: Context, r: AutomationEntity, now: Long, app: String? = null, pkg: String? = null, event: String? = null) {
        r.lastFired?.let { if (now - it < r.cooldownMin * 60_000L) return }
        val s = state(ctx, now, app, event)
        val cond = r.conditionsJson?.let { JSONObject(it) }
        if (!AutoModel.conditionsHold(cond, s)) return
        val a = JSONObject(r.actionJson)
        val note = runCatching { act(ctx, r, a, s, pkg) }.getOrElse { "Failed: ${it.javaClass.simpleName}" }
        db(ctx).plans().automationFired(r.id, now, note)
        Log.i(TAG, "${r.id} fired: $note")
    }

    private fun act(ctx: Context, r: AutomationEntity, a: JSONObject, s: AutoModel.State, pkg: String?): String = when (a.optString("type")) {
        "notify" -> {
            app.lyfra.reminders.ClaudeMessages.notify(ctx, "auto-${r.id}", AutoModel.fill(a.getString("title"), s), a.optString("body").ifEmpty { null }?.let { AutoModel.fill(it, s) }, a.optString("kind").ifEmpty { null })
            "Notified"
        }
        "widget" -> {
            kotlinx.coroutines.runBlocking { app.lyfra.widget.MessageWidget.setMessage(ctx, AutoModel.fill(a.getString("text"), s), "other", "auto-${r.id}") }
            "Widget updated"
        }
        "dnd_on" -> if (dnd(ctx, true)) {
            val min = a.optInt("minutes", 0)
            if (min > 0) prefs(ctx).edit().putLong("dnd_until", System.currentTimeMillis() + min * 60_000L).apply()
            "Do not disturb on" + if (min > 0) " for $min min" else ""
        } else "Do not disturb needs permission (Lyfra → Settings → Automations)"
        "dnd_off" -> if (dnd(ctx, false)) "Do not disturb off" else "Do not disturb needs permission"
        "pause_app" -> {
            if (pkg != null) android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { app.lyfra.winddown.WindDownOverlay.show(ctx, pkg, "pause_night") } }
            "Paused ${s.app ?: pkg}"
        }
        else -> "Unknown action"
    }

    fun dndAllowed(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    /** Priority-only while on; back to normal when off. @return false without permission. */
    fun dnd(ctx: Context, on: Boolean): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return false
        nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return true
    }

    // ---------- the one alarm ----------

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, 7301, Intent(ctx, AutomationReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    suspend fun scheduleNext(ctx: Context, rules: List<AutomationEntity>) {
        val now = System.currentTimeMillis()
        val zNow = ZonedDateTime.now(LyfraTime.ZONE)
        val times = mutableListOf<Long>()
        prefs(ctx).getLong("dnd_until", 0L).takeIf { it > now }?.let { times += it }
        for (r in rules) {
            val t = runCatching { JSONObject(r.triggerJson) }.getOrNull() ?: continue
            when (t.optString("type")) {
                "time", "steps_below" -> AutoModel.nextFixed(t, zNow)?.let { times += it.toInstant().toEpochMilli() }
                "event_start", "event_end" -> {
                    val before = t.optInt("minutes_before", 0) * 60_000L
                    val start = t.optString("type") == "event_start"
                    db(ctx).calendar().between(now - 12 * 3_600_000L, now + 2 * 86_400_000L)
                        .filter { !it.allDay && it.busy && AutoModel.eventMatches(t, it.title) }
                        .map { if (start) it.start - before else it.end }.filter { it > now }.minOrNull()?.let { times += it }
                }
            }
        }
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx)
        am.cancel(pi)
        // Calendar changes during the day: re-plan at least every 6 hours.
        val next = (times.minOrNull() ?: Long.MAX_VALUE).coerceAtMost(now + 6 * 3_600_000L)
        if (rules.isEmpty() && times.isEmpty()) return
        if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        prefs(ctx).edit().putLong("next_alarm", next).apply()
    }

    fun nextAlarm(ctx: Context) = prefs(ctx).getLong("next_alarm", 0L)

    /** Run a rule's action right now, ignoring its trigger, conditions and cooldown (to try it out). */
    suspend fun test(ctx: Context, id: String): String? {
        val r = db(ctx).plans().automation(id) ?: return null
        val now = System.currentTimeMillis()
        val note = runCatching { act(ctx, r, JSONObject(r.actionJson), state(ctx, now), null) }.getOrElse { "Failed: ${it.javaClass.simpleName}" }
        db(ctx).plans().automationNote(id, "Tested ${LyfraTime.clock(now)}: $note")
        return note
    }
}

@AndroidEntryPoint
class AutomationReceiver : BroadcastReceiver() {
    @Inject lateinit var db: LyfraDatabase
    override fun onReceive(context: Context, intent: Intent) {
        val done = goAsync()
        Automations.scope.launch { try { runCatching { Automations.handle(context.applicationContext, Automations.Event.Alarm) } } finally { done.finish() } }
    }
}
