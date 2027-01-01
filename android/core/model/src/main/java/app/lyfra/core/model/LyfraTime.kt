package app.lyfra.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything local is in the phone's own timezone; dates are DD/MM/YYYY. */
object LyfraTime {
    val ZONE: ZoneId = runCatching { ZoneId.systemDefault() }.getOrDefault(ZoneId.of("Asia/Kolkata"))
    private val ISO_DATE: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZONE)
    private val DISPLAY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZONE)
    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZONE)
    private val DAY_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm").withZone(ZONE)
    private val FULL: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZONE)

    /** local_date column value, e.g. "2026-11-30". ISO so it sorts and matches the relay. */
    fun localDate(ts: Long): String = ISO_DATE.format(Instant.ofEpochMilli(ts))

    fun displayDate(ts: Long): String = DISPLAY_DATE.format(Instant.ofEpochMilli(ts))
    fun clock(ts: Long): String = CLOCK.format(Instant.ofEpochMilli(ts))
    fun full(ts: Long): String = FULL.format(Instant.ofEpochMilli(ts))

    /** "20:10" if same IST day as [now], otherwise "Tue 08:15". */
    fun clockRelative(ts: Long, now: Long): String =
        if (localDate(ts) == localDate(now)) clock(ts) else DAY_CLOCK.format(Instant.ofEpochMilli(ts))

    private const val HOUR = 3_600_000L

    private fun offset(ts: Long): Long = ZONE.rules.getOffset(Instant.ofEpochMilli(ts)).totalSeconds * 1000L

    /** Start of the local (IST) hour containing [ts]. */
    fun hourStart(ts: Long): Long { val o = offset(ts); return Math.floorDiv(ts + o, HOUR) * HOUR - o }

    /** Start of the local (IST) day containing [ts]. */
    fun dayStart(ts: Long): Long { val o = offset(ts); return Math.floorDiv(ts + o, 24 * HOUR) * 24 * HOUR - o }

    fun hourOfDay(ts: Long): Int = ((ts - dayStart(ts)) / HOUR).toInt()

    /** "2026-11-30" → epoch millis of its IST midnight. */
    fun dayStartOf(localDate: String): Long =
        java.time.LocalDate.parse(localDate).atStartOfDay(ZONE).toInstant().toEpochMilli()

    /** "1h 05m" style for seconds. */
    fun hm(seconds: Long): String {
        val m = seconds / 60
        return if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m" else "${m}m"
    }

    /** "5h 40m", "45m", "2d 3h". */
    fun duration(ms: Long): String {
        val totalMin = (ms / 60_000L).coerceAtLeast(0)
        val days = totalMin / (60 * 24)
        val hours = (totalMin / 60) % 24
        val mins = totalMin % 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${mins}m"
            else -> "${mins}m"
        }
    }
}
