package app.lyfra.work

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.lyfra.collectors.battery.DeviceStateReader
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.collectors.calendar.CalendarCollector
import app.lyfra.collectors.calendar.CallLogCollector
import app.lyfra.collectors.health.HealthCollector
import app.lyfra.collectors.sms.SmsCollector
import app.lyfra.collectors.usage.UsageCollector
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.CollectorStateEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs the pull-based collectors (screen time, calendar, calls, SMS backfill, Health Connect)
 * inside one batched wake-up, records per-collector status, and never lets one failure stop
 * the others.
 */
@Singleton
class CollectorRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: LyfraDatabase,
    private val prefs: AppPrefs,
    private val selfCost: SelfCostTracker,
    private val device: DeviceStateReader,
    private val usage: UsageCollector,
    private val calendar: CalendarCollector,
    private val calls: CallLogCollector,
    private val sms: SmsCollector,
    private val health: HealthCollector,
    private val txnRecorder: app.lyfra.collectors.sms.TxnRecorder,
    private val location: app.lyfra.collectors.location.LocationCollector,
    private val signals: PhoneSignals,
) {
    private val lock = Mutex()

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    /** @param force run Health Connect regardless of charging/Wi-Fi (user tapped "Sync now"). */
    suspend fun runAll(force: Boolean) = lock.withLock {
        if (prefs.collectionPaused) return@withLock
        if (prefs.raw.getInt(K_UPLOAD_V, 1) < UPLOAD_VERSION) {
            // Upload format changed (anonymised): send everything once to the freshly wiped relay.
            prefs.raw.edit().putInt(K_UPLOAD_V, UPLOAD_VERSION).putBoolean(K_FULL_SYNC, true).apply()
        }
        val now = System.currentTimeMillis()

        if (prefs.raw.getInt(K_USAGE_V, 1) < USAGE_VERSION) {
            // Screen-time method recalibrated: recompute the history Android still has (~10 days).
            db.misc().state(USAGE)?.let { db.misc().upsertState(it.copy(cursor = null)) }
            prefs.raw.edit().putInt(K_USAGE_V, USAGE_VERSION).apply()
        }
        if (prefs.collectorEnabled(USAGE) && device.hasUsageAccess()) run(USAGE) { st ->
            usage.sync(now, st?.cursor?.toLongOrNull()) to now.toString()
        }
        if (prefs.collectorEnabled(CALENDAR) && granted(Manifest.permission.READ_CALENDAR)) run(CALENDAR) { st ->
            calendar.sync(now) to st?.cursor
        }
        if (prefs.collectorEnabled(LOCATION) && location.hasForeground()) run(LOCATION) { st ->
            // Re-arm updates (OEMs sometimes drop them) and summarise the last 3 days.
            location.start(app.lyfra.service.LocationReceiver::class.java)
            location.summarise(now) to st?.cursor
        }
        if (prefs.collectorEnabled(LOCATION) && location.hasForeground() && !location.hasPrecise()) {
            db.misc().state(LOCATION)?.let { s ->
                db.misc().upsertState(s.copy(lastError = "Only approximate location is allowed; turn on Precise location for Lyfra to learn home, office and gym"))
            }
        }
        run(SIGNALS) { st -> signals.rollUp(now) to st?.cursor }
        if (prefs.collectorEnabled(CALLS) && granted(Manifest.permission.READ_CALL_LOG)) run(CALLS) { st ->
            calls.sync(now, if (st?.cursor == "v2") 2 else 90) to "v2" // v2: rejected/blocked split → re-read 90 days once
        }
        // One-time: drop "payments" that were really bill reminders, and card bills paid via CRED counted as spend.
        if (prefs.raw.getInt(K_REMINDER_FIX, 0) < 3) {
            runCatching { removeReminderTxns() }.onFailure { Log.w(TAG, "reminder cleanup failed", it) }
            prefs.raw.edit().putInt(K_REMINDER_FIX, 3).putBoolean(K_FULL_SYNC, true).apply()
        }
        if (prefs.collectorEnabled(SMS) && granted(Manifest.permission.READ_SMS)) {
            if (prefs.raw.getInt(K_PARSER, 1) < SMS_PARSER_VERSION) {
                db.txns().resetSmsForReparse()
                resetSmsBackfill()
                prefs.raw.edit().putInt(K_PARSER, SMS_PARSER_VERSION).putBoolean(K_FULL_SYNC, true).apply()
                Log.i(TAG, "SMS parser v$SMS_PARSER_VERSION: re-reading inbox")
            }
            val st = db.misc().state(SMS)
            // First run: 6-month backfill. Afterwards an hourly catch-up of the last 2 days: new SMS are
            // handled live by SmsReceiver, this is the safety net if Android killed the receiver.
            // After an update that reads payees better, one 30-day pass names the payments saved as "Unknown".
            val reread = prefs.raw.getInt("sms_reread_v", 0) < 1
            val days = if (st?.backfillDone != true) SMS_BACKFILL_DAYS else if (reread) 30L else 2L
            run(SMS) { _ -> sms.backfill(now - days * 24 * 3_600_000L).also { txnRecorder.canonicaliseMerchants(); txnRecorder.applyLabels() } to null }
            if (reread) prefs.raw.edit().putInt("sms_reread_v", 1).apply()
        }
        if (prefs.collectorEnabled(HEALTH) && HealthCollector.isAvailable(context)) {
            if (prefs.raw.getInt(K_HEALTH_V, 1) < HEALTH_VERSION) {
                // Aggregation changed (Fitbit-first steps): drop the changes token to re-read 90 days once.
                db.misc().state(HEALTH)?.let { db.misc().upsertState(it.copy(cursor = null)) }
                prefs.raw.edit().putInt(K_HEALTH_V, HEALTH_VERSION).putBoolean(K_FULL_SYNC, true).apply()
            }
            // Every run: reading Health Connect is local and cheap (the changes API returns only what's new).
            run(HEALTH) { s ->
                val r = health.sync(now, s?.cursor)
                Log.i(TAG, "Health: ${r.note}, ${r.rows} rows")
                r.rows to r.token
            }
        }
        // Bank SMS read above may have paid a bill that an app reminded about.
        runCatching { app.lyfra.notes.NotifActions.reconcileBills(context, db, null, now) }.onFailure { Log.w(TAG, "Bill check failed", it) }
    }

    suspend fun runCalendarOnly() = lock.withLock {
        if (prefs.collectionPaused || !prefs.collectorEnabled(CALENDAR) || !granted(Manifest.permission.READ_CALENDAR)) return@withLock
        run(CALENDAR) { st -> calendar.sync(System.currentTimeMillis()) to st?.cursor }
    }

    /** Re-run the SMS backfill (e.g. right after the permission is granted). */
    suspend fun resetSmsBackfill() {
        val st = db.misc().state(SMS) ?: return
        db.misc().upsertState(st.copy(backfillDone = false))
    }

    private suspend fun run(name: String, block: suspend (CollectorStateEntity?) -> Pair<Int, String?>) {
        val prev = db.misc().state(name)
        val start = System.currentTimeMillis()
        try {
            val (rows, cursor) = selfCost.trackJob("collect:$name") { block(prev) }
            db.misc().upsertState(
                CollectorStateEntity(name, start, System.currentTimeMillis(), null, rows, cursor, backfillDone = true),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // stopped by WorkManager, not a collector error; resumes next run
        } catch (e: Exception) {
            Log.w(TAG, "Collector $name failed", e)
            db.misc().upsertState(
                CollectorStateEntity(
                    name, start, prev?.lastSuccess, "${e.javaClass.simpleName}: ${e.message}".take(300),
                    0, prev?.cursor, prev?.backfillDone ?: false,
                ),
            )
        }
    }

    private fun isCharging(): Boolean =
        context.getSystemService(BatteryManager::class.java)?.isCharging ?: false

    private fun isUnmetered(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false

    /** Notification-made debits whose notification (±2 min, same app) reads like a reminder. */
    private suspend fun removeReminderTxns() {
        val txns = db.txns().fromNotifications().filter { it.direction == "DEBIT" }
        if (txns.isEmpty()) return
        val events = db.notifications().between(txns.minOf { it.ts } - 120_000L, txns.maxOf { it.ts } + 120_000L)
        for (t in txns) {
            val pkg = t.sourceRef.removePrefix("notif:").substringBeforeLast(':')
            val e = events.filter { it.pkg == pkg && kotlin.math.abs(it.ts - t.ts) <= 120_000L }.minByOrNull { kotlin.math.abs(it.ts - t.ts) }
            val text = e?.let { "${it.title.orEmpty()}. ${it.text.orEmpty()}" }?.takeIf { e.title != null || e.text != null }
            val np = app.lyfra.collectors.notifications.NotificationParsers
            val payApp = app.lyfra.collectors.notifications.NotificationRegistry.known[pkg]?.kind ==
                app.lyfra.collectors.notifications.Kind.PAYMENT
            // Text kept: re-judge it. Text not kept: a payment-app debit to "Unknown" with no bank SMS of the same amount nearby wasn't real.
            val smsTwin = db.txns().between(t.ts - 20 * 60_000L, t.ts + 20 * 60_000L).any { it.source == "sms" && kotlin.math.abs(it.amountPaise - t.amountPaise) <= 100 }
            val reminder = (text != null && (np.isReminder(text) || (payApp && !np.isPaymentOut(text)))) ||
                (text == null && payApp && t.merchantNorm == "Unknown" && !smsTwin)
            if (reminder) { db.txns().deleteById(t.id); Log.i(TAG, "Removed a bill reminder counted as spend (${t.localDate})"); continue }
            // Card-bill payments made through CRED / a payment app were stored as purchases before:
            // a bank SMS for the same payment → drop the copy; otherwise keep it as a card-bill payment (not spend).
            val cardBill = pkg == app.lyfra.collectors.sms.TxnRecorder.CRED || Regex("\\bcard\\b|credit ?card|card ?bill", RegexOption.IGNORE_CASE).containsMatchIn(t.merchantRaw.orEmpty())
            if (cardBill && payApp) {
                if (smsTwin) db.txns().deleteById(t.id) else db.txns().setCategory(t.id, app.lyfra.collectors.sms.Merchants.Category.CARD_BILL, "SELF")
                Log.i(TAG, "Card-bill payment from $pkg no longer counted as spend (${t.localDate})")
            }
        }
    }

    companion object {
        const val TAG = "Lyfra/Collect"
        const val USAGE = "usage"
        const val CALENDAR = "calendar"
        const val CALLS = "calls"
        const val SMS = "sms"
        const val HEALTH = "health"
        const val NOTIFICATIONS = "notifications"
        const val LOCATION = "location"
        const val SIGNALS = "phone_signals"
        const val SMS_BACKFILL_DAYS = 180L
        /** Bump whenever BankSmsParser/Merchants change, to re-parse the inbox once. */
        const val SMS_PARSER_VERSION = 7
        private const val K_REMINDER_FIX = "reminder_fix_version"
        const val HEALTH_VERSION = 7
        const val UPLOAD_VERSION = 3
        private const val K_UPLOAD_V = "upload_version"
        /** Set after any history re-read: the next relay sync must send everything, not a recent window. */
        const val K_FULL_SYNC = "relay_full_sync_pending"
        const val USAGE_VERSION = 3
        private const val K_USAGE_V = "usage_version"
        private const val K_HEALTH_V = "health_version"
        private const val K_PARSER = "sms_parser_version"
    }
}
