package app.lyfra.verify

import android.Manifest
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.Telephony
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.lyfra.collectors.battery.DeviceStateReader
import app.lyfra.collectors.health.HealthCollector
import app.lyfra.collectors.sms.BankSmsParser
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.model.LyfraTime
import app.lyfra.util.AppLabels
import app.lyfra.util.Permissions
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.abs

data class Check(val area: String, val what: String, val lyfra: String, val source: String, val status: Status, val note: String? = null) {
    enum class Status { OK, WARN, FAIL, SKIP }
}

/**
 * Recomputes each number from its original source (Android usage stats, Health Connect,
 * calendar, call log, SMS inbox) and compares it with what Lyfra stored.
 * Results are shown in Debug → Data check and logged under Lyfra/Verify.
 */
private object Lyfra { fun hmOf(s: Long) = LyfraTime.hm(s) }

class DataVerifier(private val ctx: Context, private val db: LyfraDatabase) {
    private val day = 24 * 3_600_000L

    suspend fun run(): List<Check> {
        val out = mutableListOf<Check>()
        val now = System.currentTimeMillis()
        val today = LyfraTime.dayStart(now)
        fun safe(area: String, block: suspend () -> Unit) = suspend {
            try { block() } catch (e: Exception) { out += Check(area, "check failed", "", "", Check.Status.FAIL, "${e.javaClass.simpleName}: ${e.message}") }
        }
        safe("Screen time") { screenTime(out, today, now) }()
        safe("Health") { health(out, today, now) }()
        safe("Calendar") { calendar(out, today) }()
        safe("Calls") { calls(out, now) }()
        safe("Money") { money(out, now) }()
        safe("Notifications") { notifications(out, today) }()
        // The values and notes are personal (steps, spends, app names, bank SMS text): the log gets counts and areas only.
        Log.i(TAG, "${out.size} checks: " + out.groupingBy { it.status }.eachCount().entries.joinToString { "${it.value} ${it.key}" } +
            out.filter { it.status == Check.Status.WARN || it.status == Check.Status.FAIL }.map { it.area }.distinct().let { if (it.isEmpty()) "" else " | to look at: " + it.joinToString() })
        return out
    }

    private fun pct(a: Double, b: Double) = if (b == 0.0) (if (a == 0.0) 0.0 else 100.0) else abs(a - b) / b * 100

    private fun status(diffPct: Double, warn: Double, fail: Double) = when {
        diffPct <= warn -> Check.Status.OK
        diffPct <= fail -> Check.Status.WARN
        else -> Check.Status.FAIL
    }

    private suspend fun screenTime(out: MutableList<Check>, today: Long, now: Long) {
        if (!DeviceStateReader(ctx).hasUsageAccess()) { out += Check("Screen time", "usage access", "", "", Check.Status.SKIP, "not granted"); return }
        // Reference: replay today's raw events fresh with the calibrated method (matches Digital
        // Wellbeing within ~5%). Catches stale or broken stored data.
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val ev = usm.queryEvents(today - 3 * 3_600_000L, now)
        val e = UsageEvents.Event()
        val acc = app.lyfra.collectors.usage.UsageCollector.Accumulator(today)
        var unlocks = 0
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> acc.resumed(e.packageName, e.className, e.timeStamp)
                UsageEvents.Event.ACTIVITY_PAUSED -> acc.paused(e.packageName, e.className, e.timeStamp)
                UsageEvents.Event.SCREEN_INTERACTIVE -> acc.screenOn(e.timeStamp)
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> acc.screenOff(e.timeStamp)
                UsageEvents.Event.KEYGUARD_HIDDEN -> if (e.timeStamp >= today) unlocks++
            }
        }
        acc.finish(now)
        val total = HashMap<String, Long>()
        acc.seconds.forEach { (k, v) -> total.merge(k.second, v * 1000, Long::plus) }
        val srcVisible = total.filterKeys { it !in AppLabels.HIDDEN }
        val srcSec = srcVisible.values.sum() / 1000
        val ours = db.usage().hourlyBetween(today, today + day)
        val oursByPkg = ours.groupBy { it.pkg }.mapValues { (_, l) -> l.sumOf { it.fgSeconds } }
        val oursSec = oursByPkg.filterKeys { it !in AppLabels.HIDDEN }.values.sum()
        val d = pct(oursSec.toDouble(), srcSec.toDouble())
        out += Check("Screen time", "today total", LyfraTime.hm(oursSec), LyfraTime.hm(srcSec), status(d, 5.0, 15.0),
            "Lyfra updates hourly; the last hour may be missing")
        // Android's own daily totals (what Digital Wellbeing builds on).
        val agg = usm.queryAndAggregateUsageStats(today, now)
        val aggFg = agg.filterKeys { it !in AppLabels.HIDDEN }.values.sumOf { it.totalTimeInForeground } / 1000
        val aggVis = agg.filterKeys { it !in AppLabels.HIDDEN }.values.sumOf { it.totalTimeVisible } / 1000
        out += Check("Screen time", "system aggregate (fg / visible)", Lyfra.hmOf(oursSec), "${LyfraTime.hm(aggFg)} / ${LyfraTime.hm(aggVis)}", Check.Status.SKIP, "reference only")
        val labels = AppLabels(ctx)
        srcVisible.entries.sortedByDescending { it.value }.take(5).forEach { (pkg, ms) ->
            val o = oursByPkg[pkg] ?: 0
            val a = agg[pkg]
            out += Check("Screen time", labels.label(pkg), LyfraTime.hm(o), LyfraTime.hm(ms / 1000), status(pct(o.toDouble(), ms / 1000.0), 10.0, 25.0),
                "system fg ${LyfraTime.hm((a?.totalTimeInForeground ?: 0) / 1000)} · visible ${LyfraTime.hm((a?.totalTimeVisible ?: 0) / 1000)}")
        }
        val ourUnlocks = db.usage().sessionsBetween(today, today + day).sumOf { it.unlocks }
        out += Check("Screen time", "unlocks today", "$ourUnlocks", "$unlocks", status(pct(ourUnlocks.toDouble(), unlocks.toDouble()), 10.0, 25.0))
    }

    private suspend fun health(out: MutableList<Check>, today: Long, now: Long) {
        if (!HealthCollector.isAvailable(ctx)) { out += Check("Health", "Health Connect", "", "", Check.Status.SKIP, "not available"); return }
        val hc = HealthConnectClient.getOrCreate(ctx)
        val granted = hc.permissionController.getGrantedPermissions()
        val dates = listOf(today - day, today)
        if (HealthPermission.getReadPermission(StepsRecord::class) in granted) for (d in dates) {
            val date = LyfraTime.localDate(d)
            val src = hc.aggregate(
                AggregateRequest(
                    setOf(StepsRecord.COUNT_TOTAL),
                    TimeRangeFilter.between(LocalDateTime.ofInstant(Instant.ofEpochMilli(d), LyfraTime.ZONE), LocalDateTime.ofInstant(Instant.ofEpochMilli(minOf(d + day, now)), LyfraTime.ZONE)),
                ),
            )[StepsRecord.COUNT_TOTAL] ?: 0
            val ours = db.health().dailyFor(date)?.steps ?: 0
            val tr = TimeRangeFilter.between(LocalDateTime.ofInstant(Instant.ofEpochMilli(d), LyfraTime.ZONE), LocalDateTime.ofInstant(Instant.ofEpochMilli(minOf(d + day, now)), LyfraTime.ZONE))
            val recs = hc.readRecords(ReadRecordsRequest(StepsRecord::class, tr, pageSize = 5000)).records
            val byOrigin = recs.groupBy { it.metadata.dataOrigin.packageName }.mapValues { (_, l) -> l.sumOf { it.count } }
            val grouped = hc.aggregateGroupByPeriod(
                androidx.health.connect.client.request.AggregateGroupByPeriodRequest(setOf(StepsRecord.COUNT_TOTAL), tr, java.time.Period.ofDays(1)),
            ).sumOf { it.result[StepsRecord.COUNT_TOTAL] ?: 0 }
            // The wearable is the reference: compare with Fitbit's own records when present.
            val fitbit = byOrigin["com.fitbit.FitbitMobile"]
            val ref = fitbit ?: src
            out += Check("Health", "steps $date" + if (fitbit != null) " (vs Fitbit)" else "", "$ours", "$ref", status(pct(ours.toDouble(), ref.toDouble()), 3.0, 10.0),
                "per app (raw): " + byOrigin.entries.joinToString { "${it.key.substringAfterLast('.')}=${it.value}" } + " · groupByPeriod=$grouped")
        }
        if (HealthPermission.getReadPermission(SleepSessionRecord::class) in granted) {
            val s = hc.readRecords(ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(Instant.ofEpochMilli(today - 18 * 3_600_000L), Instant.ofEpochMilli(now)))).records
            val main = s.maxByOrNull { it.endTime.toEpochMilli() - it.startTime.toEpochMilli() }
            val ours = db.health().lastSleepEndingAfter(today - 6 * 3_600_000L)
            if (main == null) out += Check("Health", "last night's sleep", ours?.let { LyfraTime.hm(it.durationMin * 60L) } ?: "none", "none", if (ours == null) Check.Status.OK else Check.Status.WARN)
            else {
                val stageMs = main.stages.filter { it.stage !in setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED) }
                    .sumOf { it.endTime.toEpochMilli() - it.startTime.toEpochMilli() }
                val asleepMin = (if (main.stages.isEmpty()) main.endTime.toEpochMilli() - main.startTime.toEpochMilli() else stageMs) / 60_000
                out += Check("Health", "last night asleep", ours?.let { LyfraTime.hm(it.durationMin * 60L) } ?: "none",
                    LyfraTime.hm(asleepMin * 60), status(pct((ours?.durationMin ?: 0).toDouble(), asleepMin.toDouble()), 2.0, 8.0),
                    "bed ${LyfraTime.clock(main.startTime.toEpochMilli())}–${LyfraTime.clock(main.endTime.toEpochMilli())} · source ${main.metadata.dataOrigin.packageName}")
            }
        }
        if (HealthPermission.getReadPermission(RestingHeartRateRecord::class) in granted) {
            val r = hc.readRecords(ReadRecordsRequest(RestingHeartRateRecord::class, TimeRangeFilter.between(Instant.ofEpochMilli(today - 2 * day), Instant.ofEpochMilli(now)))).records.maxByOrNull { it.time }
            if (r != null) {
                val d = LyfraTime.localDate(r.time.toEpochMilli())
                val ours = db.health().dailyFor(d)?.restingHr
                out += Check("Health", "resting HR $d", ours?.let { "%.0f".format(it) } ?: "none", "${r.beatsPerMinute}",
                    if (ours != null && abs(ours - r.beatsPerMinute) <= 1) Check.Status.OK else Check.Status.WARN)
            }
        }
    }

    private suspend fun calendar(out: MutableList<Check>, today: Long) {
        if (!Permissions.granted(ctx, Manifest.permission.READ_CALENDAR)) return
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, today); ContentUris.appendId(it, today + 2 * day)
        }.build()
        var src = 0
        ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.STATUS), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getInt(0) != CalendarContract.Instances.STATUS_CANCELED) src++
        }
        val ours = db.calendar().between(today, today + 2 * day).count { it.start < today + 2 * day && it.end > today }
        out += Check("Calendar", "events today + tomorrow", "$ours", "$src", if (ours == src) Check.Status.OK else Check.Status.WARN,
            "calendar re-syncs a minute after any change")
    }

    private suspend fun calls(out: MutableList<Check>, now: Long) {
        if (!Permissions.granted(ctx, Manifest.permission.READ_CALL_LOG)) return
        val from = LyfraTime.dayStart(now) - 6 * day
        var n = 0; var sec = 0L
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.TYPE, CallLog.Calls.DURATION), "${CallLog.Calls.DATE} >= ?", arrayOf(from.toString()), null)?.use { c ->
            while (c.moveToNext()) { n++; sec += c.getLong(1) }
        }
        val ours = db.misc().callsFrom(LyfraTime.localDate(from))
        val oursN = ours.sumOf { it.incoming + it.outgoing + it.missed }
        out += Check("Calls", "calls, 7 days", "$oursN", "$n", if (oursN == n) Check.Status.OK else Check.Status.WARN, "updated hourly")
        out += Check("Calls", "talk minutes, 7 days", "${ours.sumOf { it.totalMin }}", "${sec / 60}",
            if (abs(ours.sumOf { it.totalMin } - sec / 60) <= ours.size) Check.Status.OK else Check.Status.WARN)
    }

    private suspend fun money(out: MutableList<Check>, now: Long) {
        if (!Permissions.granted(ctx, Manifest.permission.READ_SMS)) return
        val from = now - 30 * day
        // Every inbox SMS the parser accepts (from non-promo bank senders) should have a stored row.
        var candidates = 0
        val missing = mutableListOf<String>()
        val stored = db.txns().between(from - 1, now + 1)
        val seenAt = HashMap<String, Long>()
        ctx.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ?", arrayOf(from.toString()), "${Telephony.Sms.DATE} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val addr = c.getString(0) ?: continue
                if (Regex("^\\+?\\d{10,13}$").matches(addr) || addr.endsWith("-P", true)) continue
                val body = c.getString(1) ?: continue
                val p = BankSmsParser.parse(body) ?: continue
                val ts = c.getLong(2)
                // Same text within 15 min from another sender ID is one transaction.
                val prev = seenAt[body]
                seenAt[body] = ts
                if (prev != null && abs(ts - prev) < 15 * 60_000L) continue
                candidates++
                val hit = stored.any { it.amountPaise == p.amountPaise && abs(it.ts - ts) < 10 * 60_000L }
                if (!hit) missing += "${LyfraTime.displayDate(ts).take(5)} ₹${p.amountPaise / 100} ${body.take(50)}"
            }
        }
        out += Check("Money", "bank SMS → stored, 30 days", "${candidates - missing.size}", "$candidates",
            if (missing.isEmpty()) Check.Status.OK else Check.Status.FAIL, missing.take(5).joinToString("\n").ifEmpty { null })
        // Unlinked near-duplicates: same amount, same direction, within 5 min, both counted.
        val counted = stored.filter { it.direction in setOf("DEBIT", "REFUND") }
        val dups = counted.flatMap { a -> counted.filter { b -> b.id > a.id && b.amountPaise == a.amountPaise && abs(b.ts - a.ts) < 5 * 60_000L } .map { a to it } }
        out += Check("Money", "possible double-counts", "${dups.size}", "0", if (dups.isEmpty()) Check.Status.OK else Check.Status.WARN,
            dups.take(5).joinToString("\n") { (a, b) -> "₹${a.amountPaise / 100}: ${a.merchantNorm} (${a.source}) / ${b.merchantNorm} (${b.source})" }.ifEmpty { null })
        val unknown = counted.filter { it.direction == "DEBIT" && (it.merchantNorm == null || it.merchantNorm == "Unknown") }
        out += Check("Money", "spends with unknown merchant", "${unknown.size}", "0", if (unknown.size <= 2) Check.Status.OK else Check.Status.WARN,
            unknown.take(5).joinToString("\n") { "₹${it.amountPaise / 100} ${LyfraTime.displayDate(it.ts).take(5)} ${it.channel} ··${it.accountLast4}" }.ifEmpty { null })
        val other = counted.filter { it.direction == "DEBIT" && it.category == "Other" }
        if (other.isNotEmpty()) out += Check("Money", "spends in 'Other'", "${other.size} · ₹${other.sumOf { it.amountPaise } / 100}", "", Check.Status.WARN,
            other.sortedByDescending { it.amountPaise }.take(5).joinToString("\n") { "₹${it.amountPaise / 100} ${it.merchantNorm}" })
    }

    private suspend fun notifications(out: MutableList<Check>, today: Long) {
        val enabled = Permissions.notificationListenerEnabled(ctx)
        val n = db.notifications().between(today, today + day).size
        out += Check("Notifications", "listener on / stored today", if (enabled) "on · $n" else "off", "", if (enabled && n > 0) Check.Status.OK else Check.Status.WARN,
            if (enabled && n == 0) "no notifications stored today yet" else null)
    }

    companion object { const val TAG = "Lyfra/Verify" }
}
