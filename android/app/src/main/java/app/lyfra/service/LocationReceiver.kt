package app.lyfra.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.lyfra.collectors.location.LocationCollector
import app.lyfra.core.data.AppPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Batched location fixes from the fused provider (every ~30 min). */
@AndroidEntryPoint
class LocationReceiver : BroadcastReceiver() {
    @Inject lateinit var location: LocationCollector
    @Inject lateinit var prefs: AppPrefs

    override fun onReceive(context: Context, intent: Intent) {
        if (prefs.collectionPaused || !prefs.collectorEnabled("location")) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                location.onResult(intent)
                // Arriving at or leaving a place can trigger automations.
                runCatching { app.lyfra.automation.Automations.placeNow(context)?.let { app.lyfra.automation.Automations.handle(context.applicationContext, app.lyfra.automation.Automations.Event.Place(it)) } }
            } finally { pending.finish() }
        }
    }
}
