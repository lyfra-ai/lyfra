package app.lyfra.ui.onboarding

import android.Manifest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lyfra.collectors.battery.DeviceStateReader
import app.lyfra.ui.theme.StatusColors
import app.lyfra.util.OemAutostart
import app.lyfra.util.Permissions

private data class Page(
    val title: String,
    val why: String,
    val stored: String,
    val action: String?,
    val granted: (() -> Boolean)?,
    val onAction: (() -> Unit)?,
    val secondary: Pair<String, () -> Unit>? = null,
    val content: (@Composable () -> Unit)? = null,
)

/** One screen per permission group, each with a one-line why, what is stored, and Skip (spec 4). */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val device = remember { DeviceStateReader(ctx) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    // The relay step shows "Skip for now" until a relay is saved, then "Next".
    var relaySaved by remember { mutableStateOf(app.lyfra.util.Connector.url(ctx) != null) }
    val relayStep = remember {
        val keys = app.lyfra.core.data.DatabaseKeyStore(ctx)
        RelayStep(keys.getSecret("relay_url") ?: "", keys.getSecret("device_token") ?: "", relaySaved)
    }
    val setupScope = androidx.compose.runtime.rememberCoroutineScope()
    // System Back goes to the previous step instead of leaving setup and starting it over.
    androidx.activity.compose.BackHandler(enabled = index > 0) { index-- }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val multiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        refresh++
        if (res.values.any { it }) {
            app.lyfra.work.WorkScheduler.syncNow(ctx)
            app.lyfra.service.CollectorService.stop(ctx); app.lyfra.service.CollectorService.start(ctx) // re-arm location/Bluetooth
        }
    }
    var healthGranted by remember { mutableStateOf(false) }
    val connectHealth = app.lyfra.util.rememberHealthConnectRequest { healthGranted = it.isNotEmpty(); refresh++ }
    fun g(p: String) = Permissions.granted(ctx, p)

    val pages = buildList {
        add(Page(
            "Welcome to Lyfra",
            "Lyfra lets your AI assistant (Claude or any MCP app) see your sleep, steps, spending, screen time and more, and act on it: reminders, nudges, do-not-disturb. Your data stays encrypted on this phone; the assistant asks the phone live.",
            "Each next screen turns on one source and says exactly why and what's kept. Skip anything you don't want; you can change it later in Settings.",
            null, null, null,
        ))
        if (Build.VERSION.SDK_INT >= 33) add(Page(
            "Notifications",
            "Needed for the small always-on status notification that keeps collection alive, and for future nudges.",
            "Stores nothing.",
            "Allow notifications",
            { Permissions.notificationsGranted(ctx) },
            { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        ))
        add(Page(
            "Run in the background",
            "Android and ${Build.MANUFACTURER} stop background apps to save power. Lyfra needs an exemption to keep listening. It wakes at most once an hour, and its own cost is shown on the Battery screen.",
            "Stores nothing.",
            "Allow background use",
            { Permissions.batteryOptimizationIgnored(ctx) },
            { Permissions.requestIgnoreBatteryOptimizations(ctx) },
            secondary = (if (OemAutostart.isKnownOem) "Open ${Build.MANUFACTURER} autostart settings" else "Open App info") to { OemAutostart.open(ctx); Unit },
        ))
        add(Page(
            "Screen time",
            "Usage access gives you screen time per app, unlocks and late-night use, and lets battery drain be estimated per app.",
            "Stores minutes per app per hour and screen on/off sessions. Never what you do inside apps.\n\nIf Lyfra is greyed out in the list, Android has blocked it. Open App info → ⋮ (top right) → Allow restricted settings, then try again. If the three dots don't show, skip this step and turn it on later in Lyfra's Settings.",
            "Open usage access",
            { device.hasUsageAccess() },
            { Permissions.openUsageAccess(ctx) },
        ))
        add(Page(
            "Notifications",
            "Notification access lets Lyfra spot food orders, deliveries, rides, payments and meeting reminders as they arrive.",
            "Order/payment apps: title + text. Gmail: sender + subject. WhatsApp/Telegram: sender only. Slack/Teams: count only. Other apps: title only. Change per app in Settings.",
            "Open notification access",
            { Permissions.notificationListenerEnabled(ctx) },
            { Permissions.openNotificationListenerSettings(ctx) },
        ))
        add(Page(
            "Bank & UPI SMS",
            "Reads HDFC and other bank/UPI alerts to track spending automatically, including the last 6 months of messages.",
            "Stores only parsed transactions (amount, merchant, last 4 digits, balance). SMS text, OTPs and promos are never stored.",
            "Allow SMS",
            { g(Manifest.permission.READ_SMS) },
            { multiLauncher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) },
        ))
        add(Page(
            "Calendar",
            "Shows your meetings on the dashboard and powers meeting-load insights (and the lunch reminder later).",
            "Stores event title, time, location and attendee count for 60 days back to 30 days ahead.",
            "Allow calendar",
            { g(Manifest.permission.READ_CALENDAR) },
            { multiLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR)) },
        ))
        add(Page(
            "Health Connect",
            "Lyfra reads sleep, steps and heart rate from Health Connect. First, in your watch or fitness app (Fitbit, Samsung Health, Google Fit and others), turn on sync to Health Connect. Then connect here and allow all.",
            "Stores daily steps, calories, resting HR, HRV, SpO₂, weight, sleep sessions with stages, workouts and hourly heart rate. Reads 90 days of history.",
            "Connect Health Connect",
            { healthGranted },
            { connectHealth() },
            secondary = "Open Health Connect" to { app.lyfra.util.openHealthConnect(ctx) },
        ))
        add(Page(
            "Location (every 30 min)",
            "Learns your places (home, office) by itself, so Lyfra knows office vs WFH days, time out, and km travelled. Uses Wi-Fi/cell, batched: about 0.2–0.5% battery a day.",
            "Exact coordinates stay on this phone. Only labels like \"home 14h, office 0h, 23 km\" are synced.",
            "Allow location",
            { g(Manifest.permission.ACCESS_FINE_LOCATION) },
            { multiLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
        ))
        if (Build.VERSION.SDK_INT >= 29) add(Page(
            "Location: \"Allow all the time\"",
            "Needed so places are learned while the app is closed. On the next screen choose \"Allow all the time\".",
            "Same as before: coordinates never leave the phone.",
            "Allow all the time",
            { g(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
            { multiLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) },
        ))
        if (Build.VERSION.SDK_INT >= 31) add(Page(
            "Drives & earbuds (Bluetooth)",
            "When your phone connects to the car's Bluetooth, Lyfra logs a drive; earbuds connecting counts listening time.",
            "Stores start/end times only, never device names.",
            "Allow nearby devices",
            { g(Manifest.permission.BLUETOOTH_CONNECT) },
            { multiLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT)) },
        ))
        if (Build.VERSION.SDK_INT >= 33) add(Page(
            "Photos taken (optional)",
            "Counts how many photos you take each day: busy, social, travel days stand out.",
            "Only counts and times. Lyfra never opens or uploads a photo.",
            "Allow photo counts",
            { g(Manifest.permission.READ_MEDIA_IMAGES) },
            { multiLauncher.launch(arrayOf(Manifest.permission.READ_MEDIA_IMAGES)) },
        ))
        add(Page(
            "Calls (optional)",
            "Adds daily call counts and talk time, and powers \"keep in touch\": pick people and Lyfra nudges you when it's been too long since you called.",
            "Stores counts and minutes per day. For people you pick, their name and number stay on this phone; your assistant only ever sees initials.",
            "Allow call log",
            { g(Manifest.permission.READ_CALL_LOG) },
            { multiLauncher.launch(arrayOf(Manifest.permission.READ_CALL_LOG)) },
        ))
        add(Page(
            "Pauses on top of apps (optional)",
            "\"Display over other apps\" lets Lyfra show the wind-down pause and automation pauses on top of an app you chose (e.g. Instagram after 22:30).",
            "Stores nothing. Only used for apps and times you or your assistant set.",
            "Allow display over apps",
            { android.provider.Settings.canDrawOverlays(ctx) },
            { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))) }.onFailure { Permissions.openAppDetails(ctx) } },
        ))
        add(Page(
            "Do Not Disturb (optional)",
            "Lets automations turn Do Not Disturb on and off, e.g. during meetings or at night. Your assistant can set these rules; the phone runs them instantly.",
            "Stores nothing. Settings → Automations lists every rule and lets you switch it off.",
            "Allow Do Not Disturb access",
            { app.lyfra.automation.Automations.dndAllowed(ctx) },
            { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }.onFailure { Permissions.openAppDetails(ctx) } },
        ))
        if (Build.VERSION.SDK_INT >= 33) add(Page(
            "If Android blocked something",
            "Sideloaded apps sometimes can't get Notification access or SMS until you allow \"restricted settings\". If a toggle was greyed out, fix it here and go back.",
            "How: App info → ⋮ (top right) → Allow restricted settings. The three dots only appear after Android has blocked one request. If they don't show, skip this and do it later from Lyfra's Settings.",
            null, null, null,
            secondary = "Open App info" to { Permissions.openAppDetails(ctx) },
        ))
        add(Page(
            "Your relay",
            "To let your AI read your day, Lyfra needs a relay: a small free server you create yourself on Cloudflare (about ten minutes, once; the install guide and the README show how). It only passes messages through and stores nothing about you.",
            "1. Type your relay's address.  2. Tap Generate token.  3. Tap Save & connect and wait for ● Connected. No relay yet? " +
                (if (app.lyfra.sync.Trial.available) "Try the free 2-week trial below, or tap Skip for now" else "Tap Skip for now") +
                ": Lyfra works without it, and you can add one later in Settings → AI connection.",
            null, null, null,
            content = { RelayFields(relayStep, setupScope) { relaySaved = it } },
        ))
        add(Page(
            "Connect your assistant",
            "Add Lyfra to your AI app once (Claude, or any app that supports MCP connectors), and every chat can use your phone's data.",
            "",
            null, null, null,
            content = { app.lyfra.ui.components.ConnectClaude(remember(refresh, index) { app.lyfra.util.Connector.url(ctx) }) },
        ))
        add(Page(
            "All set",
            "Lyfra will now collect in the background: battery and notifications live, SMS as it arrives, and screen time, calendar and health once an hour.",
            "The first sync starts right away and backfills history. Open the Today tab in a minute to see it fill up.",
            null, null, null,
        ))
    }
    val page = pages[index.coerceIn(0, pages.size - 1)]
    val isLast = index >= pages.size - 1
    @Suppress("UNUSED_EXPRESSION") refresh // recompose on resume so "granted" updates
    val granted = page.granted?.invoke()

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
        LinearProgressIndicator(progress = { (index + 1f) / pages.size }, modifier = Modifier.fillMaxWidth())
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(page.why, style = MaterialTheme.typography.bodyLarge)
            if (page.stored.isNotEmpty()) Text(page.stored, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            page.content?.invoke()
            if (granted == true) Text("✓ Granted", color = StatusColors.good, fontWeight = FontWeight.SemiBold)
            if (page.action != null && granted != true) Button(onClick = { page.onAction?.invoke() }) { Text(page.action) }
            page.secondary?.let { (label, act) -> OutlinedButton(onClick = act) { Text(label) } }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (index > 0) TextButton(onClick = { index-- }) { Text("Back") } else Spacer(Modifier)
            Row {
                if (page.action != null && granted != true) TextButton(onClick = { index++ }) { Text("Skip") }
                val onRelayStep = page.title == "Your relay"
                Button(onClick = { if (isLast) { onDone(); app.lyfra.work.WorkScheduler.syncNow(ctx) } else index++ }) {
                    Text(if (isLast) "Start collecting" else if (onRelayStep && !relaySaved) "Skip for now" else "Next")
                }
            }
        }
    }
}

/**
 * Relay address + device token, saved in the Keystore-encrypted store (same as Settings → AI connection).
 * Everything needed is here: make a token, save, and see whether the relay and the live link really work.
 * The typed values and the save job live in the walkthrough itself, so going to another page and back
 * (or tapping Next while it is still checking) loses nothing.
 */
@Composable
private fun RelayFields(st: RelayStep, scope: kotlinx.coroutines.CoroutineScope, onSaved: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val ep = remember { dagger.hilt.android.EntryPointAccessors.fromApplication(ctx.applicationContext, app.lyfra.util.RelayEntryPoint::class.java) }
    val relay = remember { ep.relay() }
    val live = remember { ep.live() }
    val liveState by live.state.collectAsStateWithLifecycle()
    var showToken by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }

    fun save() {
        val why = app.lyfra.sync.relayProblem(st.url, st.token)
        if (why != null) { st.problem = why; return }
        val base = app.lyfra.sync.cleanRelayUrl(st.url); val tok = app.lyfra.sync.cleanToken(st.token)
        st.url = base; st.token = tok; st.busy = true; st.problem = null
        scope.launch {
            // Is that really a Lyfra relay? /health answers {"ok":true} on every relay.
            val reach = withContext(Dispatchers.IO) {
                runCatching {
                    val c = (java.net.URL("$base/health").openConnection() as java.net.HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 10_000 }
                    try { if (c.responseCode == 200 && c.inputStream.bufferedReader().use { it.readText() }.contains("\"ok\"")) null else "That address answered, but it isn't a Lyfra relay (${c.responseCode}). Check it for typos." }
                    finally { c.disconnect() }
                }.getOrElse { "Couldn't reach that address. Check it for typos and that you're online." }
            }
            st.busy = false
            if (reach != null) { st.problem = reach; return@launch }
            relay.relayUrl = base; relay.deviceToken = tok
            app.lyfra.sync.LiveLink.requestClaim(ctx); live.enabled = true; live.claim()
            app.lyfra.sync.RelaySync.syncNow(ctx, full = relay.lastSync == 0L)
            st.saved = true; onSaved(true)
        }
    }
    // Builds with a trial relay: one tap fills in the trial relay and a fresh token, then connects like any relay.
    if (!st.saved && relay.deviceToken == null) app.lyfra.ui.components.TrialOffer { st.url = app.lyfra.sync.Trial.url; st.token = relay.generateToken(); save() }
    if (st.saved && app.lyfra.sync.Trial.isTrial(relay.relayUrl)) Text("Free trial: ${app.lyfra.sync.Trial.DAYS} days from your first connection. You can move to your own relay any time in Settings → AI connection.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    androidx.compose.material3.OutlinedTextField(st.url, { st.url = it; st.saved = false; st.problem = null; onSaved(false) }, label = { Text("Relay address (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    androidx.compose.material3.OutlinedTextField(st.token, { st.token = it; st.saved = false; st.problem = null; onSaved(false) }, label = { Text("Device token") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (showToken) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
        trailingIcon = { TextButton(onClick = { showToken = !showToken }) { Text(if (showToken) "Hide" else "Show") } })
    Text("Generate token makes this phone's own password for the relay. (Did you set a DEVICE_TOKEN on your relay yourself? Paste that one instead.)",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { if (relay.deviceToken != null) confirmNew = true else { st.token = relay.generateToken(); st.saved = false; onSaved(false) } }) { Text("Generate token") }
        Button(enabled = !st.busy && (st.url.isNotBlank() || st.token.isNotBlank()), onClick = { save() }) { Text(if (st.busy) "Checking…" else if (st.saved) "Saved ✓" else "Save & connect") }
    }
    st.problem?.let { Text(it, color = StatusColors.warn, style = MaterialTheme.typography.bodyMedium) }
    if (st.saved) {
        val (line, good) = when (liveState) {
            app.lyfra.sync.LiveLink.State.CONNECTED -> "● Connected to the relay. Tap Next to add Lyfra to your AI." to true
            app.lyfra.sync.LiveLink.State.CONNECTING, app.lyfra.sync.LiveLink.State.RETRYING -> "○ Connecting…" to false
            app.lyfra.sync.LiveLink.State.REJECTED -> "○ The relay didn't accept this token: another phone connected to it first, or a DEVICE_TOKEN was set on it by hand. Use that token, or reset the relay (its README shows how)." to false
            app.lyfra.sync.LiveLink.State.TAKEN -> "○ Another phone is using this token. Generate a new token here, or tap Use this phone in Settings → AI connection." to false
            app.lyfra.sync.LiveLink.State.OFF -> "○ Saved. The live link is off; turn it on in Settings → AI connection." to false
            app.lyfra.sync.LiveLink.State.TRIAL_ENDED -> ("○ " + app.lyfra.sync.Trial.ENDED) to false
        }
        Text(line, color = if (good) StatusColors.good else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (good) FontWeight.SemiBold else FontWeight.Normal)
    }
    if (confirmNew) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmNew = false },
        title = { Text("Make a new token?") },
        text = { Text("A token is already saved. A new one disconnects any AI you've already added: you'd need to add the new connector link (or key) to it again.") },
        confirmButton = { TextButton(onClick = { st.token = relay.generateToken(); st.saved = false; onSaved(false); showToken = true; confirmNew = false }) { Text("New token") } },
        dismissButton = { TextButton(onClick = { confirmNew = false }) { Text("Keep current") } },
    )
}

/** What the relay step holds while the walkthrough is open. */
private class RelayStep(url: String, token: String, saved: Boolean) {
    var url by mutableStateOf(url)
    var token by mutableStateOf(token)
    var saved by mutableStateOf(saved)
    var busy by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
}
