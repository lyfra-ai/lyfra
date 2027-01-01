package app.lyfra.service

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import app.lyfra.collectors.battery.BatteryHealthReader
import app.lyfra.collectors.battery.BatteryReader
import app.lyfra.collectors.battery.BatterySampler
import app.lyfra.collectors.battery.DeviceStateReader
import app.lyfra.collectors.battery.forecast.BatteryForecaster
import app.lyfra.collectors.battery.forecast.ForecastEngine
import app.lyfra.collectors.battery.forecast.ForecastText
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.core.model.PlugType
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The one foreground service (spec 8). It does no polling: it only keeps runtime receivers
 * registered. Broadcasts are delivered on a background HandlerThread, DB writes on Dispatchers.IO.
 * In M2 the NotificationListenerService will keep the process warm as well.
 */
@AndroidEntryPoint
class CollectorService : Service() {
    @Inject lateinit var reader: BatteryReader
    @Inject lateinit var device: DeviceStateReader
    @Inject lateinit var repo: BatteryRepository
    @Inject lateinit var selfCost: SelfCostTracker
    @Inject lateinit var health: BatteryHealthReader
    @Inject lateinit var prefs: AppPrefs
    @Inject lateinit var engine: ForecastEngine
    @Inject lateinit var runner: app.lyfra.work.CollectorRunner
    @Inject lateinit var db: app.lyfra.core.data.LyfraDatabase
    @Inject lateinit var live: app.lyfra.sync.LiveLink
    @Inject lateinit var dashboard: app.lyfra.dashboard.DashboardServer
    @Inject lateinit var relaySync: app.lyfra.sync.RelaySync
    /** Reconnect Claude's live link whenever a network comes up. */
    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) { live.ensure() }
    }
    @Inject lateinit var rules: app.lyfra.rules.RulesEngine
    @Inject lateinit var location: app.lyfra.collectors.location.LocationCollector
    @Inject lateinit var signals: app.lyfra.work.PhoneSignals

    /** Bedtime / Do Not Disturb switches: another bedtime signal. */
    private val dndReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            val on = nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL
            scope.launch { runCatching { signals.event(if (on) "dnd_on" else "dnd_off") } }
        }
    }

    /** Car Bluetooth connect/disconnect → drive start/end. */
    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (prefs.collectionPaused || !prefs.collectorEnabled("location")) return
            @Suppress("DEPRECATION")
            val dev = intent.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
            val connected = intent.action == android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED
            scope.launch { runCatching { location.onBluetooth(dev, connected) } }
            val cls = try { dev?.bluetoothClass?.deviceClass } catch (_: SecurityException) { null }
            if (app.lyfra.work.PhoneSignals.isHeadphones(cls)) {
                scope.launch { runCatching { signals.event(if (connected) "headphones_on" else "headphones_off") } }
            }
        }
    }
    private var btRegistered = false
    private var lastScreenRules = 0L

    /** Calendar changes arrive in bursts (sync); wait a minute, then re-read once. */
    private var calendarObserver: android.database.ContentObserver? = null
    private val calendarSync = Runnable { scope.launch { runCatching { runner.runCalendarOnly() } } }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var thread: HandlerThread
    private lateinit var sampler: BatterySampler
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> sampler.onBatteryChanged(intent)
                // Plug changes also arrive via BATTERY_CHANGED; re-read the sticky intent so the
                // sampler's de-duplication keeps it to one row.
                Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED ->
                    reader.stickyIntent()?.let { sampler.onBatteryChanged(it) }
                Intent.ACTION_SCREEN_ON -> {
                    sampler.onDeviceEvent("screen_on")
                    live.ensure() // you're using the phone: make sure Claude can reach it
                    app.lyfra.winddown.WindDown.startWatching(this@CollectorService, scope)
                    app.lyfra.automation.Automations.post(this@CollectorService, app.lyfra.automation.Automations.Event.ScreenOn)
                    // Morning briefing on first pickup, wind-down late at night. At most every 5 min.
                    val now = System.currentTimeMillis()
                    if (now - lastScreenRules > 5 * 60_000L && !prefs.collectionPaused) {
                        lastScreenRules = now
                        scope.launch { runCatching { rules.run(app.lyfra.rules.Trigger.SCREEN_ON) } }
                    }
                }
                Intent.ACTION_SCREEN_OFF -> { sampler.onDeviceEvent("screen_off"); app.lyfra.winddown.WindDown.stopWatching() }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> sampler.onDeviceEvent("power_save")
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> sampler.onDeviceEvent("idle")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground("Collecting your day")
        selfCost.countWakeup()
        prefs.lastServiceStart = System.currentTimeMillis()
        sampler = BatterySampler(reader, device, repo, selfCost, health, prefs, scope, ::onSample)
        thread = HandlerThread("lyfra-collect").also { it.start() }
        if (prefs.batteryCollectorEnabled) registerReceivers()
        registerCalendarObserver()
        if (getSystemService(PowerManager::class.java).isInteractive) app.lyfra.winddown.WindDown.startWatching(this, scope)
        if (prefs.collectorEnabled("location")) location.start(LocationReceiver::class.java)
        runCatching {
            ContextCompat.registerReceiver(this, btReceiver, IntentFilter().apply {
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }, null, Handler(thread.looper), ContextCompat.RECEIVER_NOT_EXPORTED)
            btRegistered = true
            ContextCompat.registerReceiver(this, dndReceiver, IntentFilter(android.app.NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED),
                null, Handler(thread.looper), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        live.ensure()
        dashboard.ensure() // TV dashboard on home Wi-Fi, if turned on
        scope.launch { runCatching { relaySync.seedMirrorClaudeTables() } } // the AI's copy has your food, water, tasks even before the live link connects
        app.lyfra.sync.LiveWatchdog.schedule(this)
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback) }
        _running.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        if (registered) unregisterReceiver(receiver)
        calendarObserver?.let { contentResolver.unregisterContentObserver(it) }
        if (btRegistered) runCatching { unregisterReceiver(btReceiver); unregisterReceiver(dndReceiver) }
        registered = false
        thread.quitSafely()
        scope.launch { runCatching { selfCost.flush() } }.invokeOnCompletion { scope.cancel() }
        super.onDestroy()
    }

    private fun registerCalendarObserver() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_CALENDAR) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val handler = Handler(thread.looper)
        val obs = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(calendarSync)
                handler.postDelayed(calendarSync, 60_000L)
            }
        }
        contentResolver.registerContentObserver(android.provider.CalendarContract.CONTENT_URI, true, obs)
        calendarObserver = obs
    }

    private fun registerReceivers() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        // System broadcasts only; NOT_EXPORTED is fine and required on Android 14+.
        ContextCompat.registerReceiver(
            this, receiver, filter, null, Handler(thread.looper), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
    }

    private suspend fun onSample(sample: BatterySampleEntity) {
        if (sample.reason !in setOf("level", "plug", "start")) return
        app.lyfra.automation.Automations.post(this, app.lyfra.automation.Automations.Event.Battery(sample.level, sample.plugged != "NONE"))
        // The notification is about the user's day, not the phone.
        val text = daySummary() ?: "Collecting your day"
        getSystemService(NotificationManager::class.java)
            .notify(Notifications.ID_STATUS, Notifications.status(this, text))
    }

    /** Steps, spend and screen time so far today, for the status notification. Cheap indexed queries. */
    private suspend fun daySummary(): String? = try {
        val now = System.currentTimeMillis()
        val start = LyfraTime.dayStart(now)
        val date = LyfraTime.localDate(now)
        val parts = mutableListOf<String>()
        // The night is all of its sessions (a band can split one), the same total the widget and the Today page show.
        db.health().sleepFrom(date).filter { it.localDate == date }.sumOf { it.durationMin }.takeIf { it > 0 }?.let { parts += "😴" + LyfraTime.hm(it * 60L) }
        db.health().dailyFor(date)?.steps?.let { parts += "👣" + if (it >= 1000) "%.1fk".format(it / 1000f) else "$it" }
        val spent = db.txns().spentNow(start, start + 86_400_000L)
        if (spent > 0) parts += "₹" + "%,d".format(spent / 100)
        val screen = db.usage().totalSecondsNow(start, start + 86_400_000L)
        if (screen > 0) parts += "📱" + LyfraTime.hm(screen)
        parts.joinToString(" · ").ifEmpty { null }
    } catch (e: Exception) { null }

    private fun goForeground(text: String) {
        val n = Notifications.status(this, text)
        // Android 12+ can refuse this when it restarts the service in the background: stop quietly then,
        // and the hourly job or the next app open starts it again.
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(Notifications.ID_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(Notifications.ID_STATUS, n)
            }
        } catch (e: Exception) {
            android.util.Log.w("CollectorService", "Couldn't go foreground: ${e.message}"); stopSelf()
        }
    }

    companion object {
        private const val ACTION_STOP = "app.lyfra.STOP"
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        /** Safe to call from anywhere; failures (background-start limits) are logged, not thrown. */
        fun start(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, Intent(context, CollectorService::class.java))
            true
        } catch (e: Exception) {
            Log.w("Lyfra/Service", "Could not start collector service", e)
            false
        }

        fun stop(context: Context) {
            if (_running.value) {
                context.startService(Intent(context, CollectorService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}
