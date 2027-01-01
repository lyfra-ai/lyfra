package app.lyfra.util

import android.Manifest
import android.content.Context
import android.provider.CallLog
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.KeepInTouchEntity
import app.lyfra.core.model.LyfraTime

/**
 * People the user wants to keep in touch with. Last contact comes from the call log on the phone; names and numbers
 * never leave it (the assistant sees initials). A gentle nudge when someone is overdue, at most once every 3 days each.
 */
object KeepInTouch {
    private const val DAY = 86_400_000L

    fun norm(number: String): String = number.filter { it.isDigit() }.takeLast(10)

    fun canRead(ctx: Context) = Permissions.granted(ctx, Manifest.permission.READ_CALL_LOG)

    data class Status(val person: KeepInTouchEntity, val lastCall: Long?, val daysSince: Int?, val overdueBy: Int)

    /** Last answered/outgoing call per normalised number over [days]. */
    fun lastCalls(ctx: Context, days: Int = 365): Map<String, Long> {
        if (!canRead(ctx)) return emptyMap()
        val out = HashMap<String, Long>()
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.TYPE),
            "${CallLog.Calls.DATE} > ?", arrayOf((System.currentTimeMillis() - days * DAY).toString()), "${CallLog.Calls.DATE} DESC")?.use { c ->
            while (c.moveToNext()) {
                val n = norm(c.getString(0) ?: continue); if (n.length < 6) continue
                val talked = c.getLong(2) > 0 || c.getInt(3) == CallLog.Calls.OUTGOING_TYPE
                if (talked && n !in out) out[n] = c.getLong(1)
            }
        }
        return out
    }

    /** People called most in the last 90 days (name from the call log), for quick adding. */
    fun suggestions(ctx: Context, exclude: Set<String>): List<Triple<String, String, Int>> {
        if (!canRead(ctx)) return emptyList()
        val count = HashMap<String, Int>(); val names = HashMap<String, String>(); val raw = HashMap<String, String>()
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DURATION),
            "${CallLog.Calls.DATE} > ?", arrayOf((System.currentTimeMillis() - 90 * DAY).toString()), null)?.use { c ->
            while (c.moveToNext()) {
                val num = c.getString(0) ?: continue; val n = norm(num); if (n.length < 6 || n in exclude || c.getLong(2) <= 0) continue
                val name = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue // saved contacts only
                count[n] = (count[n] ?: 0) + 1; names[n] = name; raw[n] = num
            }
        }
        return count.entries.sortedByDescending { it.value }.take(8).map { Triple(names[it.key]!!, raw[it.key]!!, it.value) }
    }

    suspend fun statuses(ctx: Context, db: LyfraDatabase, now: Long = System.currentTimeMillis()): List<Status> {
        val last = lastCalls(ctx)
        return db.plans().keepInTouch().map { p ->
            val l = last[p.number]
            val days = l?.let { ((now - it) / DAY).toInt() }
            Status(p, l, days, ((days ?: (((now - p.createdAt) / DAY).toInt())) - p.everyDays).coerceAtLeast(0))
        }.sortedByDescending { it.overdueBy }
    }

    suspend fun add(db: LyfraDatabase, name: String, number: String, everyDays: Int) =
        db.plans().upsertKeepInTouch(KeepInTouchEntity(norm(number), name.take(60), everyDays.coerceIn(1, 365), null, null, System.currentTimeMillis()))

    /** Hourly: between 10:00 and 20:00, one nudge for the most overdue person not nudged in 3 days. */
    suspend fun maybeNudge(ctx: Context, db: LyfraDatabase, now: Long = System.currentTimeMillis()) {
        val h = LyfraTime.hourOfDay(now)
        if (h < 10 || h >= 21) return
        // Messages from people on the list that weren't opened (from the notification listener), separate from the call nudge.
        app.lyfra.notes.NotifActions.kitNudge(ctx, db, lastCalls(ctx, 7), now)
        if (h >= 20 || !canRead(ctx)) return
        val p = ctx.getSharedPreferences("lyfra_kit", Context.MODE_PRIVATE)
        if (now - p.getLong("last_any", 0) < 20 * 3_600_000L) return // at most one a day
        val s = statuses(ctx, db, now).firstOrNull { it.overdueBy > 0 && (it.person.snoozedUntil ?: 0) < now && now - (it.person.lastNudged ?: 0) > 3 * DAY } ?: return
        val first = s.person.name.substringBefore(" ")
        val body = s.daysSince?.let { "It's been $it days since you last spoke. A quick call?" } ?: "You haven't called in a while. A quick call?"
        app.lyfra.reminders.Reminders.post(ctx, app.lyfra.reminders.Reminders.CH_REMINDERS, 7400 + (s.person.number.hashCode() and 0xff), "Call $first?", body)
        db.plans().upsertKeepInTouch(s.person.copy(lastNudged = now))
        p.edit().putLong("last_any", now).apply()
    }

    fun initials(name: String) = name.split(" ").filter { it.isNotBlank() }.joinToString(". ", postfix = ".") { it.first().uppercase() }
}
