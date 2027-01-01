package app.lyfra.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import app.lyfra.collectors.sms.SmsCollector
import app.lyfra.core.data.AppPrefs
import app.lyfra.work.CollectorRunner
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Collector 3, live path: parse new bank SMS as they arrive. Only parsed transactions are stored. */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {
    @Inject lateinit var sms: SmsCollector
    @Inject lateinit var prefs: AppPrefs

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (prefs.collectionPaused || !prefs.collectorEnabled(CollectorRunner.SMS)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val byAddress = parts.groupBy { it.originatingAddress }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                for ((addr, msgs) in byAddress) {
                    sms.onMessage(addr, msgs.joinToString("") { it.messageBody.orEmpty() }, msgs.first().timestampMillis)
                }
            } catch (e: Exception) {
                Log.w("Lyfra/SMS", "Failed to parse SMS", e)
            } finally {
                pending.finish()
            }
        }
    }
}
