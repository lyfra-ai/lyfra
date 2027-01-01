package app.lyfra.winddown

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.lyfra.automation.Automations
import app.lyfra.core.model.LyfraTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalTime

/**
 * Gentle app wind-down, set up by the user for apps they choose:
 *  - friction pause: opening a chosen app during wind-down hours, or once the daily budget is used,
 *    shows a short breathing pause first (and optionally "why are you opening this?"); then it opens.
 *  - soft overlay: while a chosen app is still in use during wind-down hours, a full-screen reminder
 *    with real context (time, sleep you'd get now, minutes used today); "5 more minutes" or close.
 * Runs only while the screen is on, checking the foreground app every ~1.5 s. Nothing leaves the phone.
 */
object WindDown {
    data class Config(
        val enabled: Boolean, val apps: Set<String>, val start: String, val end: String,
        val budgetMin: Int, val pauseSec: Int, val askWhy: Boolean,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_winddown", Context.MODE_PRIVATE)

    fun config(ctx: Context): Config = prefs(ctx).let { p ->
        Config(p.getBoolean("enabled", false), p.getStringSet("apps", emptySet())!!.toSet(), p.getString("start", "22:30")!!, p.getString("end", "06:00")!!,
            p.getInt("budget", 0), p.getInt("pause", 10), p.getBoolean("ask_why", true))
    }

    fun save(ctx: Context, c: Config) = prefs(ctx).edit().putBoolean("enabled", c.enabled).putStringSet("apps", c.apps).putString("start", c.start)
        .putString("end", c.end).putInt("budget", c.budgetMin).putInt("pause", c.pauseSec).putBoolean("ask_why", c.askWhy).apply()

    fun canShow(ctx: Context) = Settings.canDrawOverlays(ctx)

    fun inHours(c: Config, now: Long = System.currentTimeMillis()): Boolean = runCatching {
        val t = java.time.Instant.ofEpochMilli(now).atZone(LyfraTime.ZONE).toLocalTime()
        val a = LocalTime.parse(c.start.padStart(5, '0')); val b = LocalTime.parse(c.end.padStart(5, '0'))
        if (a <= b) t >= a && t < b else t >= a || t < b
    }.getOrDefault(false)

    /** Minutes the chosen apps were in the foreground today (live, from Android's usage stats). */
    fun usedTodayMin(ctx: Context, apps: Set<String>, now: Long = System.currentTimeMillis()): Int {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return 0
        val stats = runCatching { usm.queryAndAggregateUsageStats(LyfraTime.dayStart(now), now) }.getOrNull() ?: return 0
        return (apps.sumOf { stats[it]?.totalTimeInForeground ?: 0L } / 60_000).toInt()
    }

    /** Not shown again for this app until then (after "continue" or "5 more minutes"). */
    fun allowUntil(ctx: Context, pkg: String, until: Long) = prefs(ctx).edit().putLong("allow_$pkg", until).apply()
    private fun allowedUntil(ctx: Context, pkg: String) = prefs(ctx).getLong("allow_$pkg", 0L)

    /** "Why are you opening this?" answers, counted on the phone only. */
    fun countWhy(ctx: Context, why: String) = prefs(ctx).let { it.edit().putInt("why_$why", it.getInt("why_$why", 0) + 1).apply() }

    private var job: Job? = null

    fun startWatching(ctx: Context, scope: CoroutineScope) {
        val c = config(ctx)
        val windDown = c.enabled && c.apps.isNotEmpty() && canShow(ctx)
        // The same watcher also tells automations when an app is opened.
        if (!windDown && !app.lyfra.automation.Automations.wantsAppWatch(ctx)) return stopWatching()
        if (job?.isActive == true) return
        val app = ctx.applicationContext
        job = scope.launch {
            val usm = app.getSystemService(UsageStatsManager::class.java) ?: return@launch
            var fg: String? = null
            var since = System.currentTimeMillis()
            var lastCheck = System.currentTimeMillis() - 5_000
            while (isActive) {
                val now = System.currentTimeMillis()
                val ev = runCatching { usm.queryEvents(lastCheck, now) }.onFailure { note(app, "can't read the foreground app: ${it.javaClass.simpleName}") }.getOrNull()
                lastCheck = now
                val e = UsageEvents.Event()
                var opened: String? = null
                while (ev != null && ev.hasNextEvent()) {
                    ev.getNextEvent(e)
                    if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) { if (e.packageName != fg) { fg = e.packageName; since = e.timeStamp; opened = fg } }
                }
                if (opened != null && Automations.wantsAppWatch(app)) Automations.post(app, Automations.Event.AppOpen(opened))
                val cfg = config(app)
                val cur = fg
                if (!(cfg.enabled && cfg.apps.isNotEmpty() && canShow(app))) { delay(1_500); continue }
                if (cur != null && cur in cfg.apps && now >= allowedUntil(app, cur)) {
                    val hours = inHours(cfg, now)
                    val over = cfg.budgetMin > 0 && usedTodayMin(app, cfg.apps, now) >= cfg.budgetMin
                    when {
                        opened != null && (hours || over) -> show(app, cur, if (hours) "pause_night" else "pause_budget")
                        // Still using it during wind-down hours (opened before they began, or after a snooze).
                        hours && now - since > 60_000L -> show(app, cur, "overlay")
                    }
                }
                delay(1_500)
            }
        }
    }

    fun stopWatching() { job?.cancel(); job = null }

    /**
     * Android 15+ no longer lets a background app open a screen (even with "display over other apps"), so the pause is
     * drawn as an overlay window; the activity is only a fallback.
     */
    private fun show(ctx: Context, pkg: String, mode: String) {
        allowUntil(ctx, pkg, System.currentTimeMillis() + 60_000L) // no second screen while this one is up
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val ok = runCatching { WindDownOverlay.show(ctx, pkg, mode) }.onFailure { note(ctx, "overlay failed: ${it.javaClass.simpleName}") }.isSuccess
            if (!ok) runCatching {
                ctx.startActivity(Intent(ctx, WindDownActivity::class.java).putExtra("pkg", pkg).putExtra("mode", mode)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
            }.onFailure { note(ctx, "couldn't show the pause: ${it.javaClass.simpleName}") }
            if (ok) prefs(ctx).edit().putLong("last_shown", System.currentTimeMillis()).putString("last_shown_pkg", pkg).remove("problem").apply()
        }
    }

    private fun note(ctx: Context, problem: String) = prefs(ctx).edit().putString("problem", problem).putLong("problem_at", System.currentTimeMillis()).apply()

    fun lastShown(ctx: Context): Long = prefs(ctx).getLong("last_shown", 0L)
    fun watching(): Boolean = job?.isActive == true

    private fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(android.app.AppOpsManager::class.java) ?: return false
        return ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), ctx.packageName) == android.app.AppOpsManager.MODE_ALLOWED
    }

    /** Why the pause would or wouldn't appear right now, in plain words; null when it's working. */
    fun problem(ctx: Context): String? {
        val c = config(ctx)
        return when {
            !c.enabled -> "off: not turned on (Settings → Wind-down)"
            c.apps.isEmpty() -> "no apps chosen (Settings → Wind-down)"
            !canShow(ctx) -> "needs \"Display over other apps\" permission for Lyfra"
            !hasUsageAccess(ctx) -> "needs Usage access for Lyfra"
            else -> prefs(ctx).getString("problem", null)?.takeIf { System.currentTimeMillis() - prefs(ctx).getLong("problem_at", 0) < 3 * 86_400_000L }
        }
    }

    /** One line for Settings and get_data_status. */
    fun status(ctx: Context, now: Long = System.currentTimeMillis()): String {
        val c = config(ctx)
        problem(ctx)?.let { return "Not working: $it" }
        val shown = lastShown(ctx)
        val hours = "${c.start}–${c.end}" + if (c.budgetMin > 0) ", budget ${c.budgetMin} min/day" else ""
        return "On for ${c.apps.size} app${if (c.apps.size == 1) "" else "s"} ($hours)" + (if (inHours(c, now)) ", wind-down hours now" else "") +
            if (shown > 0) "; last pause shown ${LyfraTime.localDate(shown)} ${LyfraTime.clock(shown)}" else "; no pause shown yet"
    }

    /** "If you sleep now: ~6h 40m before your usual 07:50 wake-up", from the last two weeks' real wake times. */
    suspend fun sleepIfNow(ctx: Context): String? {
        val db = dagger.hilt.android.EntryPointAccessors.fromApplication(ctx.applicationContext, app.lyfra.widget.WidgetEntryPoint::class.java).db()
        val today = java.time.LocalDate.now(LyfraTime.ZONE)
        val wakes = db.health().sleepFrom(today.minusDays(14).toString()).groupBy { it.localDate }.values
            .mapNotNull { l -> l.maxByOrNull { it.durationMin }?.end }
            .map { java.time.Instant.ofEpochMilli(it).atZone(LyfraTime.ZONE).toLocalTime().toSecondOfDay() }
        if (wakes.size < 5) return null
        val wake = java.time.LocalTime.ofSecondOfDay(wakes.sorted()[wakes.size / 2].toLong())
        val now = java.time.ZonedDateTime.now(LyfraTime.ZONE)
        var next = now.toLocalDate().atTime(wake).atZone(LyfraTime.ZONE)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val min = java.time.Duration.between(now, next).toMinutes()
        // Only in the evening or at night: within 12 h of the usual wake-up, and never between 05:00 and 19:00.
        if (min > 12 * 60 || now.hour in 5 until 19) return null
        return "If you sleep now: about ${LyfraTime.hm(min * 60)} before your usual ${"%02d:%02d".format(java.util.Locale.ROOT, wake.hour, wake.minute)} wake-up."
    }
}
