package app.lyfra.collectors.calendar

import android.content.Context
import android.provider.CallLog
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.CallDailyEntity
import app.lyfra.core.model.LyfraTime

/** Daily call counts and minutes only (spec 4, collector 9). Numbers and names are never read. */
class CallLogCollector(private val context: Context, private val db: LyfraDatabase) {
    suspend fun sync(now: Long, days: Int): Int {
        val from = LyfraTime.dayStart(now) - days * 24 * 3_600_000L
        data class Acc(var inc: Int = 0, var out: Int = 0, var missed: Int = 0, var rejected: Int = 0, var blocked: Int = 0, var sec: Long = 0)
        val byDay = sortedMapOf<String, Acc>()
        // A row for every day, so "no calls today" is 0 rather than missing.
        for (i in 0..days) byDay[LyfraTime.localDate(now - i * 24 * 3_600_000L)] = Acc()
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.DURATION),
            "${CallLog.Calls.DATE} >= ?", arrayOf(from.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val a = byDay.getOrPut(LyfraTime.localDate(c.getLong(0))) { Acc() }
                when (c.getInt(1)) {
                    CallLog.Calls.INCOMING_TYPE -> a.inc++
                    CallLog.Calls.OUTGOING_TYPE -> a.out++
                    CallLog.Calls.MISSED_TYPE -> a.missed++
                    CallLog.Calls.REJECTED_TYPE -> a.rejected++
                    CallLog.Calls.BLOCKED_TYPE -> a.blocked++
                }
                a.sec += c.getLong(2)
            }
        }
        val rows = byDay.map { (d, a) -> CallDailyEntity(d, a.inc, a.out, a.missed, (a.sec / 60).toInt(), a.rejected, a.blocked) }
        db.misc().upsertCalls(rows)
        return rows.size
    }
}
