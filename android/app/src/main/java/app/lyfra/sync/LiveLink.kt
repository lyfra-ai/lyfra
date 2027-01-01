package app.lyfra.sync

import android.util.Log
import app.lyfra.core.data.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps a WebSocket to the relay's /live endpoint. The relay forwards each Claude tool query here
 * and this phone answers it from [PhoneMirror], so detailed data never has to be stored in the cloud.
 */
@Singleton
class LiveLink @Inject constructor(
    private val sync: RelaySync,
    private val mirror: PhoneMirror,
    private val prefs: AppPrefs,
    private val health: app.lyfra.collectors.health.HealthCollector,
    @dagger.hilt.android.qualifiers.ApplicationContext private val ctx: android.content.Context,
    private val db: app.lyfra.core.data.LyfraDatabase,
    private val locations: app.lyfra.collectors.location.LocationCollector,
) {
    /** TAKEN: another install (a second phone, or a restore elsewhere) owns this connection; we stop retrying. */
    /** REJECTED: the relay answered but refused this token (or the saved address can't be dialled); retried rarely, not every 2 minutes. */
    /** TRIAL_ENDED: the trial relay says this phone's 14 days are over; retried only every 6 hours. */
    enum class State { OFF, CONNECTING, CONNECTED, RETRYING, TAKEN, REJECTED, TRIAL_ENDED }

    /** This install's id and whether it should take the link over; kept out of backups (prefs "lyfra_install"). */
    private val install = ctx.getSharedPreferences(INSTALL_PREFS, android.content.Context.MODE_PRIVATE)
    private val installId: String get() = install.getString("id", null) ?: java.util.UUID.randomUUID().toString().also { install.edit().putString("id", it).commit() }
    /** True while another install owns the link (survives restarts, so this one doesn't keep fighting for it). */
    val taken: Boolean get() = install.getBoolean("taken", false)

    /** Make this phone the one your AI talks to (the other install is disconnected and stops retrying). */
    fun claim() {
        install.edit().putBoolean("claim", true).putBoolean("taken", false).commit()
        synchronized(this) { socket?.cancel(); socket = null; retry?.cancel(); backoffS = 5L; if (_state.value != State.OFF) _state.value = State.OFF }
        ensure()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(90, TimeUnit.SECONDS) // a silently dead link (NAT timeout, network switch) is noticed within ~3 min, not left "connected"
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var socket: WebSocket? = null
    private var retry: Job? = null
    private var heartbeat: Job? = null
    private var backoffS = 5L
    private val _state = MutableStateFlow(State.OFF)
    val state: StateFlow<State> = _state
    val lastQuery = MutableStateFlow(0L)

    var enabled: Boolean
        get() = prefs.raw.getBoolean("live_mode", true)
        set(v) { prefs.raw.edit().putBoolean("live_mode", v).apply(); if (v) ensure() else stop() }

    /** Connect if wanted and not already connected (cheap to call often). */
    @Synchronized fun ensure() {
        if (!enabled || !sync.configured()) { if (socket == null) _state.value = State.OFF; return }
        if (socket != null && _state.value != State.RETRYING && _state.value != State.REJECTED) return
        val claiming = install.getBoolean("claim", false)
        if (taken && !claiming) { _state.value = State.TAKEN; return }
        retry?.cancel()
        val url = sync.relayUrl!!.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/live" +
            "?install=$installId" + if (claiming) "&claim=1" else ""
        // A saved value OkHttp can't use must never crash the app (this runs at every start).
        val request = runCatching { Request.Builder().url(url).header("Authorization", "Bearer ${sync.deviceToken}").build() }.getOrElse {
            Log.w(TAG, "Relay address or token can't be used: ${it.message}"); _state.value = State.REJECTED; return
        }
        _state.value = State.CONNECTING
        socket = client.newWebSocket(request, Listener())
    }

    @Synchronized fun stop() {
        retry?.cancel()
        socket?.close(1000, "off"); socket = null
        _state.value = State.OFF
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            backoffS = 5; _state.value = State.CONNECTED
            install.edit().putBoolean("claim", false).putBoolean("taken", false).apply()
            Log.i(TAG, "Live link connected")
            // App-level ping the relay answers without waking up; lets Claude see "last heard".
            heartbeat?.cancel()
            heartbeat = scope.launch { while (true) { delay(4 * 60_000L); if (!webSocket.send("ping")) break } }
            // Catch up on anything Claude wrote to the relay while we were away; make sure the phone copy has the food log etc.
            scope.launch { runCatching { sync.seedMirrorClaudeTables(); sync.pullAll(health) }; app.lyfra.widget.MessageWidget.refresh(ctx) }
            // Have a fresh copy ready before Claude asks (after a restart or a long sleep).
            if (System.currentTimeMillis() - mirror.lastRefresh > 5 * 60_000L) sync.refreshMirrorInBackground(scope)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            scope.launch {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return@launch
                // Claude just logged food / a goal / a note / a workout: fetch it now.
                if (msg.optString("type") == "pull") {
                    runCatching { sync.pullAll(health) }.onFailure { Log.w(TAG, "pull failed", it) }
                    return@launch
                }
                if (msg.optString("type") == "cmd") {
                    val cid = msg.optString("id")
                    val r = runCatching { command(msg.getJSONObject("cmd")) }.onFailure { Log.w(TAG, "command failed", it) }
                    webSocket.send(JSONObject().put("id", cid).apply {
                        r.onSuccess { put("rows", it) }.onFailure { put("error", it.message?.take(160) ?: "failed") }
                    }.toString())
                    return@launch
                }
                val id = msg.optString("id").ifEmpty { return@launch }
                val reply = JSONObject().put("id", id)
                try {
                    // Notifications arrive live; everything else is refreshed into the mirror at most every 15 min.
                    // Copy under 5 min old: answer. Up to 45 min: answer now and refresh in the background (the rebuild takes
                    // seconds). Older (or never built): rebuild first so Claude doesn't see stale numbers.
                    val age = System.currentTimeMillis() - mirror.lastRefresh
                    if (age > 45 * 60_000L) sync.refreshMirrorIfOlder(45 * 60_000L) else if (age > 5 * 60_000L) sync.refreshMirrorInBackground(scope)
                    reply.put("rows", mirror.query(msg.getString("sql"), msg.optJSONArray("params")))
                } catch (e: Exception) {
                    reply.put("error", e.message?.take(200) ?: "query failed")
                }
                lastQuery.value = System.currentTimeMillis()
                webSocket.send(reply.toString())
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            if (code == 4409) takenBy(webSocket) else dropped(webSocket, "closed $code")
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = if (code == 4409) takenBy(webSocket) else dropped(webSocket, "closed $code")
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            when (response?.code) {
                409 -> takenBy(webSocket)
                401, 403, 404 -> rejected(webSocket, response.code)
                410 -> rejected(webSocket, 410) // the trial relay: this phone's free trial has ended
                else -> dropped(webSocket, t.message ?: "failure")
            }
    }

    @Synchronized private fun takenBy(ws: WebSocket) {
        if (ws !== socket) return
        socket = null
        heartbeat?.cancel(); retry?.cancel()
        install.edit().putBoolean("taken", true).putBoolean("claim", false).apply()
        Log.i(TAG, "Another install owns the live link; not retrying")
        _state.value = State.TAKEN
    }

    /** The relay is there but doesn't accept this token: say so, and try again only every 30 minutes (it may be fixed on the relay). */
    @Synchronized private fun rejected(ws: WebSocket, code: Int) {
        if (ws !== socket) return
        socket = null
        heartbeat?.cancel(); retry?.cancel()
        if (!enabled) { _state.value = State.OFF; return }
        Log.i(TAG, "Relay refused the device token (HTTP $code); next try in ${if (code == 410) "6 h" else "30 min"}")
        _state.value = if (code == 410) State.TRIAL_ENDED else State.REJECTED
        retry = scope.launch { delay(if (code == 410) 6 * 3_600_000L else 30 * 60_000L); ensure() }
    }

    @Synchronized private fun dropped(ws: WebSocket, why: String) {
        if (ws !== socket) return // an old socket we replaced
        socket = null
        heartbeat?.cancel()
        countDrop()
        if (!enabled) { _state.value = State.OFF; return }
        Log.i(TAG, "Live link dropped ($why); retry in ${backoffS}s")
        _state.value = State.RETRYING
        val wait = backoffS
        backoffS = (backoffS * 2).coerceAtMost(120) // never more than 2 min away from Claude
        retry = scope.launch { delay(wait * 1000); ensure() }
    }

    /** notify / reminder_upsert / reminder_delete, sent by Claude through the relay. */
    /** Runs one command; the rows go back to the assistant (most commands answer with none). */
    private suspend fun command(c: JSONObject): org.json.JSONArray {
        fun JSONObject.str(k: String) = if (isNull(k) || !has(k)) null else optString(k)
        val out = org.json.JSONArray()
        // On the shared trial relay the phone refuses what it promised to keep switched off (see Trial.allows).
        val trial = Trial.isTrial(sync.relayUrl)
        val kind = c.getString("kind")
        if (!Trial.allows(kind, trial)) error("'$kind' is ${Trial.REFUSED}")
        when (kind) {
            // Claude saved something (food, goal, note, workout…): run it on the phone copy, then into the app.
            "sql" -> {
                val st = c.getJSONArray("statements")
                mirror.exec(st)
                sync.importFromMirror(health)
                // Labels, fixes and cash spends change transactions: refresh Claude's copy now, not in 15 min.
                if ((0 until st.length()).any { Regex("\\b(txn_edit|spend_label|manual_spend)\\b").containsMatchIn(st.getJSONObject(it).getString("sql")) }) {
                    scope.launch { runCatching { sync.refreshMirror() } }
                }
            }
            // Always marked as Claude's, so a message can't pose as a bank or another app.
            "notify" -> app.lyfra.reminders.ClaudeMessages.notify(ctx, c.str("id"), c.getString("title"), c.str("body"), c.str("category"))
            "message_edit" -> {
                val id = c.getString("id"); val del = c.optBoolean("delete")
                val w = app.lyfra.widget.MessageWidget.edit(ctx, id, c.str("text"), del)
                val n = app.lyfra.reminders.ClaudeMessages.edit(ctx, id, c.str("title"), c.str("text"), del)
                out.put(JSONObject().put("found", when { w && n -> "both"; w -> "widget message"; n -> "notification"; else -> "none" }))
            }
            "place_set" -> {
                val label = c.getString("label").lowercase().take(24)
                val loc = locations.currentFix() ?: error("couldn't get a location fix (is location on?)")
                app.lyfra.collectors.location.NamedPlaces.set(ctx, app.lyfra.collectors.location.NamedPlaces.Place(label, loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis()))
                locations.summarise(System.currentTimeMillis(), days = 7)
                scope.launch { runCatching { sync.refreshMirror() } }
                out.put(JSONObject().put("label", label).put("accuracy_m", loc.accuracy.toDouble()).put("precise", locations.hasPrecise()))
            }
            // "Where am I?": a fresh fix with a street or area name. Only when the user turned it on in Settings.
            "location_now" -> {
                if (!app.lyfra.collectors.location.NamedPlaces.shareExactOnRequest(ctx))
                    error("sharing the current location is off. The user can turn it on in Lyfra: Settings > Data & privacy > Location for your AI")
                val loc = locations.currentFix() ?: error("couldn't get a location fix (is location on?)")
                val places = locations.places()
                val spot = app.lyfra.collectors.location.PlaceLearner.spot(places, loc.latitude, loc.longitude)
                @Suppress("DEPRECATION")
                val addr = runCatching {
                    if (android.location.Geocoder.isPresent()) android.location.Geocoder(ctx, java.util.Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull() else null
                }.getOrNull()
                out.put(JSONObject().put("ts", loc.time).put("lat", Math.round(loc.latitude * 1e5) / 1e5).put("lon", Math.round(loc.longitude * 1e5) / 1e5)
                    .put("accuracy_m", loc.accuracy.toDouble()).put("place", spot.label).put("from_home", spot.area ?: JSONObject.NULL)
                    .put("street", addr?.thoroughfare ?: JSONObject.NULL).put("area", addr?.subLocality ?: JSONObject.NULL)
                    .put("city", addr?.locality ?: JSONObject.NULL).put("address", addr?.getAddressLine(0) ?: JSONObject.NULL))
            }
            // Chat tab: what the user left for Claude, one photo at a time, and Claude's reply.
            "inbox_list" -> {
                // Pick up new scale-app screenshots first, so Claude sees them in this same call.
                runCatching { app.lyfra.util.ScaleShots.scan(ctx, db) }
                val days = c.optInt("days", 0)
                val rows = if (days > 0) db.plans().inboxSince(System.currentTimeMillis() - days * 86_400_000L) else db.plans().inboxPending()
                rows.forEach { m ->
                    out.put(JSONObject().put("id", m.id).put("ts", m.ts).put("author", m.author).put("text", m.text ?: JSONObject.NULL)
                        .put("has_photo", m.photo != null).put("status", m.status).put("handled_note", m.handledNote ?: JSONObject.NULL))
                }
            }
            "inbox_photo" -> {
                val m = db.plans().inboxMessage(c.getString("id")) ?: error("no such message")
                val bytes = m.photo?.let { app.lyfra.util.Inbox.readPhoto(ctx, it) } ?: error("that message has no photo")
                out.put(JSONObject().put("id", m.id).put("mime", "image/jpeg").put("b64", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
            }
            "inbox_reply" -> {
                // handled: [{id, note}] — each message Claude dealt with, and what it did ("Logged lunch: 640 kcal").
                val handled = c.optJSONArray("handled")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
                val ids = handled.map { it.getString("id") }
                val now = System.currentTimeMillis()
                val marked = handled.sumOf { h -> db.plans().inboxMarkDone(listOf(h.getString("id")), h.str("note")?.take(300), now) }
                runCatching { app.lyfra.util.ScaleShots.cleanUp(ctx, db, ids) }
                val text = c.str("text")?.trim()?.take(4000)
                if (!text.isNullOrEmpty()) {
                    db.plans().upsertInbox(app.lyfra.core.data.entity.InboxMessageEntity(java.util.UUID.randomUUID().toString(), now, "claude", text, null, "done",
                        null, null, ids.joinToString(",").ifEmpty { null }))
                    if (!app.lyfra.ui.chat.ChatVisibility.open) app.lyfra.reminders.ClaudeMessages.notify(ctx, "inbox", "Chat", text, "inbox")
                }
                out.put(JSONObject().put("marked", marked))
            }
            "gym_plan" -> out.put(app.lyfra.util.Gym.planJson(ctx, db))
            "gym_session_tick" -> {
                val a = c.optJSONArray("exercises") ?: org.json.JSONArray()
                val ticks = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                    app.lyfra.util.Gym.Tick(o.getString("name"), o.optBoolean("done", true), if (o.has("sets") && !o.isNull("sets")) o.getInt("sets") else null,
                        o.str("reps"), if (o.has("weight_kg") && !o.isNull("weight_kg")) o.getDouble("weight_kg") else null, o.str("swap_for"), o.str("muscle"),
                        o.optJSONArray("weights")?.let { w -> (0 until w.length()).map { w.getDouble(it) } }, o.str("note")?.take(200))
                }
                val r = app.lyfra.util.Gym.tickMany(ctx, db, sync, ticks, c.optBoolean("all_done"),
                    if (c.has("finish") && !c.isNull("finish")) c.getBoolean("finish") else null, c.str("done_note")?.take(300)) ?: error("no session set for today")
                out.put(app.lyfra.util.Gym.planJson(ctx, db).put("logged_as", r.workoutId))
            }
            "gym_session_set" -> {
                c.optBoolean("auto_suggest_set").takeIf { it }?.let { app.lyfra.util.Gym.setAutoSuggest(ctx, c.optBoolean("auto_suggest")) }
                when {
                    c.optBoolean("clear") -> app.lyfra.util.Gym.clearSession(ctx)
                    c.has("session") -> app.lyfra.util.Gym.setSession(ctx, app.lyfra.util.Gym.parse(c.getJSONObject("session")))
                }
                app.lyfra.widget.MessageWidget.refresh(ctx)
                out.put(app.lyfra.util.Gym.planJson(ctx, db))
            }
            "split_set" -> {
                val a = c.getJSONArray("days")
                val days = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                    val ms = o.getJSONArray("muscles"); app.lyfra.insights.GymPlanner.SplitDay(o.getString("name").take(30), (0 until ms.length()).map { ms.getString(it).trim().lowercase() }.toSet())
                }
                app.lyfra.util.Gym.setSplit(ctx, days)
                out.put(app.lyfra.util.Gym.planJson(ctx, db))
            }
            // Automations: rules Claude writes, the phone runs instantly.
            "automation_upsert" -> {
                val a = c.getJSONObject("automation")
                val id = a.getString("id").take(40)
                val trigger = a.getJSONObject("trigger"); val cond = a.optJSONObject("conditions")?.takeIf { it.length() > 0 }; val action = a.getJSONObject("action")
                app.lyfra.automation.AutoModel.validate(trigger, cond, action)?.let { error(it) }
                if (!Trial.allowsAction(action.optString("type"), trial)) error("Do Not Disturb and app pauses are ${Trial.REFUSED}")
                val now = System.currentTimeMillis()
                val old = db.plans().automation(id)
                app.lyfra.automation.AutoModel.capProblem(db.plans().automations().size, old == null)?.let { error(it) }
                db.plans().upsertAutomation(app.lyfra.core.data.entity.AutomationEntity(id, a.getString("title").take(80), trigger.toString(), cond?.toString(), action.toString(),
                    a.optInt("cooldown_min", if (trigger.optString("type") in setOf("time", "steps_below", "event_start", "event_end")) 0 else 60).coerceIn(0, 7 * 24 * 60),
                    a.optBoolean("active", true), c.str("by") ?: "claude", old?.createdAt ?: now, now, old?.lastFired, old?.fireCount ?: 0, null))
                app.lyfra.automation.Automations.changed(ctx)
                out.put(JSONObject().put("id", id).put("updated", old != null)
                    .put("dnd_permission", app.lyfra.automation.Automations.dndAllowed(ctx))
                    .put("overlay_permission", android.provider.Settings.canDrawOverlays(ctx)))
            }
            "automation_list" -> db.plans().automations().forEach { r ->
                out.put(JSONObject().put("id", r.id).put("title", r.title).put("trigger", JSONObject(r.triggerJson))
                    .put("conditions", r.conditionsJson?.let { JSONObject(it) } ?: JSONObject.NULL).put("action", JSONObject(r.actionJson))
                    .put("cooldown_min", r.cooldownMin).put("active", r.active).put("created_by", r.createdBy)
                    .put("last_fired", r.lastFired ?: JSONObject.NULL).put("fire_count", r.fireCount).put("last_note", r.lastNote ?: JSONObject.NULL))
            }
            "automation_delete" -> {
                val n = db.plans().deleteAutomation(c.getString("id"))
                app.lyfra.automation.Automations.changed(ctx)
                out.put(JSONObject().put("deleted", n > 0))
            }
            "automation_test" -> {
                val r = db.plans().automation(c.getString("id")) ?: error("no automation with that id")
                if (!Trial.allowsAction(JSONObject(r.actionJson).optString("type"), trial)) error("Do Not Disturb and app pauses are ${Trial.REFUSED}")
                out.put(JSONObject().put("result", app.lyfra.automation.Automations.test(ctx, r.id) ?: error("no automation with that id")))
            }
            // Health file: profile + uploaded records (pages stay encrypted on the phone; one page per call).
            "health_profile_get" -> {
                val recs = db.plans().healthRecords()
                out.put(JSONObject().put("profile", app.lyfra.util.HealthFile.profileJson(db))
                    .put("records", recs.size).put("unread_records", recs.count { it.summary == null }))
            }
            "health_profile_set" -> {
                val hf = app.lyfra.util.HealthFile
                c.optJSONObject("set")?.let { o -> o.keys().forEach { k ->
                    if (k !in hf.PROFILE_KEYS) error("unknown profile field '$k'")
                    val v = o.get(k)
                    hf.setProfile(db, k, if (v is org.json.JSONArray) v.toString() else if (k in hf.LIST_KEYS) org.json.JSONArray(listOf(v.toString())).toString() else v.toString())
                } }
                c.optJSONArray("remove")?.let { a -> (0 until a.length()).forEach { hf.setProfile(db, a.getString(it), null) } }
                out.put(JSONObject().put("profile", hf.profileJson(db)))
            }
            "health_records_list" -> {
                val kind = c.str("record_kind"); val since = c.str("since"); val value = c.str("value")?.lowercase()
                db.plans().healthRecords().filter { (kind == null || it.kind == kind) && (since == null || it.date >= since) }.forEach { r ->
                    val j = app.lyfra.util.HealthFile.recordJson(r)
                    if (value != null) {
                        val vals = j.getJSONArray("values"); val keep = org.json.JSONArray()
                        for (i in 0 until vals.length()) vals.getJSONObject(i).let { v -> if (v.optString("name").lowercase().contains(value)) keep.put(v) }
                        if (keep.length() == 0) return@forEach
                        j.put("values", keep)
                    }
                    out.put(j)
                }
            }
            "health_record_page" -> {
                val r = db.plans().healthRecord(c.getString("id")) ?: error("no record with that id")
                val pages = app.lyfra.util.HealthFile.pages(r)
                val i = c.optInt("page", 1).coerceIn(1, pages.size.coerceAtLeast(1))
                val bytes = pages.getOrNull(i - 1)?.let { app.lyfra.util.HealthFile.readPage(ctx, it) } ?: error("that page is missing")
                out.put(JSONObject().put("id", r.id).put("page", i).put("of", pages.size).put("mime", "image/jpeg")
                    .put("b64", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
            }
            "health_record_update" -> {
                val r = db.plans().healthRecord(c.getString("id")) ?: error("no record with that id")
                val kind = c.str("record_kind")?.also { if (it !in app.lyfra.util.HealthFile.KINDS) error("unknown kind '$it'") }
                val date = c.str("date")?.also { if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it)) error("date must be YYYY-MM-DD") }
                val u = r.copy(title = c.str("title")?.take(120) ?: r.title, date = date ?: r.date, kind = kind ?: r.kind,
                    notes = if (c.has("notes")) c.str("notes")?.take(1000) else r.notes,
                    summary = if (c.has("summary")) c.str("summary")?.take(2000) else r.summary,
                    valuesJson = c.optJSONArray("values")?.toString() ?: r.valuesJson, updatedAt = System.currentTimeMillis())
                db.plans().upsertHealthRecord(u)
                out.put(app.lyfra.util.HealthFile.recordJson(u))
            }
            // Keep in touch: initials only; names and numbers stay on the phone, whatever the request asks for.
            "keep_in_touch" -> {
                app.lyfra.util.KeepInTouch.statuses(ctx, db).forEach { s ->
                    out.put(JSONObject().put("person", app.lyfra.util.KeepInTouch.initials(s.person.name))
                        .put("every_days", s.person.everyDays).put("days_since_call", s.daysSince ?: JSONObject.NULL).put("overdue_days", s.overdueBy)
                        .put("snoozed", (s.person.snoozedUntil ?: 0) > System.currentTimeMillis()))
                }
            }
            "app_version" -> out.put(JSONObject().put("version_name", app.lyfra.BuildConfig.VERSION_NAME).put("version_code", app.lyfra.BuildConfig.VERSION_CODE)
                .put("health_missing", org.json.JSONArray(app.lyfra.util.ScaleImport.missingPermissions(ctx, db))))
            "weekly_note" -> {
                val w = c.getString("week_start")
                app.lyfra.util.WeeklyNote.set(ctx, w, c.str("text"))
                out.put(JSONObject().put("week_start", w).put("saved", true))
                scope.launch { runCatching { sync.refreshMirror() } }
            }
            "coach_tone_get" -> out.put(app.lyfra.util.CoachTone.toJson(ctx))
            "coach_tone_set" -> {
                if (c.has("humour")) app.lyfra.util.CoachTone.setHumour(ctx, c.getBoolean("humour"))
                if (c.has("humour_style")) app.lyfra.util.CoachTone.setHumourStyle(ctx, c.getString("humour_style"))
                val ok = if (c.optBoolean("tone_unchanged")) true else app.lyfra.util.CoachTone.set(ctx, c.str("tone"), c.str("area"))
                out.put(app.lyfra.util.CoachTone.toJson(ctx).put("ok", ok))
            }
            // Label a place from anywhere: take another label's spot (optionally swapping the two) or where the phone was at a past time.
            "place_relabel" -> {
                val at = c.str("at")?.let { java.time.LocalDateTime.parse(it.replace(' ', 'T')).atZone(app.lyfra.core.model.LyfraTime.ZONE).toInstant().toEpochMilli() }
                val r = locations.relabel(c.getString("label").lowercase().take(24), c.str("from")?.lowercase(), at, c.optBoolean("swap", false))
                scope.launch { runCatching { sync.refreshMirror() } }
                out.put(JSONObject().put("label", r.label).put("swapped_with", r.swappedWith ?: JSONObject.NULL).put("accuracy_m", r.accuracyM.toDouble()).put("source", r.source))
            }
            "place_list" -> locations.placeList().forEach { (l, src) -> out.put(JSONObject().put("label", l).put("source", src)) }
            "place_remove" -> {
                val removed = app.lyfra.collectors.location.NamedPlaces.remove(ctx, c.getString("label").lowercase())
                if (removed) { locations.summarise(System.currentTimeMillis(), days = 7); scope.launch { runCatching { sync.refreshMirror() } } }
                out.put(JSONObject().put("removed", removed))
            }
            // Claude asks for fresh data: collect now, then rebuild its copy.
            "refresh" -> scope.launch {
                app.lyfra.work.WorkScheduler.syncNow(ctx)
                kotlinx.coroutines.delay(15_000)
                runCatching { sync.refreshMirror() }
            }
            "update" -> scope.launch {
                runCatching { app.lyfra.update.Updater.check(ctx, sync) }
                    .onSuccess { if (!it.startsWith("Installing")) app.lyfra.update.Updater.setStatus(ctx, it) } // install outcome arrives later
                    .onFailure { Log.w(TAG, "update failed", it); app.lyfra.update.Updater.setStatus(ctx, "Check failed: ${it.message?.take(100)}") }
                runCatching { sync.refreshMirror() } // so the developer sees the outcome
            }
            "widget" -> app.lyfra.widget.MessageWidget.setMessage(ctx, c.getString("text"), c.str("category") ?: "other", c.str("id"))
            "reminder_upsert" -> {
                val r = c.getJSONObject("reminder")
                val e = app.lyfra.core.data.entity.ReminderEntity(
                    r.getString("id"), r.getString("title"), r.str("body"), r.getString("time"),
                    if (r.isNull("every_min")) null else r.getInt("every_min"), r.str("end_time"), r.str("days"), r.str("date"), r.str("skip_if"),
                    true, "claude", System.currentTimeMillis())
                // Check the times before keeping it: a reminder that can't be scheduled must not be stored.
                java.time.LocalTime.parse(e.time); e.endTime?.let { java.time.LocalTime.parse(it) }
                db.plans().upsertReminder(e)
                app.lyfra.reminders.Reminders.schedule(ctx, e)
                scope.launch { runCatching { sync.refreshMirror() } } // so list_reminders sees it
            }
            "reminder_delete" -> {
                db.plans().reminder(c.getString("id"))?.let { r ->
                    val off = r.copy(active = false, updatedAt = System.currentTimeMillis())
                    db.plans().upsertReminder(off)
                    app.lyfra.reminders.Reminders.schedule(ctx, off)
                }
                scope.launch { runCatching { sync.refreshMirror() } }
            }
        }
        return out
    }

    /** Drops today, for Settings ("2 reconnects today"). */
    val dropsToday: Int get() = if (prefs.raw.getString("live_drop_day", null) == today()) prefs.raw.getInt("live_drops", 0) else 0
    private fun today() = app.lyfra.core.model.LyfraTime.localDate(System.currentTimeMillis())
    private fun countDrop() {
        prefs.raw.edit().putString("live_drop_day", today()).putInt("live_drops", dropsToday + 1).apply()
    }

    companion object {
        const val TAG = "Lyfra/Live"
        const val INSTALL_PREFS = "lyfra_install"
        /** After a restore or saving the token: this phone takes the link on its next connect. */
        fun requestClaim(ctx: android.content.Context) = ctx.getSharedPreferences(INSTALL_PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("claim", true).putBoolean("taken", false).commit()
    }
}
