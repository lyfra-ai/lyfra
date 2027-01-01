package app.lyfra.collectors.usage

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.AppUsageHourlyEntity
import app.lyfra.core.data.entity.ScreenSessionEntity
import app.lyfra.core.model.LyfraTime

/**
 * Screen time from UsageStatsManager events (spec 4, collector 5). Each run recomputes from a
 * couple of hours before the last run, so sessions that were still open are completed.
 * The first run backfills as far as Android keeps events (typically 7–10 days).
 */
class UsageCollector(private val context: Context, private val db: LyfraDatabase) {
    private val hour = 3_600_000L

    /**
     * Pure accumulation logic, separated for unit testing. Calibrated against Samsung Digital
     * Wellbeing (within about 5% on total and per-app time):
     *  - every activity is tracked separately, counted per (package, class) because apps like
     *    Instagram stack several instances of one activity and resume the new one before pausing
     *    the old one;
     *  - the app on screen is the most recently resumed activity that is still open;
     *  - time only counts while the display is on.
     */
    class Accumulator(private val windowStart: Long) {
        val seconds = HashMap<Pair<Long, String>, Long>()
        val launches = HashMap<Pair<Long, String>, Int>()
        val sessions = mutableListOf<ScreenSessionEntity>()

        private val open = HashMap<String, Int>()
        private val lastResumed = HashMap<String, Long>()
        private var current: String? = null
        private val lastLeft = HashMap<String, Long>()
        private var lastT: Long? = null
        private var screenOn = false
        private var screenStart: Long? = null
        private var unlocks = 0

        private fun key(pkg: String, cls: String?) = "$pkg|${cls.orEmpty()}"

        /** Credits time since the previous event to the app on screen. */
        private fun advance(t: Long) {
            val from = lastT
            lastT = t
            val pkg = current ?: return
            if (!screenOn || from == null) return
            // A gap of > 4 h without any event means missing data, not 4 h of use.
            if (t - from > 4 * 3_600_000L) return
            var s = maxOf(from, windowStart)
            while (s < t) {
                val h = LyfraTime.hourStart(s)
                val e = minOf(t, h + 3_600_000L)
                val k = h to pkg
                seconds[k] = (seconds[k] ?: 0) + (e - s) / 1000
                s = e
            }
        }

        private fun recomputeCurrent(t: Long) {
            val before = current
            current = open.filterValues { it > 0 }.keys.maxByOrNull { lastResumed[it] ?: 0L }?.substringBefore('|')
            val now = current
            if (before != null && before != now) lastLeft[before] = t
            // A "launch" is coming back to an app after ≥ 60 s elsewhere, not every screen change
            // inside it (Instagram showed ~600 "launches" a day).
            val away = now?.let { lastLeft[it] }
            if (now != null && now != before && t >= windowStart && (away == null || t - away >= 60_000L)) {
                val k = LyfraTime.hourStart(t) to now
                launches[k] = (launches[k] ?: 0) + 1
            }
        }

        fun resumed(pkg: String, cls: String?, t: Long) {
            advance(t)
            if (!screenOn) { screenOn = true; if (screenStart == null) screenStart = t } // an app can only resume on a lit screen
            val k = key(pkg, cls)
            open[k] = (open[k] ?: 0) + 1
            lastResumed[k] = t
            recomputeCurrent(t)
        }

        fun paused(pkg: String, cls: String?, t: Long) {
            advance(t)
            val k = key(pkg, cls)
            val n = (open[k] ?: 0) - 1
            if (n <= 0) open.remove(k) else open[k] = n
            recomputeCurrent(t)
        }

        fun screenOn(t: Long) {
            advance(t)
            screenOn = true
            if (screenStart == null) { screenStart = t; unlocks = 0 }
        }

        fun unlocked(t: Long) { if (screenStart == null) screenStart = t; unlocks++ }

        fun screenOff(t: Long) {
            advance(t)
            screenOn = false
            val s = screenStart
            if (s != null && t > s && t >= windowStart) {
                sessions += ScreenSessionEntity(start = s, end = t, localDate = LyfraTime.localDate(s), unlocks = unlocks)
            }
            screenStart = null; unlocks = 0
        }

        fun finish(now: Long) {
            advance(now)
            screenStart?.let { s -> if (now > s) sessions += ScreenSessionEntity(s, now, LyfraTime.localDate(s), unlocks) }
        }
    }

    /** @return rows written; [cursor] is the last run's timestamp (null on first run). */
    fun compute(now: Long, cursor: Long?): Triple<Long, List<AppUsageHourlyEntity>, List<ScreenSessionEntity>> {
        val windowStart = if (cursor == null) LyfraTime.dayStart(now - 10L * 24 * hour)
        else LyfraTime.hourStart(cursor) - 2 * hour
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val events = usm.queryEvents(windowStart - 3 * hour, now)
        val acc = Accumulator(windowStart)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val t = e.timeStamp
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> acc.resumed(e.packageName, e.className, t)
                UsageEvents.Event.ACTIVITY_PAUSED -> acc.paused(e.packageName, e.className, t)
                UsageEvents.Event.SCREEN_INTERACTIVE -> acc.screenOn(t)
                UsageEvents.Event.KEYGUARD_HIDDEN -> acc.unlocked(t)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> acc.screenOff(t)
            }
        }
        acc.finish(now)
        val keys = acc.seconds.keys + acc.launches.keys
        val rows = keys.map { k ->
            AppUsageHourlyEntity(k.first, k.second, LyfraTime.localDate(k.first), acc.seconds[k] ?: 0, acc.launches[k] ?: 0)
        }.filter { it.fgSeconds > 0 || it.launches > 0 }
        return Triple(windowStart, rows, acc.sessions.filter { it.start >= windowStart })
    }

    /** Android Auto sessions (≥ 3 min, gaps < 5 min merged) are drives, even with the phone screen off. */
    private suspend fun androidAutoTrips(from: Long, now: Long) {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val ev = usm.queryEvents(from, now)
        val e = UsageEvents.Event()
        val spans = mutableListOf<LongArray>()
        var start: Long? = null
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.packageName != "com.google.android.projection.gearhead") continue
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> if (start == null) start = e.timeStamp
                UsageEvents.Event.ACTIVITY_STOPPED -> start?.let { spans += longArrayOf(it, e.timeStamp); start = null }
            }
        }
        start?.let { spans += longArrayOf(it, now) }
        val merged = mutableListOf<LongArray>()
        for (sp in spans.sortedBy { it[0] }) {
            val last = merged.lastOrNull()
            if (last != null && sp[0] - last[1] < 5 * 60_000L) last[1] = maxOf(last[1], sp[1]) else merged += sp
        }
        merged.filter { it[1] - it[0] >= 3 * 60_000L }.forEach { (s, t) ->
            db.location().upsertTrip(app.lyfra.core.data.entity.TripEntity(s, t, LyfraTime.localDate(s), "android_auto", "Car", null))
        }
    }

    suspend fun sync(now: Long, cursor: Long?): Int {
        val (from, rows, sessions) = compute(now, cursor)
        db.usage().replaceFrom(from, rows, sessions)
        runCatching { androidAutoTrips(from, now) }
        return rows.size + sessions.size
    }
}
