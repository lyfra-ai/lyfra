package app.lyfra.sync

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.os.BatteryManager
import android.net.ConnectivityManager
import android.util.Log
import androidx.core.content.edit
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.lyfra.collectors.battery.forecast.BatteryForecaster
import app.lyfra.collectors.battery.forecast.ForecastEngine
import app.lyfra.collectors.battery.forecast.ForecastText
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.collectors.notifications.NotificationRecorder
import app.lyfra.collectors.notifications.Policy
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.DatabaseKeyStore
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.model.LyfraTime
import app.lyfra.insights.Rhythm
import app.lyfra.util.AppLabels
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import javax.inject.Inject
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import javax.inject.Singleton

/**
 * Phone → relay sync (spec 7). Uploads aggregates and parsed events, never raw SMS. Notification
 * titles/text are only uploaded for apps stored as "Title + text" AND when the user opted in.
 * Each table is sent as a recent window with `replace`, so edits and deletions on the phone
 * (recategorising, re-parsing) propagate.
 */
@Singleton
class RelaySync @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val db: LyfraDatabase,
    private val prefs: AppPrefs,
    private val notif: NotificationRecorder,
    private val engine: ForecastEngine,
    private val mirror: PhoneMirror,
    private val txnRecorder: app.lyfra.collectors.sms.TxnRecorder,
) {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private var pending: kotlinx.coroutines.Job? = null

    /** Something changed that Claude should see soon (e.g. a new transaction): refresh its copy in ~30 s. */
    fun requestMirrorRefresh() {
        if (!liveMode) return
        pending?.cancel()
        pending = bg.launch { kotlinx.coroutines.delay(30_000); runCatching { refreshMirror() } }
    }
    /** Live mode (default): detailed tables stay on the phone; only daily summaries are uploaded. */
    val liveMode: Boolean get() = prefs.raw.getBoolean("live_mode", true)
    private val keys = DatabaseKeyStore(ctx)
    private val day = 24 * 3_600_000L

    var relayUrl: String?
        get() = keys.getSecret("relay_url")
        set(v) = keys.setSecret("relay_url", v?.let { cleanRelayUrl(it) }?.ifEmpty { null })
    var deviceToken: String?
        get() = keys.getSecret("device_token")
        set(v) = keys.setSecret("device_token", v?.let { cleanToken(it) }?.ifEmpty { null })
    var uploadNotificationText: Boolean
        get() = prefs.raw.getBoolean("sync_notif_text", false)
        set(v) = prefs.raw.edit { putBoolean("sync_notif_text", v) }
    val lastSync: Long get() = prefs.raw.getLong("sync_last_ok", 0)
    val lastResult: String? get() = prefs.raw.getString("sync_last_result", null)

    fun generateToken(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** True only for values that can actually be dialled: a saved typo must never crash or loop the app. */
    fun configured(): Boolean { val u = relayUrl; val t = deviceToken; return u != null && t != null && relayProblem(u, t) == null }

    /**
     * Feedback page → the developer's relay (the same for everyone), which files it in the feedback repo.
     * Only what was typed, the app version and phone model. The phone token goes along only when this phone
     * is connected to that same relay (the owner's phone), so the owner's reports are signed and acted on.
     */
    suspend fun sendFeedback(kind: String, text: String, contact: String?): Unit = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val target = app.lyfra.BuildConfig.FEEDBACK_URL.ifEmpty { relayUrl ?: error("Feedback needs a relay: set one in Settings → AI connection first") }
        val body = JSONObject().put("kind", kind).put("text", text)
            .put("version", app.lyfra.BuildConfig.VERSION_NAME).put("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        contact?.takeIf { it.isNotBlank() }?.let { body.put("contact", it) }
        val conn = (URL("$target/feedback").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 20_000
            if (relayUrl?.trimEnd('/') == target && deviceToken != null) setRequestProperty("Authorization", "Bearer $deviceToken")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode == 429) error("too many reports right now, try again in an hour")
            if (conn.responseCode !in 200..299) error("server said ${conn.responseCode}")
        } finally { conn.disconnect() }
    }

    /** @return human-readable result. Throws on network/server errors so WorkManager retries. */
    /** Rebuild the phone's copy for Claude without uploading (live queries call this when it's stale). */
    /** Learned places change slowly; learning them reads 30 days of fixes, so keep the result for an hour (or until a place is named). */
    @Volatile private var placesCache: Triple<Long, Int, app.lyfra.collectors.location.PlaceLearner.Places>? = null
    private suspend fun cachedPlaces(now: Long): app.lyfra.collectors.location.PlaceLearner.Places? {
        val key = app.lyfra.collectors.location.NamedPlaces.all(ctx).hashCode()
        placesCache?.let { (at, k, p) -> if (k == key && now - at < 3_600_000L) return p }
        return runCatching { app.lyfra.collectors.location.LocationCollector(ctx, db).places(now) }.getOrNull()?.also { placesCache = Triple(now, key, it) }
    }

    /** Rebuild in the background, at most one at a time; queries meanwhile answer from the current copy. */
    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    fun refreshMirrorInBackground(scope: kotlinx.coroutines.CoroutineScope) {
        if (!refreshing.compareAndSet(false, true)) return
        scope.launch { try { refreshMirror() } catch (e: Exception) { Log.w(TAG, "background refresh failed", e) } finally { refreshing.set(false) } }
    }

    /** Rebuild only if still older than [maxAgeMs] once we hold the lock, so parallel queries share one rebuild. */
    suspend fun refreshMirrorIfOlder(maxAgeMs: Long) = lock.withLock {
        if (System.currentTimeMillis() - mirror.lastRefresh > maxAgeMs) { buildPayload(full = mirror.needsFull); mirror.apply(collected) }
    }

    suspend fun refreshMirror() = lock.withLock {
        buildPayload(full = mirror.needsFull)
        mirror.apply(collected)
    }

    suspend fun sync(full0: Boolean = lastSync == 0L): String {
        // Another install owns this token: don't report this phone's status over it (Claude saw the two alternate).
        if (ctx.getSharedPreferences(LiveLink.INSTALL_PREFS, android.content.Context.MODE_PRIVATE).getBoolean("taken", false))
            return "Another phone is using this connection"
        return lock.withLock { syncLocked(full0) }
    }

    private suspend fun syncLocked(full0: Boolean): String {
        // A history re-read on the phone (parser or health fixes) changes old rows: resend everything once.
        val pending = prefs.raw.getBoolean(app.lyfra.work.CollectorRunner.K_FULL_SYNC, false)
        val full = full0 || pending
        // Relay empty (wiped / first sync): resend everything. A history re-read (pending) only widens
        // the windows; the per-row hashes already pick out the rows that changed.
        if (lastSync == 0L) db.syncSent().clear()
        val url = relayUrl ?: return "Relay not configured"
        val token = deviceToken ?: return "Device token missing"
        val payload = buildPayload(full || mirror.needsFull)
        runCatching { mirror.apply(collected) }.onFailure { Log.w(TAG, "PhoneMirror update failed", it) }
        // Live mode: nothing leaves the phone except answers to Claude's questions. Just refresh the local copy.
        if (liveMode) {
            val msg = "Local copy for your AI updated · ${collected.sumOf { it.rows.size }} rows"
            prefs.raw.edit { putLong("sync_last_ok", System.currentTimeMillis()); putString("sync_last_result", msg) }
            Log.i(TAG, msg)
            return msg
        }
        val bytes = gzip(payload.toString().toByteArray())
        val conn = (URL("$url/ingest").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Content-Encoding", "gzip")
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw IllegalStateException("Relay HTTP $code: ${body.take(200)}")
            val rows = runCatching { JSONObject(body).optInt("rows") }.getOrDefault(0)
            db.syncSent().apply(lastDiffs.flatMap { it.state }, lastDiffs.flatMap { it.removed })
            val msg = "OK · $rows rows · ${bytes.size / 1024} KB"
            prefs.raw.edit {
                putLong("sync_last_ok", System.currentTimeMillis()); putString("sync_last_result", msg)
                budgetAfter?.let { (d, n) -> putString("sync_budget_day", d); putInt("sync_budget_used", n) }
                if (pending) putBoolean(app.lyfra.work.CollectorRunner.K_FULL_SYNC, false)
            }
            Log.i(TAG, msg)
            return msg
        } catch (e: Exception) {
            prefs.raw.edit { putString("sync_last_result", "Failed: ${e.message?.take(120)}") }
            throw e
        } finally { conn.disconnect() }
    }

    /** Fetch food/drink entries Claude logged since the last pull, store them, mirror to Health Connect. */
    /** Tables Claude writes. In live mode its writes run on the phone copy and are imported from there. */
    val claudeTables = listOf("intake", "goal", "note", "spend_label", "workout_log", "manual_spend", "txn_edit", "body_log", "todo")

    /** Store rows of a Claude-written table (from the relay or the phone copy) into the app's database. */
    private suspend fun store(table: String, rows: List<JSONObject>, health: app.lyfra.collectors.health.HealthCollector?) {
        if (rows.isEmpty()) return
        fun JSONObject.str(k: String) = if (!has(k) || isNull(k)) null else optString(k)
        fun JSONObject.d(k: String) = if (!has(k) || isNull(k)) null else optDouble(k)
        val plans = db.plans()
        when (table) {
            "intake" -> {
                db.intake().upsertAll(rows.map { o ->
                    app.lyfra.core.data.entity.IntakeEntity(
                        id = o.getString("id"), ts = o.getLong("ts"), localDate = o.getString("local_date"), kind = o.getString("kind"),
                        name = o.getString("name"), kcal = o.d("kcal"), waterMl = o.d("water_ml"), proteinG = o.d("protein_g"), carbsG = o.d("carbs_g"),
                        fatG = o.d("fat_g"), sugarG = o.d("sugar_g"), caffeineMg = o.d("caffeine_mg"), alcoholUnits = o.d("alcohol_units"),
                        notes = o.str("notes"), confidence = o.d("confidence"), tags = o.str("tags"), deleted = o.optInt("deleted") == 1,
                        updatedAt = o.getLong("updated_at"), fiberG = o.d("fiber_g"), sodiumMg = o.d("sodium_mg"), microsJson = o.str("micros_json"),
                    )
                })
                // Mirror anything not yet in Health Connect (also retries after the permission is granted).
                if (health != null) {
                    val pending = db.intake().pendingHealthConnect()
                    runCatching { health.writeIntake(pending) }.onSuccess { done ->
                        pending.filter { it.id in done }.forEach { db.intake().markHealthConnect(it.id, it.updatedAt) }
                    }.onFailure { Log.w(TAG, "Health Connect write failed", it) }
                }
            }
            "goal" -> {
                val local = plans.allGoals().associateBy { it.id } // newest edit wins
                plans.upsertGoals(rows.map {
                    app.lyfra.core.data.entity.GoalEntity(it.getString("id"), it.getString("metric"), it.str("category"), it.getDouble("target"),
                        it.optInt("active", 1) == 1, it.getLong("updated_at"), it.str("source"), it.str("direction"))
                }.filter { (local[it.id]?.updatedAt ?: 0) < it.updatedAt })
            }
            "note" -> plans.upsertNotes(rows.map {
                app.lyfra.core.data.entity.NoteEntity(it.getString("id"), it.getLong("ts"), it.getString("local_date"), it.optString("text"),
                    it.str("tags"), it.optInt("deleted") == 1, it.getLong("updated_at"))
            })
            "spend_label" -> {
                plans.upsertLabels(rows.map {
                    app.lyfra.core.data.entity.SpendLabelEntity(it.getString("id"), it.getString("match"), it.getString("label"),
                        it.optInt("active", 1) == 1, it.getLong("updated_at"))
                })
                Log.i(TAG, "Spend labels applied to ${txnRecorder.applyLabels()} transactions")
            }
            "manual_spend" -> for (r in rows) {
                val ref = "claude:${r.getString("id")}"
                db.txns().deleteByRef(ref)
                if (r.optInt("deleted") == 1) continue
                db.txns().insert(app.lyfra.core.data.entity.TxnEntity(
                    ts = r.getLong("ts"), localDate = r.getString("local_date"), amountPaise = r.getLong("amount_paise"), direction = "DEBIT",
                    merchantRaw = r.str("merchant"), merchantNorm = r.str("merchant") ?: r.getString("category"), vpa = null, category = r.getString("category"),
                    accountLast4 = null, channel = "CASH", balancePaise = null, refNo = null, source = "claude", sourceRef = ref,
                    rawHash = ref, duplicateOf = null, bank = null,
                ))
            }
            "txn_edit" -> {
                plans.upsertTxnEdits(rows.map {
                    app.lyfra.core.data.entity.TxnEditEntity(it.getString("id"), it.getString("local_date"), it.getLong("amount_paise"), it.str("match"),
                        it.str("category"), it.optInt("exclude") == 1, it.str("note"), it.optInt("deleted") == 1, it.getLong("updated_at"))
                })
                txnRecorder.applyLabels()
            }
            "todo" -> {
                val local = plans.allTodos().associateBy { it.id } // newest edit wins (the user may have changed it in the app)
                val fresh = rows.map { app.lyfra.notes.Todos.fromJson(it) }.filter { (local[it.id]?.updatedAt ?: 0) < it.updatedAt }
                plans.upsertTodos(fresh)
                fresh.forEach { app.lyfra.notes.Todos.scheduleReminder(ctx, db, it) }
                app.lyfra.widget.MessageWidget.refresh(ctx)
            }
            "body_log" -> plans.upsertBody(rows.map {
                app.lyfra.core.data.entity.BodyLogEntity(it.getString("id"), it.getLong("ts"), it.getString("local_date"), it.d("weight_kg"), it.d("body_fat_pct"),
                    it.d("waist_cm"), it.d("chest_cm"), it.d("arm_cm"), it.d("hip_cm"), it.d("thigh_cm"), it.str("note"), it.optInt("deleted") == 1, it.getLong("updated_at"),
                    bmi = it.d("bmi"), visceralFat = it.d("visceral_fat"), muscleKg = it.d("muscle_kg"), waterPct = it.d("water_pct"), boneKg = it.d("bone_kg"),
                    proteinPct = it.d("protein_pct"), bmrKcal = it.d("bmr_kcal"), bodyAge = it.d("body_age"), bodyScore = it.d("body_score"), idealWeightKg = it.d("ideal_weight_kg"))
            })
            "workout_log" -> plans.upsertWorkouts(rows.map {
                app.lyfra.core.data.entity.WorkoutLogEntity(it.getString("id"), it.getLong("ts"), it.getString("local_date"), it.getString("title"),
                    it.getString("exercises_json"), if (it.isNull("felt")) null else it.getInt("felt"), it.str("felt_text"),
                    if (it.isNull("duration_min")) null else it.getInt("duration_min"), it.str("notes"), it.optInt("deleted") == 1, it.getLong("updated_at"))
            })
        }
        Log.i(TAG, "$table: ${rows.size} new/changed from your AI")
    }

    /** Claude's writes ran on the phone copy: bring the changed rows into the app. */
    suspend fun importFromMirror(health: app.lyfra.collectors.health.HealthCollector?) = lock.withLock {
        for (t in claudeTables) {
            val key = "mirror_cursor_$t"
            val rows = runCatching { mirror.rowsSince(t, prefs.raw.getLong(key, 0)) }.getOrElse { emptyList() }
            if (rows.isEmpty()) continue
            store(t, rows, health)
            prefs.raw.edit { putLong(key, rows.maxOf { it.optLong("updated_at") }) }
        }
    }

    /** Legacy path: rows Claude wrote to the relay (when the phone was offline before live writes existed). */
    suspend fun pullIntake(health: app.lyfra.collectors.health.HealthCollector): Int = pullTable("intake", "intake_cursor") { store("intake", it, health) }

    private fun fetchRows(table: String, since: Long): JSONArray {
        val conn = (URL("${relayUrl ?: error("no relay")}/pull?table=$table&since=$since").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer ${deviceToken.orEmpty()}")
        }
        return try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("Relay HTTP ${conn.responseCode}")
            JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("rows")
        } finally { conn.disconnect() }
    }

    private suspend fun pullTable(table: String, key: String = "pull_cursor_$table", store: suspend (List<JSONObject>) -> Unit): Int {
        val arr = fetchRows(table, prefs.raw.getLong(key, 0))
        val rows = (0 until arr.length()).map { arr.getJSONObject(it) }
        if (rows.isNotEmpty()) {
            store(rows)
            prefs.raw.edit { putLong(key, rows.maxOf { it.getLong("updated_at") }) }
        }
        return rows.size
    }

    /** Anything Claude wrote to the relay rather than the phone (legacy / fallback). */
    suspend fun pullAll(health: app.lyfra.collectors.health.HealthCollector): Int {
        if (!configured() || liveMode) return 0 // live mode: Claude writes straight to the phone
        var n = 0
        for (t in claudeTables) n += runCatching { if (t == "intake") pullIntake(health) else pullTable(t) { store(t, it, health) } }.getOrDefault(0)
        return n
    }

    /**
     * Once: copy what the app already has (food log, goals, journal…) into the phone copy, so Claude's
     * reads and its duplicate checks see it now that they're answered from the phone.
     */
    suspend fun seedMirrorClaudeTables() = lock.withLock {
        // v2: the flag used to travel in backups, so a restored install thought its (new, empty) copy was already filled,
        // and Claude and the TV dashboard saw no food, water or tasks. Every install fills its copy once more.
        // v3: a restore onto an install that had already filled its (empty) copy left the mark set, so the AI saw only what was
        // logged after the restore. A restore now clears the mark; v3 refills installs that were restored before that fix.
        if (prefs.raw.getBoolean(SEEDED, false)) return@withLock
        val p = db.plans()
        val today = LocalDate.now(LyfraTime.ZONE)
        val rows = mapOf(
            "intake" to db.intake().fromDate(today.minusDays(400).toString()).map {
                obj("id" to it.id, "ts" to it.ts, "local_date" to it.localDate, "kind" to it.kind, "name" to it.name, "kcal" to it.kcal, "water_ml" to it.waterMl,
                    "protein_g" to it.proteinG, "carbs_g" to it.carbsG, "fat_g" to it.fatG, "sugar_g" to it.sugarG, "caffeine_mg" to it.caffeineMg,
                    "alcohol_units" to it.alcoholUnits, "notes" to it.notes, "source" to "claude", "updated_at" to it.updatedAt, "deleted" to 0,
                    "confidence" to it.confidence, "tags" to it.tags, "fiber_g" to it.fiberG, "sodium_mg" to it.sodiumMg, "micros_json" to it.microsJson)
            },
            "goal" to p.allGoals().map { obj("id" to it.id, "metric" to it.metric, "category" to it.category, "target" to it.target, "active" to if (it.active) 1 else 0, "updated_at" to it.updatedAt, "source" to it.source, "direction" to it.direction) },
            "note" to p.notesFrom("2000-01-01").map { obj("id" to it.id, "ts" to it.ts, "local_date" to it.localDate, "text" to it.text, "tags" to it.tags, "deleted" to if (it.deleted) 1 else 0, "updated_at" to it.updatedAt) },
            "spend_label" to p.allLabels().map { obj("id" to it.id, "match" to it.match, "label" to it.label, "active" to if (it.active) 1 else 0, "updated_at" to it.updatedAt) },
            "workout_log" to p.workoutsFrom("2000-01-01").map {
                obj("id" to it.id, "ts" to it.ts, "local_date" to it.localDate, "title" to it.title, "exercises_json" to it.exercisesJson, "felt" to it.felt,
                    "felt_text" to it.feltText, "duration_min" to it.durationMin, "notes" to it.notes, "deleted" to 0, "updated_at" to it.updatedAt)
            },
            "todo" to p.allTodos().map { app.lyfra.notes.Todos.toJson(it) },
            "body_log" to p.bodyFrom("2000-01-01").map {
                obj("id" to it.id, "ts" to it.ts, "local_date" to it.localDate, "weight_kg" to it.weightKg, "body_fat_pct" to it.bodyFatPct, "waist_cm" to it.waistCm,
                    "chest_cm" to it.chestCm, "arm_cm" to it.armCm, "hip_cm" to it.hipCm, "thigh_cm" to it.thighCm, "note" to it.note, "deleted" to 0, "updated_at" to it.updatedAt,
                    "bmi" to it.bmi, "visceral_fat" to it.visceralFat, "muscle_kg" to it.muscleKg, "water_pct" to it.waterPct, "bone_kg" to it.boneKg,
                    "protein_pct" to it.proteinPct, "bmr_kcal" to it.bmrKcal, "body_age" to it.bodyAge, "body_score" to it.bodyScore, "ideal_weight_kg" to it.idealWeightKg)
            },
            "txn_edit" to p.txnEdits().map {
                obj("id" to it.id, "local_date" to it.localDate, "amount_paise" to it.amountPaise, "match" to it.match, "category" to it.category,
                    "exclude" to if (it.exclude) 1 else 0, "note" to it.note, "deleted" to if (it.deleted) 1 else 0, "updated_at" to it.updatedAt)
            },
        )
        mirror.upsertRows(rows)
        // Already in the app: start importing after these.
        prefs.raw.edit {
            rows.forEach { (t, l) -> l.maxOfOrNull { it.optLong("updated_at") }?.let { putLong("mirror_cursor_$t", it) } }
            putBoolean(SEEDED, true)
        }
        Log.i(TAG, "Seeded phone copy: " + rows.entries.joinToString { "${it.key} ${it.value.size}" })
    }

    suspend fun wipeRelay(): String {
        val url = relayUrl ?: return "Relay not configured"
        val conn = (URL("$url/wipe").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer ${deviceToken.orEmpty()}")
        }
        return try {
            conn.outputStream.use { it.write("{}".toByteArray()) }
            if (conn.responseCode in 200..299) { prefs.raw.edit { putLong("sync_last_ok", 0) }; "Relay wiped" } else "Wipe failed: HTTP ${conn.responseCode}"
        } finally { conn.disconnect() }
    }

    /** Drops who-messaged-you and email subjects unless the user opted in to notification text. */
    private fun stripPersonal(json: String?): String? {
        json ?: return null
        return runCatching {
            val o = JSONObject(json)
            listOf("sender", "subject", "title", "when").forEach { o.remove(it) }
            o.toString()
        }.getOrNull()
    }

    /**
     * Nothing uploaded should say whose data it is: the owner's name becomes "[you]", e-mail
     * addresses become a generic label, and UPI handles are not uploaded at all.
     */
    private inner class Anonymiser {
        private val tokens = prefs.ownerName.orEmpty().split(Regex("\\s+")).map { it.trim() }.filter { it.length >= 3 }
        // The whole name around any part of the owner's name: catches middle names and truncations
        // ("Asha Ravi Desa"), up to two neighbouring words on each side.
        private val nameRx = tokens.takeIf { it.isNotEmpty() }?.let { t ->
            // Owner's name in any case; neighbours only if they look like names (Capitalised or ALL CAPS).
            val core = "(?i:" + t.joinToString("|") { Regex.escape(it) } + ")\\w*"
            Regex("(?:\\b(?:[A-Z][a-z]+|[A-Z]{2,})[ .]+){0,2}\\b$core\\b(?:[ .]+(?:[A-Z][a-z]+|[A-Z]{2,})\\b){0,2}")
        }
        private val emailRx = Regex("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+")
        // Name parts glued inside another word, e.g. a relative's UPI handle "ravidesai35".
        private val embeddedRx = tokens.takeIf { it.isNotEmpty() }?.let { t ->
            Regex("\\w*(?i:" + t.joinToString("|") { Regex.escape(it) } + ")\\w*")
        }

        fun text(s: String?): String? {
            if (s == null) return null
            var out = emailRx.replace(s) { "[email]" }
            nameRx?.let { out = it.replace(out, "[you]") }
            embeddedRx?.let { out = it.replace(out, "[name]") }
            return out.replace(Regex("(\\[you\\]\\s*){2,}"), "[you] ")
        }

        /** Package ids can carry a name too: "com.ownername.x" -> "com.you.x". */
        fun pkg(p: String): String = tokens.fold(p) { acc, t -> acc.replace(t.lowercase(), "you", ignoreCase = true) }

        fun calendar(name: String?): String? = when {
            name == null -> null
            '@' !in name -> text(name)
            Regex("@(gmail|googlemail|outlook|hotmail|yahoo|icloud)\\.", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "Personal calendar"
            else -> "Work calendar"
        }
    }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()


    /** The app changed Claude-writable rows (e.g. a note ticked off on the Notes tab): put them in Claude's copy now. */
    fun pushToMirror(table: String, rows: List<JSONObject>) { runCatching { mirror.upsertRows(mapOf(table to rows)) } }

    private fun obj(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }

    private suspend fun buildPayload(full: Boolean): JSONObject {
        // Scale weigh-ins from Health Connect → Body log (and the phone copy Claude reads), at most every 10 min.
        runCatching { app.lyfra.util.ScaleImport.run(ctx, db, { pushToMirror("body_log", it) }) }.onFailure { Log.w(TAG, "scale import failed", it) }
        runCatching { app.lyfra.util.ScaleShots.scan(ctx, db) }
        val an = Anonymiser()
        val now = System.currentTimeMillis()
        val today = LocalDate.now(LyfraTime.ZONE)
        fun date(daysAgo: Long) = today.minusDays(daysAgo).toString()
        val hDays = if (full) 180L else 14L
        val diffs = mutableListOf<Diff>()
        collected.clear()

        db.health().dailyFrom(date(hDays)).map {
            obj("local_date" to it.localDate, "steps" to it.steps, "active_min" to it.activeMin, "calories" to it.calories, "resting_hr" to it.restingHr,
                "hr_min" to it.hrMin, "hr_max" to it.hrMax, "hrv_ms" to it.hrvMs, "spo2_avg" to it.spo2Avg, "weight_kg" to it.weightKg, "source" to it.source)
        }.let { diffs += diff("health_daily", it, listOf("local_date"), "local_date", date(hDays)) }
        val sleepFrom = date(hDays)
        db.health().sleepFrom(sleepFrom).map {
            obj("id" to it.id, "start" to it.start, "end" to it.end, "local_date" to it.localDate, "duration_min" to it.durationMin, "deep_min" to it.deepMin,
                "light_min" to it.lightMin, "rem_min" to it.remMin, "awake_min" to it.awakeMin, "efficiency" to it.efficiency, "source" to it.source)
        }.let { diffs += diff("sleep_session", it, listOf("id"), "local_date", sleepFrom) }
        val hrFrom = now - (if (full) 30 else 2) * day
        db.health().observeHeartFromOnce(hrFrom).map { obj("hour_start" to it.hourStart, "local_date" to it.localDate, "min" to it.min, "avg" to it.avg, "max" to it.max) }
            .let { diffs += diff("heart_hourly", it, listOf("hour_start"), "hour_start", hrFrom) }
        db.health().exerciseFrom(date(hDays)).map {
            obj("id" to it.id, "type" to it.type, "title" to it.title, "start" to it.start, "end" to it.end, "local_date" to it.localDate, "calories" to it.calories, "avg_hr" to it.avgHr, "source" to it.source)
        }.let { diffs += diff("exercise_session", it, listOf("id"), "local_date", date(hDays)) }

        // Transactions: a 40-day window (full: 200) replaced each time, so recategorising and re-parsing reach the relay.
        val txFrom = now - 200 * day
        val txns = db.txns().between(txFrom, now + day)
        // Where the user was around each payment (label + coarse area from home; never coordinates).
        val locSamples = db.location().samples(now - 90 * day, now + 1)
        val places = cachedPlaces(now)
        val spots = places?.let { app.lyfra.util.Whereabouts.spendSpots(it, locSamples, txns) } ?: emptyMap()
        txns.map {
            val sp = spots[it.sourceRef]
            obj("near" to sp?.let { s -> s.spot.area?.let { a -> "${s.spot.label} ($a)" } ?: s.spot.label }, "near_min" to sp?.minutesOff,
                "source_ref" to it.sourceRef, "ts" to it.ts, "local_date" to it.localDate, "amount_paise" to it.amountPaise, "direction" to it.direction,
                "merchant_norm" to an.text(it.merchantNorm), "category" to it.category, "account_last4" to it.accountLast4, "channel" to it.channel,
                // Account balance stays on the phone: no tool needs it.
                "source" to it.source, "bank" to it.bank)
        }.let { diffs += diff("txn", it, listOf("source_ref"), "ts", txFrom) }

        val calFrom = LyfraTime.dayStart(now) - 60 * day
        db.calendar().between(calFrom, now + 31 * day).map {
            obj("id" to it.id, "start" to it.start, "end" to it.end, "local_date" to it.localDate, "title" to an.text(it.title), "all_day" to it.allDay,
                "attendee_count" to it.attendeeCount, "location" to an.text(it.location), "busy" to it.busy, "calendar_name" to an.calendar(it.calendarName), "self_status" to it.selfStatus)
        }.let { diffs += diff("calendar_event", it, listOf("id"), "start", calFrom) }

        val usageFrom = LyfraTime.dayStart(now) - (if (full) 10 else 2) * day
        val labels = AppLabels(ctx)
        db.usage().hourlyBetween(usageFrom, now + day).map {
            obj("hour_start" to it.hourStart, "package" to an.pkg(it.pkg), "app_label" to an.text(labels.label(it.pkg)), "local_date" to it.localDate, "fg_seconds" to it.fgSeconds, "launches" to it.launches)
        }.let { diffs += diff("app_usage_hourly", it, listOf("hour_start", "package"), "hour_start", usageFrom) }
        db.usage().sessionsBetween(usageFrom, now + day).map { obj("start" to it.start, "end" to it.end, "local_date" to it.localDate, "unlocks" to it.unlocks) }
            .let { diffs += diff("screen_session", it, listOf("start"), "start", usageFrom) }

        val notifFrom = now - 30 * day // unchanged rows aren't re-sent, so a fixed window is cheap
        val withText = uploadNotificationText
        db.notifications().between(notifFrom, now + 1).map {
            val allowText = withText && notif.policyFor(it.pkg) == Policy.FULL
            obj("id" to it.id, "ts" to it.ts, "local_date" to it.localDate, "package" to an.pkg(it.pkg), "app_label" to an.text(it.appLabel),
                "title" to if (allowText) an.text(it.title) else null, "text" to if (allowText) an.text(it.text) else null,
                "category" to it.category, "parsed_type" to it.parsedType,
                "parsed_json" to an.text(if (withText) it.parsedJson else stripPersonal(it.parsedJson)))
        }.let { diffs += diff("notification_event", it, listOf("id"), "ts", notifFrom) }

        db.misc().allPlaces().map { obj("name_norm" to an.text(it.nameNorm), "type" to it.type, "first_seen" to it.firstSeen, "last_seen" to it.lastSeen, "visit_count" to it.visitCount, "source" to it.source) }
            .let { diffs += diff("place", it, listOf("name_norm", "type"), null, null) }
        val insFrom = now - 60 * day
        db.insights().betweenOnce(insFrom, now + 1).map {
            obj("id" to it.id, "ts" to it.ts, "local_date" to it.localDate, "rule_id" to it.ruleId, "title" to an.text(it.title), "body" to an.text(it.body), "data_json" to it.dataJson, "user_action" to it.userAction)
        }.let { diffs += diff("insight", it, listOf("id"), "ts", insFrom) }
        db.misc().callsFrom(date(if (full) 90 else 7)).map { obj("local_date" to it.localDate, "incoming" to it.incoming, "outgoing" to it.outgoing, "missed" to it.missed, "total_min" to it.totalMin, "rejected" to it.rejected, "blocked" to it.blocked) }
            .let { diffs += diff("call_daily", it, listOf("local_date"), "local_date", date(if (full) 90 else 7)) }
        db.selfCost().recentOnce(14).map { obj("date" to it.date, "cpu_ms" to it.cpuMs, "wakeups" to it.wakeups, "events" to it.events, "net_bytes" to it.netBytes, "est_battery_pct" to it.estBatteryPct) }
            .let { diffs += diff("app_self_cost", it, listOf("date"), "date", date(13)) }
        db.misc().statesOnce().map { obj("collector" to it.collector, "last_run" to it.lastRun, "last_success" to it.lastSuccess, "last_error" to it.lastError, "rows_last_run" to it.rowsLastRun) }
            // Wind-down (app pause): last_success = last pause shown; last_error = its one-line status; rows_last_run = 1 when it can't work.
            .plus(app.lyfra.winddown.WindDown.let { w ->
                obj("collector" to "wind_down", "last_run" to null, "last_success" to w.lastShown(ctx).takeIf { it > 0 },
                    "last_error" to w.status(ctx), "rows_last_run" to if (w.problem(ctx) != null) 1 else 0)
            })
            .let { diffs += diff("collector_state", it, listOf("collector"), null, null) }

        db.batterySamples().latest()?.let { b ->
            val model = engine.model()
            val forecast = if (b.plugged != "NONE") "Charging" else ForecastText.headline(BatteryForecaster.forecast(model, now, b.level))
            diffs += diff("battery_status", listOf(obj("id" to 1, "ts" to b.ts, "level" to b.level, "plugged" to b.plugged, "forecast" to forecast,
                "screen_on_rate" to model.globalOnRate, "screen_off_rate" to model.globalOffRate)), listOf("id"), null, null)
        }

        val nightDates = (13 downTo 0).map { date(it.toLong()) }
        val nFrom = LyfraTime.dayStartOf(nightDates.first()) - day
        Rhythm.nights(nightDates, db.health().sleepFrom(nightDates.first()), db.usage().sessionsBetween(nFrom, now + day), db.batterySamples().since(nFrom)).map {
            obj("local_date" to it.date, "sleep_start" to it.sleepStart, "sleep_end" to it.sleepEnd, "last_use" to it.lastUse, "first_pickup" to it.firstPickup, "plug_in" to it.plugIn)
        }.let { diffs += diff("rhythm_night", it, listOf("local_date"), "local_date", nightDates.first()) }

        // Location: per-day minutes at home/office/elsewhere and drives. Never coordinates.
        db.location().dailyFrom(date(if (full) 90 else 14)).map {
            obj("local_date" to it.localDate, "home_min" to it.homeMin, "office_min" to it.officeMin, "elsewhere_min" to it.elsewhereMin,
                "unknown_min" to it.unknownMin, "km" to it.km, "places_visited" to it.placesVisited, "office_day" to it.officeDay, "gym_min" to it.gymMin)
        }.let { diffs += diff("location_daily", it, listOf("local_date"), "local_date", date(if (full) 90 else 14)) }
        val tripFrom = now - (if (full) 90 else 14) * day
        db.location().tripsFrom(tripFrom).filter { it.end != null && it.end!! > it.start }.map {
            obj("start" to it.start, "end" to it.end, "local_date" to it.localDate, "source" to it.source, "km" to it.km)
        }.let { diffs += diff("trip", it, listOf("start"), "start", tripFrom) }
        // Labelled stays (runs of fixes at one spot) so the assistant can see where the user was at a given time.
        val stayFrom = now - (if (full) 60 else 14) * day
        places?.let { p -> app.lyfra.collectors.location.PlaceLearner.stays(p, locSamples.filter { it.ts >= stayFrom }) }.orEmpty().map {
            obj("start" to it.start, "end" to it.end, "local_date" to LyfraTime.localDate(it.start), "label" to an.text(it.spot.label), "area" to it.spot.area)
        }.let { diffs += diff("place_stay", it, listOf("start"), "start", stayFrom) }
        db.signals().daysFrom(date(if (full) 90 else 14)).map {
            obj("local_date" to it.localDate, "mobile_mb" to it.mobileMb, "wifi_mb" to it.wifiMb, "photos" to it.photos, "media_min" to it.mediaMin,
                "headphone_min" to it.headphoneMin, "alarm_at" to it.alarmAt, "bedtime_mode_at" to it.bedtimeModeAt)
        }.let { diffs += diff("phone_daily", it, listOf("local_date"), "local_date", date(if (full) 90 else 14)) }
        db.signals().moodFrom(date(if (full) 180 else 14)).map { obj("local_date" to it.localDate, "mood" to it.mood, "ts" to it.ts) }
            .let { diffs += diff("mood_daily", it, listOf("local_date"), "local_date", date(if (full) 180 else 14)) }
        db.signals().moodLogFrom(date(if (full) 180 else 14)).map { obj("ts" to it.ts, "local_date" to it.localDate, "mood" to it.mood) }
            .let { diffs += diff("mood_log", it, listOf("ts"), "local_date", date(if (full) 180 else 14)) }
        // Weekly report cards (this week so far + recent weeks), so Claude reads the same numbers the app shows.
        runCatching {
            val data = app.lyfra.insights.DbLifeData(db)
            val thisWeek = app.lyfra.insights.WeeklyReports.weekOf(LocalDate.now(LyfraTime.ZONE))
            val weeks = if (full) 8L else 2L
            val first = thisWeek.minusWeeks(weeks - 1)
            (0 until weeks).map { first.plusWeeks(it) }.map { w ->
                obj("week_start" to w.toString(), "json" to app.lyfra.insights.WeeklyReports.build(data, w).toJson().put("coach_note", app.lyfra.util.WeeklyNote.get(ctx, w.toString()) ?: org.json.JSONObject.NULL).toString(), "updated_at" to now)
            }.let { diffs += diff("weekly_report", it, listOf("week_start"), "week_start", first.toString()) }
        }.onFailure { Log.w(TAG, "weekly report failed", it) }
        db.signals().weatherFrom(date(if (full) 120 else 14)).map {
            obj("local_date" to it.localDate, "t_max" to it.tMax, "t_min" to it.tMin, "precip_mm" to it.precipMm, "code" to it.code)
        }.let { diffs += diff("weather_daily", it, listOf("local_date"), "local_date", date(if (full) 120 else 14)) }
        db.plans().allReminders().map {
            obj("id" to it.id, "title" to it.title, "body" to it.body, "time" to it.time, "every_min" to it.everyMin, "end_time" to it.endTime,
                "days" to it.days, "date" to it.date, "skip_if" to it.skipIf, "active" to if (it.active) 1 else 0, "created_by" to it.createdBy, "updated_at" to it.updatedAt)
        }.let { diffs += diff("reminder", it, listOf("id"), null, null) }
        db.plans().recoveryFrom(date(if (full) 90 else 14)).map {
            obj("local_date" to it.localDate, "score" to it.score, "hrv_ms" to it.hrvMs, "hrv_base" to it.hrvBase, "resting_hr" to it.restingHr, "rhr_base" to it.rhrBase,
                "sleep_min" to it.sleepMin, "need_min" to it.needMin, "debt_7d_min" to it.debt7dMin, "bedtime_target" to it.bedtimeTarget)
        }.let { diffs += diff("recovery_daily", it, listOf("local_date"), "local_date", date(if (full) 90 else 14)) }
        db.plans().allGoals().map {
            obj("id" to it.id, "metric" to it.metric, "category" to it.category, "target" to it.target, "active" to if (it.active) 1 else 0,
                "updated_at" to it.updatedAt, "source" to it.source, "direction" to it.direction)
        }.let { diffs += diff("goal", it, listOf("id"), null, null) }
        db.plans().subscriptions().map {
            obj("merchant" to an.text(it.merchant), "amount_paise" to it.amountPaise, "category" to it.category, "last_paid" to it.lastPaid, "next_due" to it.nextDue, "months" to it.months)
        }.let { diffs += diff("subscription", it, listOf("merchant"), null, null) }
        lastDiffs = withinBudget(diffs)
        val tables = JSONArray()
        lastDiffs.filter { it.upserts.isNotEmpty() || it.deletes.isNotEmpty() }.forEach { d ->
            tables.put(JSONObject().put("name", d.name).put("rows", JSONArray(d.upserts)).put("deletes", JSONArray(d.deletes)))
        }
        return JSONObject().put("device", "phone").put("sent_at", now).put("tables", tables)
    }

    /** One table's changes vs what the relay already has. */
    private data class Diff(
        val name: String,
        val upserts: List<JSONObject>,
        val deletes: List<JSONObject>,
        val state: List<app.lyfra.core.data.entity.SyncSentEntity>,
        val removed: List<Pair<String, String>>,
    )

    private var lastDiffs: List<Diff> = emptyList()
    private val collected = mutableListOf<PhoneMirror.Table>()
    private var budgetAfter: Pair<String, Int>? = null

    /**
     * D1's free tier allows 100k row writes per UTC day (index updates count too). Cap what the phone
     * sends per day; rows over the cap aren't marked as sent, so later syncs pick them up.
     */
    private fun withinBudget(diffs: List<Diff>): List<Diff> {
        val day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()
        val used = if (prefs.raw.getString("sync_budget_day", null) == day) prefs.raw.getInt("sync_budget_used", 0) else 0
        var left = (DAILY_ROW_BUDGET - used).coerceAtLeast(0)
        val out = diffs.map { d ->
            val n = minOf(d.upserts.size, left)
            left -= n
            if (n == d.upserts.size) d else d.copy(upserts = d.upserts.take(n), state = d.state.take(n))
        }
        val sent = out.sumOf { it.upserts.size }
        val held = diffs.sumOf { it.upserts.size } - sent
        if (held > 0) Log.i(TAG, "Daily upload budget: sending $sent rows, $held wait for later syncs")
        budgetAfter = day to used + sent // recorded once the relay accepts the upload
        return out
    }

    /**
     * Change-only sync: compare each row's hash with what was last sent; send new/changed rows, and a
     * delete for previously sent rows (inside the window that was read) that no longer exist.
     * Cloudflare D1's free tier allows 100k row writes a day; re-sending whole windows used ~45k.
     */
    private suspend fun diff(name: String, rows: List<JSONObject>, keyCols: List<String>, sortCol: String?, windowFrom: Any?): Diff {
        collected += PhoneMirror.Table(name, rows, keyCols, sortCol, windowFrom)
        if (liveMode && name !in CLOUD_TABLES) return Diff(name, emptyList(), emptyList(), emptyList(), emptyList())
        val prev = db.syncSent().forTable(name).associateBy { it.rowKey }
        val seen = HashSet<String>()
        val upserts = mutableListOf<JSONObject>()
        val state = mutableListOf<app.lyfra.core.data.entity.SyncSentEntity>()
        for (r in rows) {
            val key = keyCols.joinToString("|") { r.opt(it).toString() }
            seen += key
            val hash = r.toString().hashCode()
            if (prev[key]?.hash == hash) continue
            upserts += r
            val keyJson = JSONObject().also { o -> keyCols.forEach { o.put(it, r.opt(it)) } }.toString()
            state += app.lyfra.core.data.entity.SyncSentEntity(name, key, hash, keyJson, sortCol?.let { r.opt(it).toString() } ?: "")
        }
        fun inWindow(v: String): Boolean {
            if (windowFrom == null) return true
            val a = v.toLongOrNull(); val b = windowFrom.toString().toLongOrNull()
            return if (a != null && b != null) a >= b else v >= windowFrom.toString()
        }
        val gone = prev.values.filter { it.rowKey !in seen && inWindow(it.sortValue) }
        return Diff(name, upserts, gone.map { JSONObject(it.keyJson) }, state, gone.map { name to it.rowKey })
    }

    companion object {
        const val TAG = "Lyfra/Sync"
        const val SEEDED = "mirror_claude_seeded_v3"
        /** Rows per UTC day; D1 counts ~2-3 writes per row with indexes, against a 100k limit. */
        const val DAILY_ROW_BUDGET = 30_000
        /** Uploaded in live mode: daily summaries Claude can use while the phone is offline. */
        val CLOUD_TABLES = setOf(
            "health_daily", "sleep_session", "call_daily", "location_daily", "phone_daily", "collector_state",
            "mood_daily", "weather_daily", "goal", "recovery_daily",
        )

        /**
         * Backup schedule; the hourly job normally syncs first. Incremental syncs are ~100 KB, so Claude stays current even on
         * mobile data (the user is off Wi-Fi most of the day). Full re-syncs wait for Wi-Fi/charging.
         */
        fun schedule(ctx: Context) {
            val c = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "relay_sync", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(3, TimeUnit.HOURS).setConstraints(c).build(),
            )
        }

        /** Quick pull of the food log (on app open). */
        fun pullNow(ctx: Context) {
            val c = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "intake_pull", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(c).setInputData(workDataOf("pull_only" to true)).build(),
            )
        }

        fun syncNow(ctx: Context, full: Boolean = false) {
            val c = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "relay_sync_now", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(c).setInputData(workDataOf("force" to true, "full" to full)).build(),
            )
        }
    }
}

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val sync: RelaySync,
    private val selfCost: SelfCostTracker,
    private val prefs: AppPrefs,
    private val health: app.lyfra.collectors.health.HealthCollector,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!sync.configured() || prefs.collectionPaused) return Result.success()
        if (inputData.getBoolean("pull_only", false)) {
            runCatching { selfCost.trackJob("intake_pull") { sync.pullAll(health) } }
            return Result.success()
        }
        val force = inputData.getBoolean("force", false)
        val charging = applicationContext.getSystemService(BatteryManager::class.java)?.isCharging ?: false
        val unmetered = applicationContext.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
        val wantFull = inputData.getBoolean("full", false) || sync.lastSync == 0L
        val full = wantFull && (charging || unmetered || force)
        if (!force && System.currentTimeMillis() - sync.lastSync < 50 * 60_000L) return Result.success()
        // Pull Claude's edits first, so a goal changed in chat isn't overwritten by the phone's older copy.
        runCatching { sync.pullAll(health) }.onFailure { Log.w(RelaySync.TAG, "Pull failed", it) }
        return try {
            selfCost.trackJob("sync") { sync.sync(full0 = full) }
            Result.success()
        } catch (e: Exception) {
            Log.w(RelaySync.TAG, "Sync failed", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

/** What people paste as a relay address, tidied: no spaces, https:// added, a connector link's /mcp/… tail and trailing slashes removed. */
fun cleanRelayUrl(raw: String): String {
    var u = raw.trim().replace(Regex("\\s+"), "")
    if (u.isEmpty()) return ""
    u = when {
        u.startsWith("https://", ignoreCase = true) -> "https://" + u.substring(8)
        u.startsWith("http://", ignoreCase = true) -> "http://" + u.substring(7)
        else -> "https://$u"
    }
    return u.replace(Regex("/mcp(/.*)?$"), "").trimEnd('/')
}

/** A pasted token without the invisible characters and spaces that chat apps add. */
fun cleanToken(raw: String): String = raw.filter { it.code in 33..126 }

/** Why this address and token can't be used, in words for the person; null when they can. */
fun relayProblem(url: String, token: String): String? {
    val u = cleanRelayUrl(url); val t = cleanToken(token)
    return when {
        u.isEmpty() -> "Type the relay's address."
        u.startsWith("http://") -> "The address must start with https://."
        u.toHttpUrlOrNull()?.let { it.host.contains('.') || it.host == "localhost" } != true -> "That doesn't look like an address. It should be like https://something.workers.dev."
        t.isEmpty() -> "Add a device token: tap Generate token, or paste the one from your own relay."
        t.length < 16 -> "That token is too short (16 characters or more)."
        else -> null
    }
}
