package app.lyfra.ui.settings

import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.map
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import app.lyfra.collectors.battery.DeviceStateReader
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.SelfCostRepository
import app.lyfra.core.model.LyfraTime
import app.lyfra.service.CollectorService
import app.lyfra.ui.components.KeyValue
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.theme.StatusColors
import app.lyfra.util.OemAutostart
import app.lyfra.util.Permissions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult

@HiltViewModel
class SettingsViewModel @Inject constructor(
    val prefs: AppPrefs,
    val device: DeviceStateReader,
    batteryRepo: BatteryRepository,
    selfCostRepo: SelfCostRepository,
    private val db: app.lyfra.core.data.LyfraDatabase,
    val notifRecorder: app.lyfra.collectors.notifications.NotificationRecorder,
    val relay: app.lyfra.sync.RelaySync,
    val live: app.lyfra.sync.LiveLink,
    val dashboard: app.lyfra.dashboard.DashboardServer,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appCtx: android.content.Context,
) : ViewModel() {
    /** Most-used apps this week, for picking wind-down apps (package, name). */
    val topApps = db.usage().observeTopApps(System.currentTimeMillis() - 7 * 86_400_000L, System.currentTimeMillis() + 3_600_000L, 30).map { l ->
        val names = app.lyfra.util.AppLabels(appCtx)
        l.filter { it.pkg !in app.lyfra.util.AppLabels.HIDDEN }.take(14).map { it.pkg to names.label(it.pkg) }
    }
    val relayMsg = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val goals = db.plans().observeGoals()
    val labels = db.plans().observeLabels()
    val reminders = db.plans().observeReminders()
    fun cancelReminder(ctx: android.content.Context, r: app.lyfra.core.data.entity.ReminderEntity) = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
        val off = r.copy(active = false, updatedAt = System.currentTimeMillis())
        db.plans().upsertReminder(off)
        app.lyfra.reminders.Reminders.schedule(ctx, off)
    }
    fun saveGoal(metric: String, category: String?, target: Double?) = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
        val id = metric + (category?.let { ":$it" } ?: "")
        db.plans().upsertGoals(listOf(app.lyfra.core.data.entity.GoalEntity(
            id, metric, category, target ?: db.plans().goal(id)?.target ?: 0.0, target != null, System.currentTimeMillis(), "phone")))
    }
    fun wipeRelay() {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            relayMsg.value = runCatching { relay.wipeRelay() }.getOrElse { "Wipe failed: ${it.message}" }
        }
    }
    val latest = batteryRepo.observeLatest()
    val sampleCount = batteryRepo.observeSampleCount()
    val selfCost = selfCostRepo.observeRecent(1)
    val states = db.misc().observeStates()
    val notifApps = db.notifications().observeCountsSince(System.currentTimeMillis() - 30L * 24 * 3_600_000)
    val notifToday = db.notifications().observeCountFrom(
        java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )
    val notifLatest = db.notifications().observeLatestTs()
}

@Composable
fun SettingsScreen(
    padding: PaddingValues, rerunOnboarding: () -> Unit, openDebug: () -> Unit, openBattery: () -> Unit,
    openHelp: () -> Unit = {}, openFeedback: () -> Unit = {},
    vm: SettingsViewModel = hiltViewModel(),
) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val running by CollectorService.running.collectAsStateWithLifecycle()
    val latest by vm.latest.collectAsStateWithLifecycle(null)
    val count by vm.sampleCount.collectAsStateWithLifecycle(0)
    val cost by vm.selfCost.collectAsStateWithLifecycle(emptyList())
    var paused by remember { mutableStateOf(vm.prefs.collectionPaused) }
    var batteryOn by remember { mutableStateOf(vm.prefs.batteryCollectorEnabled) }

    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val states by vm.states.collectAsStateWithLifecycle(emptyList())
        val notifApps by vm.notifApps.collectAsStateWithLifecycle(emptyList())
        val notifToday by vm.notifToday.collectAsStateWithLifecycle(0)
        val notifLatest by vm.notifLatest.collectAsStateWithLifecycle(null)
        var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        fun toggle(k: String) { open = if (open == k) null else k }

        // ---------- Header: version, update state, help ----------
        SettingsHeader(openHelp, openFeedback)

        Group("claude", app.lyfra.ui.theme.Grad.hero, "🤖", "Your AI", "Connection, coach tone, automations", open == "claude", { toggle("claude") }) {
            ClaudeConnection(vm)
            CoachToneSection()
            AutomationsSection()
        }
        Group("data", app.lyfra.ui.theme.Grad.day, "🔐", "Data & privacy", "What's collected, per-app notification storage, permissions, backup", open == "data", { toggle("data") }) {
            SectionCard("Collection") {
                SwitchRow("Pause all collection", paused) {
                    paused = it; vm.prefs.collectionPaused = it
                    if (it) CollectorService.stop(ctx) else CollectorService.start(ctx)
                }
                SwitchRow("Battery collector", batteryOn) {
                    batteryOn = it; vm.prefs.batteryCollectorEnabled = it
                    CollectorService.stop(ctx)
                    if (!paused) CollectorService.start(ctx)
                }
            }

            SectionCard("Data sources") {
                val byName = states.associateBy { it.collector }
                listOf(
                    Triple(app.lyfra.work.CollectorRunner.NOTIFICATIONS, "Notifications", Permissions.notificationListenerEnabled(ctx)),
                    Triple(app.lyfra.work.CollectorRunner.SMS, "Bank & UPI SMS", Permissions.granted(ctx, android.Manifest.permission.READ_SMS)),
                    Triple(app.lyfra.work.CollectorRunner.USAGE, "Screen time", vm.device.hasUsageAccess()),
                    Triple(app.lyfra.work.CollectorRunner.CALENDAR, "Calendar", Permissions.granted(ctx, android.Manifest.permission.READ_CALENDAR)),
                    Triple(app.lyfra.work.CollectorRunner.HEALTH, "Health Connect", app.lyfra.collectors.health.HealthCollector.isAvailable(ctx)),
                    Triple(app.lyfra.work.CollectorRunner.CALLS, "Calls", Permissions.granted(ctx, android.Manifest.permission.READ_CALL_LOG)),
                    Triple(app.lyfra.work.CollectorRunner.LOCATION, "Location & drives", Permissions.granted(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION)),
                ).forEach { (key, label, permOk) ->
                    var on by remember(key) { mutableStateOf(vm.prefs.collectorEnabled(key)) }
                    SwitchRow(label, on) { on = it; vm.prefs.setCollectorEnabled(key, it) }
                    val st = byName[key]
                    // Notifications arrive live (no scheduled run), so show what was actually captured.
                    if (key == app.lyfra.work.CollectorRunner.NOTIFICATIONS) {
                        Muted(
                            (if (!permOk) "Access not granted · " else "") +
                                (notifLatest?.let { "live · last ${LyfraTime.clockRelative(it, System.currentTimeMillis())}, $notifToday today" } ?: "live · none captured yet"),
                        )
                        return@forEach
                    }
                    Muted(
                        (if (!permOk) "Permission not granted · " else "") +
                            (st?.lastSuccess?.let { "last ok ${LyfraTime.clockRelative(it, System.currentTimeMillis())}, ${st.rowsLastRun} rows" } ?: "not run yet") +
                            (st?.lastError?.let { " · error: $it" } ?: ""),
                    )
                }
                OutlinedButton(onClick = { app.lyfra.work.WorkScheduler.syncNow(ctx) }) { Text("Sync now") }
            }

            SectionCard("Notification privacy, per app") {
                Muted("What is stored for each app. Parsing (orders, payments) still works with less stored.")
                val known = app.lyfra.collectors.notifications.NotificationRegistry.known.keys
                val pkgs = (notifApps.map { it.pkg } + known.filter { k -> notifApps.none { it.pkg == k } }).distinct()
                val labels = notifApps.associate { it.pkg to (it.label ?: it.pkg) }
                pkgs.take(40).forEach { pkg ->
                    var policy by remember(pkg) { mutableStateOf(vm.notifRecorder.policyFor(pkg)) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            labels[pkg] ?: app.lyfra.collectors.notifications.NotificationRegistry.known[pkg]?.name ?: pkg,
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        )
                        PickMenu(policy, app.lyfra.collectors.notifications.Policy.entries.toList(), { it.label }) {
                            policy = it; vm.notifRecorder.setPolicy(pkg, it)
                        }
                    }
                }
                Muted("Tap a setting to choose: Title + text, first line, title only, count only, or ignore.")
            }

            SectionCard("Location for your AI") {
                var shareNow by remember { mutableStateOf(app.lyfra.collectors.location.NamedPlaces.shareExactOnRequest(ctx)) }
                SwitchRow("Tell my AI where I am when it asks", shareNow) { shareNow = it; app.lyfra.collectors.location.NamedPlaces.setShareExactOnRequest(ctx, it) }
                Muted("Off: your AI only sees place labels (home, office, gym, about 12 km NE of home). On: when it asks, the phone takes a fresh fix and sends the coordinates and street name, so it can give directions. The street name comes from Android's geocoder (Google).")
            }

            SectionCard("Crash reports") {
                var crashMode by remember { mutableStateOf(app.lyfra.util.CrashLog.mode(ctx)) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("If Lyfra crashes", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    PickMenu(crashMode, app.lyfra.util.CrashLog.Mode.entries.toList(), { it.label }) {
                        crashMode = it; app.lyfra.util.CrashLog.setMode(ctx, it)
                    }
                }
                Muted("A report has only the error type and where in Lyfra's code it happened, plus app version and phone model. No analytics, no trackers.")
            }

            TvDashboardSection(vm)
            NotifActionsSection()
            key(tick) { PermissionsDashboard(ctx, vm.device) }
            BackupSection(vm)
        }
        Group("nudges", app.lyfra.ui.theme.Grad.water, "🔔", "Reminders & nudges", "Reminders, goals, mood check-in, wind-down, keep in touch", open == "nudges", { toggle("nudges") }) {
            run {
                val rem by vm.reminders.collectAsStateWithLifecycle(emptyList())
                SectionCard("Reminders", accent = app.lyfra.ui.theme.Grad.water) {
                    if (rem.isEmpty()) Muted("None yet. Ask your AI, e.g. \"remind me to drink water every 90 minutes from 9 to 9\".")
                    rem.forEach { r ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.title)
                                Muted((r.everyMin?.let { "every $it min, ${r.time}–${r.endTime ?: "22:00"}" } ?: r.time) + " · " + (r.date ?: r.days ?: "daily") +
                                    (r.skipIf?.let { " · skips if ${it.replace('_', ' ')}" } ?: ""))
                            }
                            TextButton(onClick = { vm.cancelReminder(ctx, r) }) { Text("Cancel") }
                        }
                    }
                }
            }

            GoalsSection(vm)
            SectionCard("Check-in & weather", accent = app.lyfra.ui.theme.Grad.food) {
                var moodOn by remember { mutableStateOf(app.lyfra.nudge.MoodCheckIn.enabled(vm.prefs)) }
                SwitchRow("Evening mood check-in (21:00)", moodOn) { moodOn = it; vm.prefs.raw.edit().putBoolean("mood_checkin", it).apply() }
                Muted("Weather comes from Open-Meteo using your area rounded to about 10 km; exact location never leaves the phone.")
            }

            WindDownSection(vm)
            KeepInTouchSection()
        }
        Group("health", app.lyfra.ui.theme.Grad.food, "🍽", "Health & food", "Health Connect writing, scale screenshots", open == "health", { toggle("health") }) {
            SectionCard("Food & water", accent = app.lyfra.ui.theme.Grad.food) {
                Muted("Meals and water you log through your AI are also written to Health Connect, so Fitbit and Google Health see them.")
                val req = app.lyfra.util.rememberHealthConnectRequest { app.lyfra.sync.RelaySync.pullNow(ctx) }
                OutlinedButton(onClick = req) { Text("Allow writing food & water to Health Connect") }
            }

            ScaleShotsSection()
        }
        Group("you", app.lyfra.ui.theme.Grad.heart, "👤", "You", "Your name", open == "you", { toggle("you") }) {
            SectionCard("You") {
                var name by remember { mutableStateOf(vm.prefs.ownerName ?: "") }
                androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Muted("Full name, including any middle name. Stays on this phone: used to spot transfers between your own accounts, and replaced with \"[you]\" in everything uploaded, so the cloud copy doesn't say whose data it is.")
                OutlinedButton(onClick = {
                    vm.prefs.ownerName = name
                    vm.prefs.raw.edit().putInt("sms_parser_version", 1).apply() // re-read SMS with the new rule
                    app.lyfra.work.WorkScheduler.syncNow(ctx)
                }) { Text("Save") }
            }

        }
        Group("app", app.lyfra.ui.theme.Grad.phone, "⚙️", "App", "Version & updates, battery collector, setup, debug", open == "app", { toggle("app") }) {
            SectionCard("App version", accent = app.lyfra.ui.theme.Grad.day) {
                val info = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }
                var status by remember { mutableStateOf(app.lyfra.update.Updater.lastStatus(ctx)) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Muted("Version ${info.versionName} (build ${info.longVersionCode}). New builds arrive by themselves from your relay.")
                OutlinedButton(onClick = {
                    status = "Checking…"
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        status = runCatching { app.lyfra.update.Updater.check(ctx, vm.relay, manual = true) }.getOrElse { "Couldn't check: ${it.message}" }
                    }
                }) { Text("Check for updates") }
                status?.let { Muted(it) }
            }

            SectionCard("Battery collector") {
                Text("Battery & device state", style = MaterialTheme.typography.titleSmall)
                KeyValue("Status", if (running && batteryOn && !paused) "running" else "stopped",
                    if (running && batteryOn && !paused) StatusColors.good else StatusColors.warn)
                KeyValue("Last sample", latest?.let { LyfraTime.clockRelative(it.ts, System.currentTimeMillis()) } ?: "—")
                KeyValue("Rows stored", "$count")
                KeyValue("Battery cost today (est.)", cost.firstOrNull()?.let { "%.2f%%".format(it.estBatteryPct) } ?: "—")

            }

            SectionCard("Setup") {
                NavRow("Run onboarding again", "The welcome and permission steps", onClick = rerunOnboarding)
                NavRow("Phone battery details", "Charge, drain and what used it", onClick = openBattery)
                NavRow("Debug screen", "Collector runs, sync and logs", onClick = openDebug)
            }
        }
        Muted("Lyfra ${app.lyfra.BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    }
}

@Composable
private fun key(k: Int, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun PermissionsDashboard(ctx: Context, device: DeviceStateReader) {
    SectionCard("Permissions") {
        PermRow("Notifications", Permissions.notificationsGranted(ctx), "Open") { Permissions.openNotificationSettings(ctx) }
        PermRow("Ignore battery optimisation", Permissions.batteryOptimizationIgnored(ctx), "Allow") {
            Permissions.requestIgnoreBatteryOptimizations(ctx)
        }
        PermRow("Usage access", device.hasUsageAccess(), "Open") { Permissions.openUsageAccess(ctx) }
        PermRow("Notification access", Permissions.notificationListenerEnabled(ctx), "Open") { Permissions.openNotificationListenerSettings(ctx) }
        PermRow("SMS", Permissions.granted(ctx, android.Manifest.permission.READ_SMS), "App info") { Permissions.openAppDetails(ctx) }
        PermRow("Calendar", Permissions.granted(ctx, android.Manifest.permission.READ_CALENDAR), "App info") { Permissions.openAppDetails(ctx) }
        PermRow("Call log", Permissions.granted(ctx, android.Manifest.permission.READ_CALL_LOG), "App info") { Permissions.openAppDetails(ctx) }
        PermRow("Location", Permissions.granted(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION), "App info") { Permissions.openAppDetails(ctx) }
        if (Build.VERSION.SDK_INT >= 29) PermRow("Location: all the time", Permissions.granted(ctx, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION), "App info") { Permissions.openAppDetails(ctx) }
        if (Build.VERSION.SDK_INT >= 31) PermRow("Nearby devices (drives, earbuds)", Permissions.granted(ctx, android.Manifest.permission.BLUETOOTH_CONNECT), "App info") { Permissions.openAppDetails(ctx) }
        if (Build.VERSION.SDK_INT >= 33) PermRow("Photos (counts only)", Permissions.granted(ctx, android.Manifest.permission.READ_MEDIA_IMAGES), "App info") { Permissions.openAppDetails(ctx) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Health Connect", Modifier.weight(1f))
            TextButton(onClick = { app.lyfra.util.openHealthConnect(ctx) }) { Text("Open") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("OEM autostart (${OemAutostart.manufacturer})", Modifier.weight(1f))
            TextButton(onClick = { OemAutostart.open(ctx) }) { Text("Open") }
        }
        Muted("Android can't report autostart status; check it once on the OEM screen.")
        if (Build.VERSION.SDK_INT >= 33) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Restricted settings (if a toggle is greyed out)", Modifier.weight(1f))
                TextButton(onClick = { Permissions.openAppDetails(ctx) }) { Text("App info") }
            }
        }
    }
}

@Composable
private fun PermRow(label: String, granted: Boolean, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(if (granted) "Granted" else "Not granted",
                color = if (granted) StatusColors.good else StatusColors.warn,
                style = MaterialTheme.typography.bodySmall)
        }
        if (!granted) TextButton(onClick = onClick) { Text(action) }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable { onChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ClaudeConnection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val relay = vm.relay
    var url by remember { mutableStateOf(relay.relayUrl ?: "") }
    var token by remember { mutableStateOf(relay.deviceToken ?: "") }
    var withText by remember { mutableStateOf(relay.uploadNotificationText) }
    // Bumped on Save & sync, so the connector link is rebuilt from the saved token (not the one in the field).
    var savedCount by remember { mutableStateOf(0) }
    var confirmWipe by remember { mutableStateOf(false) }
    val msg by vm.relayMsg.collectAsStateWithLifecycle()
    val liveState by vm.live.state.collectAsStateWithLifecycle()
    val lastQ by vm.live.lastQuery.collectAsStateWithLifecycle()
    var liveOn by remember { mutableStateOf(vm.live.enabled) }
    SectionCard("AI connection") {
        SwitchRow("Answer your AI live from this phone", liveOn) {
            liveOn = it; vm.live.enabled = it
            // Switching modes changes what the relay should hold: resend from scratch next sync.
            vm.prefs.raw.edit().putLong("sync_last_ok", 0).apply()
            app.lyfra.sync.RelaySync.syncNow(ctx)
        }
        Muted(
            if (liveOn) "Nothing is stored in the cloud. Your AI's questions are answered from this phone over a private live link, and what your AI saves (food, goals, notes, workouts) is written straight to this phone. If the phone is offline, your AI can't see your data."
            else "The phone uploads its data to your relay every hour; your AI reads it there. SMS text is never uploaded.",
        )
        if (liveOn) {
            val dot = when (liveState) {
                app.lyfra.sync.LiveLink.State.CONNECTED -> "● Connected"
                app.lyfra.sync.LiveLink.State.CONNECTING -> "○ Connecting…"
                app.lyfra.sync.LiveLink.State.RETRYING -> "○ Reconnecting"
                app.lyfra.sync.LiveLink.State.OFF -> if (relay.configured()) "○ Off" else "○ No relay set yet"
                app.lyfra.sync.LiveLink.State.REJECTED -> "○ The relay didn't accept this token: another phone connected to it first, or a DEVICE_TOKEN was set on it by hand. Use that token, or reset the relay (its README shows how). Lyfra tries again every 30 minutes."
                app.lyfra.sync.LiveLink.State.TAKEN -> "○ Another phone is using this connection"
                app.lyfra.sync.LiveLink.State.TRIAL_ENDED -> "○ " + app.lyfra.sync.Trial.ENDED
            }
            Muted(dot + (if (lastQ > 0) " · last question ${LyfraTime.clockRelative(lastQ, System.currentTimeMillis())}" else "") +
                vm.live.dropsToday.let { if (it > 0) " · $it reconnect${if (it > 1) "s" else ""} today" else "" })
            if (liveState == app.lyfra.sync.LiveLink.State.TAKEN) {
                Text("Your AI is talking to another install with this token (another phone, or an older copy of the app). If this is your main phone, take it over; the other one is disconnected.",
                    style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
                OutlinedButton(onClick = { vm.live.claim() }) { Text("Use this phone") }
            }
            // Battery optimisation lets Android pause the app in the background, which drops the live link.
            if (!app.lyfra.util.Permissions.batteryOptimizationIgnored(ctx)) {
                Text("Android may pause Lyfra in the background, so your AI sometimes finds the phone offline.",
                    style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
                OutlinedButton(onClick = { app.lyfra.util.Permissions.requestIgnoreBatteryOptimizations(ctx) }) { Text("Allow in background") }
            }
        }
        // Empty both = remove the relay. Anything else must be usable, or it is not saved (a typo here used to break the live link).
        fun save() {
            val clearing = url.isBlank() && token.isBlank()
            val problem = if (clearing) null else app.lyfra.sync.relayProblem(url, token)
            if (problem != null) { vm.relayMsg.value = problem; return }
            relay.relayUrl = url; relay.deviceToken = token
            url = relay.relayUrl ?: ""; token = relay.deviceToken ?: ""
            savedCount++ // the connector link below must show the key for what was just saved
            app.lyfra.sync.LiveLink.requestClaim(ctx); vm.live.claim()
            app.lyfra.sync.RelaySync.syncNow(ctx, full = relay.lastSync == 0L)
            vm.relayMsg.value = if (clearing) "Relay removed." else "Saved."
        }
        // Builds with a trial relay: offer it while no relay is saved, and show the days left while on it.
        if (!relay.configured()) app.lyfra.ui.components.TrialOffer {
            url = app.lyfra.sync.Trial.url; token = relay.generateToken()
            liveOn = true; vm.live.enabled = true // the trial relay only works live: it stores nothing
            save()
        }
        if (app.lyfra.sync.Trial.isTrial(relay.relayUrl)) app.lyfra.ui.components.TrialNote(relay.deviceToken, savedCount)
        androidx.compose.material3.OutlinedTextField(url, { url = it }, label = { Text("Relay address (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        // The token is a password for your relay: hidden unless you ask to see it (e.g. to copy it once).
        var showToken by remember { mutableStateOf(false) }
        androidx.compose.material3.OutlinedTextField(token, { token = it }, label = { Text("Device token") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (showToken) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
            trailingIcon = { androidx.compose.material3.TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Hide" else "Show") } })
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            // A new token is a new identity on the relay: warn when one is already saved and connected.
            var confirmNew by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { if (relay.deviceToken != null) confirmNew = true else { token = relay.generateToken(); showToken = true } }) { Text("Generate token") }
            if (confirmNew) androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmNew = false },
                title = { Text("Make a new token?") },
                text = { Text("Your AI is connected with the current token. A new one disconnects it: after Save & sync you'll need to add the new connector link (or key) to your AI again.") },
                confirmButton = { TextButton(onClick = { token = relay.generateToken(); showToken = true; confirmNew = false }) { Text("New token") } },
                dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Keep current") } },
            )
            OutlinedButton(onClick = { save() }) { Text("Save & sync") }
        }
        Text("Add to your AI", style = MaterialTheme.typography.titleSmall)
        app.lyfra.ui.components.ConnectClaude(remember(savedCount) { app.lyfra.util.Connector.url(ctx) })
        SwitchRow("Let your AI see notification text (only apps set to Title + text)", withText) { withText = it; relay.uploadNotificationText = it }
        Muted(
            (if (relay.lastSync > 0) "Last sync ${LyfraTime.clockRelative(relay.lastSync, System.currentTimeMillis())}. " else "Never synced. ") +
                (relay.lastResult ?: "") + (msg?.let { " · $it" } ?: ""),
        )
        if (!liveOn) TextButton(onClick = { confirmWipe = true }, enabled = relay.configured()) { Text("Wipe relay data") }
    }
    if (confirmWipe) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmWipe = false },
        title = { Text("Wipe relay?") },
        text = { Text("Deletes everything Lyfra uploaded to the relay. Data on this phone is kept. Your AI will see nothing until the next sync.") },
        confirmButton = { TextButton(onClick = { confirmWipe = false; vm.wipeRelay() }) { Text("Wipe") } },
        dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Cancel") } },
    )
}


@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun WindDownSection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    var c by remember { mutableStateOf(app.lyfra.winddown.WindDown.config(ctx)) }
    var canShow by remember { mutableStateOf(app.lyfra.winddown.WindDown.canShow(ctx)) }
    var status by remember { mutableStateOf(app.lyfra.winddown.WindDown.status(ctx)) }
    LifecycleResumeEffect(Unit) {
        canShow = app.lyfra.winddown.WindDown.canShow(ctx)
        // Permission just granted in system settings: start watching without waiting for the next screen-on.
        if (c.enabled) app.lyfra.winddown.WindDown.startWatching(ctx, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
        status = app.lyfra.winddown.WindDown.status(ctx)
        onPauseOrDispose { }
    }
    fun save(n: app.lyfra.winddown.WindDown.Config) {
        c = n; app.lyfra.winddown.WindDown.save(ctx, n)
        if (n.enabled) app.lyfra.winddown.WindDown.startWatching(ctx, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
        else app.lyfra.winddown.WindDown.stopWatching()
        status = app.lyfra.winddown.WindDown.status(ctx)
    }
    val top by vm.topApps.collectAsStateWithLifecycle(emptyList())
    SectionCard("Wind-down", accent = app.lyfra.ui.theme.Grad.sleep) {
        SwitchRow("Pause before chosen apps, and a bedtime reminder", c.enabled) { save(c.copy(enabled = it)) }
        Muted("Opening a chosen app during your wind-down hours, or once today's budget is used, shows a short breathing pause first. " +
            "Still in it during wind-down hours: a reminder with the time, the sleep you'd get now, and minutes used today. Nothing leaves the phone.")
        if (c.enabled) Text(status, style = MaterialTheme.typography.bodySmall,
            color = if (status.startsWith("Not working")) StatusColors.warn else MaterialTheme.colorScheme.onSurfaceVariant)
        if (c.enabled) {
            if (!canShow) {
                Text("Needs \"Display over other apps\" for Lyfra.", style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
                OutlinedButton(onClick = {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}")))
                }) { Text("Allow") }
            }
            Text("Apps", style = MaterialTheme.typography.titleSmall)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (top.map { it.first to it.second } + c.apps.filter { a -> top.none { it.first == a } }.map { it to it }).forEach { (pkg, name) ->
                    app.lyfra.ui.components.ChoicePill(name, pkg in c.apps) { save(c.copy(apps = if (pkg in c.apps) c.apps - pkg else c.apps + pkg)) }
                }
            }
            var start by remember { mutableStateOf(c.start) }; var end by remember { mutableStateOf(c.end) }
            var budget by remember { mutableStateOf(if (c.budgetMin > 0) "${c.budgetMin}" else "") }
            val hhmm = Regex("^\\d{1,2}:\\d{2}$")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(start, { start = it; if (hhmm.matches(it)) save(c.copy(start = it)) }, label = { Text("From") }, singleLine = true, modifier = Modifier.weight(1f))
                androidx.compose.material3.OutlinedTextField(end, { end = it; if (hhmm.matches(it)) save(c.copy(end = it)) }, label = { Text("Until") }, singleLine = true, modifier = Modifier.weight(1f))
                androidx.compose.material3.OutlinedTextField(budget, { v -> budget = v.filter(Char::isDigit).take(4); save(c.copy(budgetMin = budget.toIntOrNull() ?: 0)) },
                    label = { Text("Daily min") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Pause", style = MaterialTheme.typography.bodyMedium)
                listOf(5, 10, 20).forEach { s -> app.lyfra.ui.components.ChoicePill("$s s", c.pauseSec == s) { save(c.copy(pauseSec = s)) } }
            }
            SwitchRow("Ask \"why are you opening this?\"", c.askWhy) { save(c.copy(askWhy = it)) }
        }
    }
}

@Composable
private fun AutomationsSection() {
    val ctx = LocalContext.current
    val db = remember { dagger.hilt.android.EntryPointAccessors.fromApplication(ctx.applicationContext, app.lyfra.widget.WidgetEntryPoint::class.java).db() }
    val rules by db.plans().observeAutomations().collectAsStateWithLifecycle(emptyList())
    var dndOk by remember { mutableStateOf(app.lyfra.automation.Automations.dndAllowed(ctx)) }
    LifecycleResumeEffect(Unit) { dndOk = app.lyfra.automation.Automations.dndAllowed(ctx); onPauseOrDispose { } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    SectionCard("Automations", accent = app.lyfra.ui.theme.Grad.day) {
        Muted("Rules your AI sets for you (\"do not disturb in meetings\", \"nudge me at 6 pm if I'm under 5,000 steps\"). The phone runs them itself, instantly, even offline. Ask your AI to add or change one.")
        if (rules.any { r -> r.actionJson.contains("dnd_") } && !dndOk || rules.isEmpty() && !dndOk) {
            Text("Do-not-disturb rules need access to Do Not Disturb.", style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
            OutlinedButton(onClick = { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }) { Text("Allow") }
        }
        if (rules.isEmpty()) Muted("None yet.")
        rules.forEach { r ->
            val t = runCatching { org.json.JSONObject(r.triggerJson) }.getOrNull()
            val a = runCatching { org.json.JSONObject(r.actionJson) }.getOrNull()
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                SwitchRow(r.title, r.active) { on ->
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { db.plans().upsertAutomation(r.copy(active = on, updatedAt = System.currentTimeMillis())); app.lyfra.automation.Automations.changed(ctx) }
                }
                Muted(listOfNotNull(
                    t?.let { app.lyfra.automation.AutoText.trigger(it) }, a?.let { "→ " + app.lyfra.automation.AutoText.action(it) },
                    r.lastFired?.let { "last ran ${app.lyfra.core.model.LyfraTime.localDate(it)} ${app.lyfra.core.model.LyfraTime.clock(it)} (${r.fireCount}×)" },
                    r.lastNote,
                ).joinToString(" · "))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.lyfra.automation.Automations.test(ctx, r.id) } }) { Text("Try now") }
                    TextButton(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { db.plans().deleteAutomation(r.id); app.lyfra.automation.Automations.changed(ctx) } }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun KeepInTouchSection() {
    val ctx = LocalContext.current
    val db = remember { dagger.hilt.android.EntryPointAccessors.fromApplication(ctx.applicationContext, app.lyfra.widget.WidgetEntryPoint::class.java).db() }
    val kit = app.lyfra.util.KeepInTouch
    val people by db.plans().observeKeepInTouch().collectAsStateWithLifecycle(emptyList())
    var statuses by remember { mutableStateOf<List<app.lyfra.util.KeepInTouch.Status>>(emptyList()) }
    var suggestions by remember { mutableStateOf<List<Triple<String, String, Int>>>(emptyList()) }
    var canRead by remember { mutableStateOf(kit.canRead(ctx)) }
    var editing by remember { mutableStateOf<app.lyfra.util.KeepInTouch.Status?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LifecycleResumeEffect(Unit) { canRead = kit.canRead(ctx); onPauseOrDispose { } }
    androidx.compose.runtime.LaunchedEffect(people, canRead) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            statuses = kit.statuses(ctx, db)
            suggestions = kit.suggestions(ctx, people.map { it.number }.toSet())
        }
    }
    // The system contact picker for a phone number: grants access to just that one entry, no contacts permission.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = res.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            ctx.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER, android.provider.ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) kit.add(db, c.getString(1) ?: "Someone", c.getString(0) ?: return@use, 14)
            }
        }
    }
    SectionCard("Keep in touch", accent = app.lyfra.ui.theme.Grad.heart) {
        Muted("Pick people you don't want to drift from. Lyfra checks your call log and nudges you when it's been too long (at most one nudge a day). Names and numbers stay on this phone.")
        if (!canRead) Text("Needs call log access (Settings → Permissions).", style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
        statuses.forEach { st ->
            val p = st.person
            val last = st.daysSince?.let { if (it == 0) "talked today" else "last call $it day${if (it == 1) "" else "s"} ago" } ?: "no call in the last year"
            app.lyfra.ui.components.ListItemRow(if (st.overdueBy > 0) "⏰" else "📞", if (st.overdueBy > 0) StatusColors.warn else MaterialTheme.colorScheme.primary,
                p.name, "every ${p.everyDays} days · $last" + if ((p.snoozedUntil ?: 0) > System.currentTimeMillis()) " · snoozed" else "",
                if (st.overdueBy > 0) "${st.overdueBy}d over" else null, onClick = { editing = st })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                pick.launch(android.content.Intent(android.content.Intent.ACTION_PICK).setType(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE))
            }) { Text("+ Pick a contact") }
        }
        if (suggestions.isNotEmpty()) {
            Muted("You call these often:")
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                suggestions.forEach { (name, num, _) -> app.lyfra.ui.components.Pill("+ $name") { scope.launch(kotlinx.coroutines.Dispatchers.IO) { kit.add(db, name, num, 14) } } }
            }
        }
    }
    editing?.let { st ->
        var every by remember(st.person.number) { mutableStateOf(st.person.everyDays) }
        app.lyfra.ui.components.EditSheet(st.person.name, onDismiss = { editing = null }, actions = {
            TextButton(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { db.plans().deleteKeepInTouch(st.person.number) }; editing = null }) { Text("Remove") }
            TextButton(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { db.plans().upsertKeepInTouch(st.person.copy(snoozedUntil = System.currentTimeMillis() + 7 * 86_400_000L)) }; editing = null }) { Text("Snooze a week") }
            TextButton(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { db.plans().upsertKeepInTouch(st.person.copy(everyDays = every)) }; editing = null }) { Text("Save") }
        }) {
            Text("How often?", style = MaterialTheme.typography.titleSmall)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(3, 7, 14, 30, 60, 90).forEach { d -> app.lyfra.ui.components.ChoicePill(if (d < 7) "$d days" else if (d % 30 == 0) "${d / 30} month${if (d > 30) "s" else ""}" else "${d / 7} week${if (d > 7) "s" else ""}", every == d) { every = d } }
            }
        }
    }
}

@Composable
private fun CoachToneSection() {
    val ctx = LocalContext.current
    val ct = app.lyfra.util.CoachTone
    var tone by remember { mutableStateOf(ct.tone(ctx)) }
    var areas by remember { mutableStateOf(ct.AREAS.associateWith { ct.area(ctx, it) }) }
    var perArea by remember { mutableStateOf(areas.values.any { it != null }) }
    var humour by remember { mutableStateOf(ct.humour(ctx)) }
    var style by remember { mutableStateOf(ct.humourStyle(ctx)) }
    LifecycleResumeEffect(Unit) { tone = ct.tone(ctx); humour = ct.humour(ctx); style = ct.humourStyle(ctx); areas = ct.AREAS.associateWith { ct.area(ctx, it) }; onPauseOrDispose { } }
    SectionCard("Coach tone", accent = app.lyfra.ui.theme.Grad.activity) {
        Muted("How strict your AI is with you: in chat, check-ins, the widget and notifications. You can also just tell your AI.")
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ct.TONES.forEach { t -> app.lyfra.ui.components.ChoicePill(ct.LABEL[t]!!, tone == t) { ct.set(ctx, t); tone = t } }
        }
        Text(ct.ABOUT[tone]!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Humour", humour) { on -> ct.setHumour(ctx, on); humour = on }
        if (humour) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ct.STYLES.forEach { s -> app.lyfra.ui.components.ChoicePill(ct.STYLE_LABEL[s]!!, style == s) { ct.setHumourStyle(ctx, s); style = s } }
        }
        Text(if (humour) ct.STYLE_ABOUT[style]!! + " Only about your Lyfra numbers, never about your body or health, and not when something's serious."
            else "Straight messages, no jokes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow("Different tone for some areas", perArea) { on ->
            perArea = on
            if (!on) { ct.AREAS.forEach { ct.set(ctx, null, it) }; areas = ct.AREAS.associateWith { null } }
        }
        if (perArea) ct.AREAS.forEach { a ->
            Text(ct.AREA_LABEL[a]!!, style = MaterialTheme.typography.titleSmall)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                app.lyfra.ui.components.ChoicePill("Same", areas[a] == null) { ct.set(ctx, null, a); areas = areas + (a to null) }
                ct.TONES.forEach { t -> app.lyfra.ui.components.ChoicePill(ct.LABEL[t]!!, areas[a] == t) { ct.set(ctx, t, a); areas = areas + (a to t) } }
            }
        }
    }
}

@Composable
private fun BackupSection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val prefs = vm.prefs
    var folder by remember { mutableStateOf(app.lyfra.backup.Backup.folder(prefs)) }
    var pass by remember { mutableStateOf("") }
    var hasPass by remember { mutableStateOf(app.lyfra.backup.Backup.hasPassphrase(ctx)) }
    var result by remember { mutableStateOf(app.lyfra.backup.Backup.lastResult(prefs)) }
    var busy by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var restorePass by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val restoreMsg = remember { ctx.getSharedPreferences("lyfra_restore", android.content.Context.MODE_PRIVATE).getString("result", null) }
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            app.lyfra.backup.Backup.setFolder(prefs, uri); folder = uri
        }
    }
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { restoreUri = it }

    SectionCard("Backup", accent = app.lyfra.ui.theme.Grad.day) {
        Muted("Everything lives only on this phone, so back it up before you change phones. Encrypted with your passphrase. Saved to Downloads/Lyfra (or a folder you choose, e.g. Google Drive); weekly automatically, keeps the last 4.")
        OutlinedButton(onClick = { pickFolder.launch(null) }) { Text(if (folder == null) "Choose backup folder" else "Folder: ${folder?.lastPathSegment?.substringAfterLast(':')?.ifEmpty { "chosen" } ?: "chosen"}") }
        androidx.compose.material3.OutlinedTextField(
            pass, { pass = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(if (hasPass) "Passphrase set · type to change" else "Backup passphrase (12+ characters)") },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = pass.length >= 12, onClick = { app.lyfra.backup.Backup.setPassphrase(ctx, pass); pass = ""; hasPass = true }) { Text("Save passphrase") }
            OutlinedButton(enabled = hasPass && !busy, onClick = {
                busy = true
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { result = app.lyfra.backup.Backup.run(ctx, prefs); busy = false }
            }) { Text(if (busy) "Backing up…" else "Back up now") }
        }
        Muted("Use 12+ characters, e.g. four random words. Keep it somewhere safe: without it a backup can't be opened, and a short one could be guessed if someone copies the file.")
        result?.let { Muted(it) }
        // The last restore's outcome, shown on its own so a failed restore is never hidden behind a backup message.
        restoreMsg?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            color = if (it.startsWith("Restore failed")) StatusColors.warn else StatusColors.good) }
        TextButton(onClick = { pickFile.launch(arrayOf("*/*")) }) { Text("Restore from a backup…") }
    }
    restoreUri?.let { uri ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text("Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The name carries the date and time the backup was made: the one thing that tells two backups apart.
                    val picked = remember(uri) {
                        runCatching { ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
                    }
                    picked?.let { Text(it, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
                    Text("This replaces everything on this phone with what was in the app when this backup was made. Check the date in its name. The app restarts.")
                    androidx.compose.material3.OutlinedTextField(restorePass, { restorePass = it }, singleLine = true, label = { Text("Backup passphrase") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = restorePass.isNotEmpty(), onClick = {
                    app.lyfra.backup.Backup.stageRestore(ctx, uri, restorePass)
                    val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launch)
                    Runtime.getRuntime().exit(0)
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restoreUri = null }) { Text("Cancel") } },
        )
    }
}


@Composable
private fun GoalsSection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    val goals by vm.goals.collectAsStateWithLifecycle(emptyList())
    val labels by vm.labels.collectAsStateWithLifecycle(emptyList())
    val byId = goals.associateBy { it.id }
    SectionCard("Goals & budgets", accent = app.lyfra.ui.theme.Grad.activity) {
        Muted("Leave a box empty for no goal. Your AI can set these too (\"keep food delivery under ₹4k a month\").")
        // metric, label, unit hint, stored→shown, shown→stored
        data class F(val metric: String, val label: String, val toShown: (Double) -> String, val toStored: (Double) -> Double)
        listOf(
            F("sleep", "Sleep a night (hours)", { "%.1f".format(it / 60).removeSuffix(".0") }, { it * 60 }),
            F("steps", "Steps a day", { "%.0f".format(it) }, { it }),
            F("screen", "Screen time max a day (hours)", { "%.1f".format(it / 60).removeSuffix(".0") }, { it * 60 }),
            F("water", "Water a day (litres)", { "%.1f".format(it / 1000).removeSuffix(".0") }, { it * 1000 }),
            F("spend", "Monthly spending budget (₹)", { "%.0f".format(it) }, { it }),
            F("kcal", "Calories a day (kcal, max)", { "%.0f".format(it) }, { it }),
            F("protein", "Protein a day (g)", { "%.0f".format(it) }, { it }),
            F("fiber", "Fiber a day (g)", { "%.0f".format(it) }, { it }),
        ).forEach { f ->
            var text by remember(byId[f.metric]?.target) { mutableStateOf(byId[f.metric]?.target?.let(f.toShown) ?: "") }
            androidx.compose.material3.OutlinedTextField(
                text, { v -> text = v.filter { c -> c.isDigit() || c == '.' } }, label = { Text(f.label) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                trailingIcon = {
                    TextButton(onClick = { vm.saveGoal(f.metric, null, text.toDoubleOrNull()?.takeIf { it > 0 }?.let(f.toStored)); app.lyfra.sync.RelaySync.syncNow(ctx) }) { Text("Save") }
                },
            )
        }
        val catBudgets = goals.filter { it.metric == "spend" && it.category != null }
        if (catBudgets.isNotEmpty()) {
            Muted("Category budgets")
            catBudgets.forEach { g ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("${g.category}: ₹${"%,d".format(g.target.toLong())}/month", Modifier.weight(1f))
                    TextButton(onClick = { vm.saveGoal("spend", g.category, null); app.lyfra.sync.RelaySync.syncNow(ctx) }) { Text("Remove") }
                }
            }
        }
        if (labels.isNotEmpty()) Muted("Your ${labels.size} spend labels are on the Money tab, where you can see, add and remove them.")
    }
}


@Composable
private fun TvDashboardSection(vm: SettingsViewModel) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(vm.dashboard.enabled) }
    var link by remember { mutableStateOf(vm.dashboard.link()) }
    SectionCard("TV dashboard") {
        Muted("Your day, week and year on a big screen. This phone shows the page on your home Wi-Fi; nothing goes through the internet. Only devices on the same Wi-Fi can open it, and only with the link below (it carries a private key).")
        SwitchRow("Show my dashboard on home Wi-Fi", on) { on = it; vm.dashboard.enabled = it; link = vm.dashboard.link() }
        if (on) {
            val l = link
            if (l == null) Text("Connect this phone to Wi-Fi to get the link.", style = MaterialTheme.typography.bodySmall, color = StatusColors.warn)
            else {
                androidx.compose.foundation.text.selection.SelectionContainer { Text(l, style = MaterialTheme.typography.bodyMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
                Muted("Open it in the TV's browser (or any computer on the same Wi-Fi). Anyone with this link on your Wi-Fi can see your dashboard: make a new one if it's been shared.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(l)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Open here") }
                    OutlinedButton(onClick = {
                        ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, l), "Send link").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Share link") }
                    TextButton(onClick = { vm.dashboard.newKey(); link = vm.dashboard.link() }) { Text("New link") }
                }
            }
        }
    }
}

@Composable
private fun NotifActionsSection() {
    val ctx = LocalContext.current
    val na = app.lyfra.notes.NotifActions
    SectionCard("Using your notifications", accent = app.lyfra.ui.theme.Grad.activity) {
        Muted("Lyfra already reads notifications for payments and orders. It can also act on them, all on the phone:")
        app.lyfra.notes.NotifActions.Feature.entries.forEach { f ->
            var v by remember { mutableStateOf(na.on(ctx, f)) }
            SwitchRow(f.label, v) { na.set(ctx, f, it); v = it }
        }
        Muted("Bills: a bill reminder with a due date becomes a task for the day before, nagging until paid; a payment from the same app ticks it off. " +
            "Food: after a Swiggy/Zomato delivery, type what you ate on the notification and your AI logs it. Your AI can also use \"a notification from app X\" in automations.")
    }
}

@Composable
private fun ScaleShotsSection() {
    val ctx = LocalContext.current
    val ss = app.lyfra.util.ScaleShots
    var on by remember { mutableStateOf(ss.enabled(ctx)) }
    var apps by remember { mutableStateOf(ss.apps(ctx)) }
    var picking by remember { mutableStateOf(false) }
    fun save(l: List<String>) { ss.setApps(ctx, l); apps = ss.apps(ctx) }
    SectionCard("Scale screenshots", accent = app.lyfra.ui.theme.Grad.heart) {
        Muted("Take a screenshot in your scale app and your AI reads every value into your Body log, dated by the reading shown on screen. " +
            "Lyfra only picks up screenshots of the apps listed here; every other screenshot is ignored. It keeps an encrypted copy until your AI has read it, then deletes the copy. Your gallery stays untouched.")
        SwitchRow("Pick up scale screenshots", on) { ss.setEnabled(ctx, it); on = it }
        if (on) {
            Text("Allowed apps (tap to remove)", style = MaterialTheme.typography.titleSmall)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                apps.forEach { a -> app.lyfra.ui.components.ChoicePill("$a  ✕", true) { save(apps - a) } }
                app.lyfra.ui.components.ChoicePill("＋ Add app", false) { picking = true }
            }
            if (apps.isEmpty()) Muted("No apps allowed, so no screenshots are picked up.")
            if (!app.lyfra.util.Permissions.granted(ctx, if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE))
                Muted("Needs the Photos permission: App info → Permissions → Photos and videos → Allow.")
        }
    }
    if (picking) {
        // Apps on the phone's home screen, by the name Android shows (that's the name screenshots carry).
        val installed = remember {
            val pm = ctx.packageManager
            pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
                .map { it.loadLabel(pm).toString() }.distinct().sortedBy { it.lowercase() }
        }
        var q by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Allow screenshots of…") },
            text = {
                Column {
                    androidx.compose.material3.OutlinedTextField(q, { q = it }, label = { Text("Search apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(installed.filter { it.contains(q, true) && it !in apps }.size) { i ->
                            val name = installed.filter { it.contains(q, true) && it !in apps }[i]
                            Text(name, Modifier.fillMaxWidth().clickable { save(apps + name); picking = false }.padding(vertical = 10.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
}


/**
 * One collapsible group of settings: a header row, and its cards when open. Opens and closes instantly
 * (no slide), and an opened group is scrolled to the top of the screen so you land on its first card.
 */
@Composable
private fun Group(id: String, grad: List<androidx.compose.ui.graphics.Color>, emoji: String, title: String, summary: String, isOpen: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    androidx.compose.runtime.LaunchedEffect(isOpen) { if (isOpen) { kotlinx.coroutines.delay(30); bring.bringIntoView() } }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.material3.Surface(
            onClick = onToggle, shape = shape, color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(1.dp,
                if (isOpen) grad.first().copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            shadowElevation = if (isOpen) 0.dp else 1.dp,
            modifier = Modifier.fillMaxWidth().bringIntoViewRequester(bring),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(42.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(13.dp))
                        .background(androidx.compose.ui.graphics.Brush.linearGradient(grad.map { it.copy(alpha = 0.18f) })),
                    contentAlignment = Alignment.Center,
                ) { Text(emoji, style = MaterialTheme.typography.titleMedium) }
                Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                androidx.compose.material3.Icon(
                    androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, contentDescription = if (isOpen) "Close" else "Open",
                    tint = if (isOpen) grad.first() else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp).rotate(if (isOpen) 180f else 0f),
                )
            }
        }
        if (isOpen) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** A settings row that opens something: label, optional detail, and a ›. */
@Composable
private fun NavRow(label: String, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A value you pick from a short list: shows the current choice as a pill; tap for a menu of all of them. */
@Composable
private fun <T> PickMenu(current: T, options: List<T>, label: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        androidx.compose.material3.Surface(
            onClick = { open = true }, shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label(current), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
            options.forEach { o ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label(o), fontWeight = if (o == current) androidx.compose.ui.text.font.FontWeight.SemiBold else null) },
                    trailingIcon = if (o == current) ({ androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) }) else null,
                    onClick = { open = false; onPick(o) },
                )
            }
        }
    }
}

private const val SUPPORT_URL = "https://buymeacoffee.com/shubhang"

/** Top of Settings: the installed version, whether an update is waiting, and Help. */
@Composable
private fun SettingsHeader(openHelp: () -> Unit, openFeedback: () -> Unit) {
    val ctx = LocalContext.current
    val upd by app.lyfra.update.Updater.banner.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.lyfra.update.Updater.refreshBanner(ctx) } } }
    Column(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(app.lyfra.ui.theme.Grad.hero)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The app icon next to the name, drawn from the same layers as the launcher icon.
            androidx.compose.foundation.layout.Box(
                Modifier.size(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(13.dp))
                    .background(androidx.compose.ui.graphics.Color(0xFF1E1B4B)),
            ) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(app.lyfra.R.drawable.ic_launcher_foreground), "Lyfra icon",
                    Modifier.matchParentSize().graphicsLayer(scaleX = 1.5f, scaleY = 1.5f))
            }
            Text("Lyfra", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.headlineSmall, color = androidx.compose.ui.graphics.Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        }
        Text(
            "Version ${app.lyfra.BuildConfig.VERSION_NAME} · " + (upd?.let { if (it.failed != null) "update ${it.versionName} didn't install" else "update ${it.versionName} waiting" } ?: "up to date"),
            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button(onClick = openHelp,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color.White, contentColor = androidx.compose.ui.graphics.Color(0xFF312E81)),
            ) { Text("📖 Help & features") }
            androidx.compose.material3.OutlinedButton(onClick = openFeedback,
                border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f)),
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = androidx.compose.ui.graphics.Color.White),
            ) { Text("💬 Feedback") }
        }
        // Lyfra is free: a small, optional way to thank its developer. Opens in the browser.
        val supportCtx = androidx.compose.ui.platform.LocalContext.current
        androidx.compose.material3.TextButton(
            onClick = { runCatching { supportCtx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SUPPORT_URL)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } },
            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = androidx.compose.ui.graphics.Color.White),
        ) { Text("☕ Lyfra is free. Buy me a coffee") }
    }
}
