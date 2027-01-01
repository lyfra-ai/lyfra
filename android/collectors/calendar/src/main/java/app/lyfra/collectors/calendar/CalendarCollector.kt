package app.lyfra.collectors.calendar

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Instances
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.CalendarEventEntity
import app.lyfra.core.model.LyfraTime

/** Calendar instances from 60 days back to 30 days ahead (recurring events expanded). */
class CalendarCollector(private val context: Context, private val db: LyfraDatabase) {
    private val day = 24 * 3_600_000L

    suspend fun sync(now: Long): Int {
        val from = LyfraTime.dayStart(now) - 60 * day
        val to = LyfraTime.dayStart(now) + 31 * day
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from); ContentUris.appendId(it, to)
        }.build()
        val proj = arrayOf(
            Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY,
            Instances.EVENT_LOCATION, Instances.AVAILABILITY, Instances.CALENDAR_DISPLAY_NAME,
            Instances.SELF_ATTENDEE_STATUS, Instances.STATUS,
        )
        val rows = mutableListOf<CalendarEventEntity>()
        context.contentResolver.query(uri, proj, null, null, "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(9) == Instances.STATUS_CANCELED) continue
                val eventId = c.getLong(0)
                val begin = c.getLong(1)
                rows += CalendarEventEntity(
                    id = "$eventId:$begin",
                    eventId = eventId,
                    start = begin,
                    end = c.getLong(2),
                    localDate = LyfraTime.localDate(begin),
                    title = c.getString(3)?.take(150),
                    allDay = c.getInt(4) == 1,
                    attendeeCount = 0,
                    location = c.getString(5)?.take(150),
                    busy = c.getInt(6) == Instances.AVAILABILITY_BUSY,
                    calendarName = c.getString(7),
                    selfStatus = when (c.getInt(8)) {
                        Attendees.ATTENDEE_STATUS_ACCEPTED -> "accepted"
                        Attendees.ATTENDEE_STATUS_DECLINED -> "declined"
                        Attendees.ATTENDEE_STATUS_TENTATIVE -> "tentative"
                        Attendees.ATTENDEE_STATUS_INVITED -> "invited"
                        else -> "none"
                    },
                )
            }
        }
        val counts = attendeeCounts(rows.map { it.eventId }.distinct())
        val withCounts = rows.map { it.copy(attendeeCount = counts[it.eventId] ?: 0) }
        db.calendar().replaceRange(from, to, withCounts)
        return withCounts.size
    }

    private fun attendeeCounts(ids: List<Long>): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        ids.chunked(400).forEach { chunk ->
            val sel = "${Attendees.EVENT_ID} IN (${chunk.joinToString(",")})"
            context.contentResolver.query(Attendees.CONTENT_URI, arrayOf(Attendees.EVENT_ID), sel, null, null)?.use { c ->
                while (c.moveToNext()) out.merge(c.getLong(0), 1, Int::plus)
            }
        }
        return out
    }

    companion object {
        val OBSERVE_URI = CalendarContract.CONTENT_URI
    }
}
