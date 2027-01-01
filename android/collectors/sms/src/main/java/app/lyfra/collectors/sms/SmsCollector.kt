package app.lyfra.collectors.sms

import android.content.Context
import android.provider.Telephony
import android.util.Log

/**
 * Reads the SMS inbox (backfill) and handles new messages. Only parsed transactions are stored;
 * the SMS text itself never is. OTPs, promos and reminders are dropped by [BankSmsParser].
 */
class SmsCollector(private val context: Context, private val recorder: TxnRecorder) {

    /** Bank alerts come from short-code senders like "VM-HDFCBK" / "AD-HDFCBK-S", never phone numbers. */
    /**
     * Bank alerts come from DLT headers like "AD-HDFCBK-S" (-S service, -T transactional),
     * never phone numbers. "-P" headers are promotional by regulation, so they're skipped.
     */
    private fun looksLikeBankSender(address: String?): Boolean {
        val a = address?.trim() ?: return true
        if (Regex("^\\+?\\d{10,13}$").matches(a.replace(" ", ""))) return false
        if (Regex("-P$", RegexOption.IGNORE_CASE).containsMatchIn(a)) return false
        return true
    }

    suspend fun onMessage(address: String?, body: String, ts: Long): Boolean {
        if (!looksLikeBankSender(address)) return false
        val parsed = BankSmsParser.parse(body) ?: return false
        // A late alert ("…on 05-12-26", arriving today) counts on the day it happened, not the day it arrived.
        val at = BankSmsParser.happenedAt(body, ts, app.lyfra.core.model.LyfraTime.ZONE)
        return recorder.record(parsed, ts, "sms", body, sourceKey = "${ts / 60_000}|$body", happenedAt = at) != null
    }

    /** @return number of transactions stored. Idempotent: re-running skips rows already stored. */
    suspend fun backfill(sinceMs: Long): Int {
        var stored = 0
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI, projection,
                "${Telephony.Sms.DATE} >= ?", arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} ASC",
            )?.use { c ->
                val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                while (c.moveToNext()) {
                    val body = c.getString(iBody) ?: continue
                    if (onMessage(c.getString(iAddr), body, c.getLong(iDate))) stored++
                }
            }
        } catch (e: SecurityException) {
            Log.w("Lyfra/SMS", "READ_SMS not granted", e)
        }
        return stored
    }
}
