package app.lyfra.dashboard

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import app.lyfra.core.model.LyfraTime
import app.lyfra.sync.PhoneMirror
import app.lyfra.sync.RelaySync
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The TV dashboard: a page this phone serves on your home Wi-Fi (http://<phone>:8787). Nothing goes through the
 * internet. Off until you turn it on in Settings. Only devices on the local network are answered, and the data
 * needs the key that's in the link (after the #, so it isn't sent in the request line or logged). Read-only:
 * it reads the same copy of your data your AI reads.
 */
@Singleton
class DashboardServer @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val mirror: PhoneMirror,
    private val sync: RelaySync,
    private val db: app.lyfra.core.data.LyfraDatabase,
) {
    private val prefs = ctx.getSharedPreferences("lyfra_dashboard", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null

    var enabled: Boolean
        get() = prefs.getBoolean("on", false)
        set(v) { prefs.edit().putBoolean("on", v).apply(); ensure() }

    val key: String get() = prefs.getString("key", null) ?: newKey()

    /** A new key: links opened before stop working. */
    fun newKey(): String = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        .also { prefs.edit().putString("key", it).commit() }

    /** The link to open on the TV, or null when the phone isn't on a Wi-Fi/local network. */
    fun link(): String? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        val ip = lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress } ?: return null
        return "http://${ip.hostAddress}:$PORT/#k=$key"
    }

    val running: Boolean get() = server != null

    @Synchronized fun ensure() {
        if (!enabled) { stop(); return }
        if (server != null) return
        val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }
            .onFailure { Log.w(TAG, "couldn't start", it) }.getOrNull() ?: return
        server = s
        Thread({
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                scope.launch { runCatching { handle(c) }.onFailure { Log.w(TAG, "request failed", it) }; runCatching { c.close() } }
            }
        }, "lyfra-dashboard").apply { isDaemon = true }.start()
        Log.i(TAG, "Dashboard on port $PORT")
    }

    @Synchronized fun stop() { runCatching { server?.close() }; server = null }

    private fun handle(c: Socket) {
        c.soTimeout = 10_000
        val a = c.inetAddress
        // Home network only: anything else (a VPN, mobile data) gets nothing.
        if (!(a.isSiteLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress)) return respond(c, 403, "text/plain", "Forbidden".toByteArray())
        val input = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val line = input.readLine() ?: return
        val headers = HashMap<String, String>()
        var total = 0
        while (true) {
            val h = input.readLine() ?: break
            if (h.isEmpty()) break
            total += h.length; if (total > 16_384) return respond(c, 431, "text/plain", ByteArray(0))
            val i = h.indexOf(':'); if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
        }
        val parts = line.split(' ')
        if (parts.size < 2 || parts[0] != "GET") return respond(c, 405, "text/plain", ByteArray(0))
        when (parts[1].substringBefore('?')) {
            "/", "/index.html" -> respond(c, 200, "text/html; charset=utf-8", ctx.assets.open("dashboard/index.html").use { it.readBytes() })
            // Fonts ship with the app (SIL Open Font License), so the TV loads nothing from the internet.
            // The Lyfra logo as the tab icon (browsers also ask for /favicon.ico on their own).
            "/favicon.svg" -> respond(c, 200, "image/svg+xml", ctx.assets.open("dashboard/favicon.svg").use { it.readBytes() }, cache = true)
            "/favicon.ico", "/favicon.png", "/apple-touch-icon.png" ->
                respond(c, 200, "image/png", ctx.assets.open("dashboard/favicon.png").use { it.readBytes() }, cache = true)
            "/fonts/jetbrains-mono.woff2", "/fonts/montserrat.woff2", "/fonts/barlow-condensed-600.woff2", "/fonts/barlow-condensed-700.woff2" ->
                respond(c, 200, "font/woff2", ctx.assets.open("dashboard/" + parts[1].substringAfterLast('/')).use { it.readBytes() }, cache = true)
            "/data" -> {
                val given = headers["x-key"].orEmpty().toByteArray()
                if (!MessageDigest.isEqual(given, key.toByteArray())) return respond(c, 401, "application/json", """{"error":"key"}""".toByteArray())
                respond(c, 200, "application/json", runBlocking { data() }.toString().toByteArray())
            }
            else -> respond(c, 404, "text/plain", "Not found".toByteArray())
        }
    }

    private fun respond(c: Socket, code: Int, type: String, body: ByteArray, cache: Boolean = false) {
        val status = mapOf(200 to "OK", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 431 to "Too Large")[code] ?: "Error"
        val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: ${if (cache) "max-age=604800" else "no-store"}\r\n" +
            "X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n" +
            "Content-Security-Policy: default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'\r\n" +
            "Connection: close\r\n\r\n"
        c.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
    }

    private fun q(sql: String, vararg args: Any?): JSONArray = runCatching { mirror.query(sql, JSONArray(args.toList())) }
        .onFailure { Log.w(TAG, "query failed: ${sql.take(60)}", it) }.getOrDefault(JSONArray())

    /** Everything the page shows, straight from the data (no estimates; the page only adds up and compares). */
    private suspend fun data(): JSONObject {
        runCatching { sync.seedMirrorClaudeTables() }  // food, water, tasks… in the copy (once per install)
        runCatching { sync.refreshMirrorIfOlder(5 * 60_000L) }
        val now = System.currentTimeMillis()
        val today = LocalDate.now(LyfraTime.ZONE)
        val from = today.minusDays(371).toString()
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekMs = weekStart.atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val dayMs = today.atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val month = today.withDayOfMonth(1).toString()
        val t = today.toString(); val week1 = today.minusDays(7).toString(); val week2 = today.minusDays(14).toString()
        val spend = "SUM(CASE WHEN direction = 'DEBIT' THEN amount_paise WHEN direction = 'REFUND' THEN -amount_paise ELSE 0 END)"
        return JSONObject()
            .put("now", now).put("today", today.toString()).put("week_start", weekStart.toString())
            .put("goals", q("SELECT metric, target FROM goal WHERE active = 1 AND category IS NULL"))
            .put("health", q("SELECT local_date AS d, steps, active_min, calories, resting_hr FROM health_daily WHERE local_date >= ?", from))
            .put("sleep", q("SELECT local_date AS d, SUM(duration_min) AS m, " +
                // Bed and wake times of the main (longest) sleep, not a nap's.
                "(SELECT x.start FROM sleep_session x WHERE x.local_date = s.local_date ORDER BY x.duration_min DESC LIMIT 1) AS s, " +
                "(SELECT x.\"end\" FROM sleep_session x WHERE x.local_date = s.local_date ORDER BY x.duration_min DESC LIMIT 1) AS e " +
                "FROM sleep_session s WHERE local_date >= ? GROUP BY local_date", from))
            .put("food", q("SELECT local_date AS d, SUM(kcal) AS kcal, SUM(water_ml) AS water, SUM(protein_g) AS protein, COUNT(*) AS n FROM intake WHERE deleted = 0 AND local_date >= ? GROUP BY local_date", from))
            .put("mood", q("SELECT local_date AS d, mood FROM mood_daily WHERE local_date >= ?", from))
            .put("spend", q("SELECT local_date AS d, $spend AS p FROM txn WHERE local_date >= ? GROUP BY local_date", from))
            .put("screen", q("SELECT local_date AS d, SUM(fg_seconds) AS s FROM app_usage_hourly WHERE local_date >= ? AND package NOT IN ('com.sec.android.app.launcher','com.android.systemui','app.lyfra') GROUP BY local_date", from))
            .put("workouts", q("SELECT local_date AS d, COUNT(*) AS n FROM (SELECT local_date FROM workout_log WHERE deleted = 0 AND local_date >= ? UNION ALL SELECT local_date FROM exercise_session WHERE local_date >= ?) GROUP BY local_date", from, from))
            .put("meals", q("SELECT ts, name, kind, kcal, water_ml, protein_g, carbs_g, fat_g, fiber_g, sugar_g, sodium_mg, micros_json FROM intake WHERE deleted = 0 AND local_date = ? ORDER BY ts", today.toString()))
            .put("events", q("SELECT start, \"end\", title, all_day, location, busy, attendee_count FROM calendar_event WHERE start >= ? AND start < ? AND (self_status IS NULL OR self_status != 'declined') ORDER BY start", weekMs, weekMs + 14 * 86_400_000L))
            .put("todos", q("SELECT title, status, due_date, priority, \"repeat\", streak, best_streak, last_done, completed_at FROM todo WHERE deleted = 0 AND (status != 'done' OR completed_at >= ?) ORDER BY status = 'done', due_date IS NULL, due_date, priority IS NULL, priority, created_at DESC LIMIT 60", dayMs))
            .put("categories", q("SELECT category, $spend AS p FROM txn WHERE direction IN ('DEBIT','REFUND') AND local_date >= ? GROUP BY category HAVING p > 0 ORDER BY p DESC LIMIT 5", month))
            .put("weather", q("SELECT t_max, t_min, precip_mm, code FROM weather_daily WHERE local_date = ?", today.toString()))
            .put("battery", q("SELECT level, forecast FROM battery_status WHERE id = 1"))
            // Training
            .put("gym", runCatching { app.lyfra.util.Gym.planJson(ctx, db) }.getOrNull() ?: JSONObject.NULL)
            .put("recovery", q("SELECT score, hrv_ms, hrv_base, resting_hr, rhr_base, sleep_min, need_min, debt_7d_min, bedtime_target FROM recovery_daily WHERE local_date <= ? ORDER BY local_date DESC LIMIT 1", t))
            .put("exercise", q("SELECT type, title, start, \"end\", calories, avg_hr, local_date AS d FROM exercise_session WHERE local_date >= ? ORDER BY start DESC LIMIT 20", week1))
            .put("workout_log", q("SELECT local_date AS d, title, duration_min, felt FROM workout_log WHERE deleted = 0 AND local_date >= ? ORDER BY ts DESC LIMIT 20", week2))
            // Your day: moving around, places, calls
            .put("location", q("SELECT local_date AS d, home_min, office_min, elsewhere_min, gym_min, km, places_visited FROM location_daily WHERE local_date >= ?", week1))
            .put("trips", q("SELECT start, \"end\", km, source FROM trip WHERE local_date = ? ORDER BY start", t))
            .put("stays", q("SELECT start, \"end\", label, area FROM place_stay WHERE local_date = ? ORDER BY start", t))
            .put("calls", q("SELECT local_date AS d, incoming, outgoing, missed, total_min FROM call_daily WHERE local_date >= ?", week1))
            // Phone
            .put("apps", q("SELECT COALESCE(MAX(app_label), package) AS app, SUM(fg_seconds) AS s, SUM(launches) AS l FROM app_usage_hourly WHERE local_date = ? AND package NOT IN ('com.sec.android.app.launcher','com.android.systemui','app.lyfra') GROUP BY package ORDER BY s DESC LIMIT 7", t))
            .put("screen_hours", q("SELECT hour_start AS h, SUM(fg_seconds) AS s FROM app_usage_hourly WHERE local_date = ? AND package NOT IN ('com.sec.android.app.launcher','com.android.systemui','app.lyfra') GROUP BY hour_start ORDER BY hour_start", t))
            .put("unlocks", q("SELECT local_date AS d, SUM(unlocks) AS n FROM screen_session WHERE local_date >= ? GROUP BY local_date", week1))
            .put("notifs", q("SELECT COALESCE(MAX(app_label), package) AS app, COUNT(*) AS n FROM notification_event WHERE local_date = ? GROUP BY package ORDER BY n DESC LIMIT 6", t))
            .put("rhythm", q("SELECT local_date AS d, sleep_start, sleep_end, last_use, first_pickup FROM rhythm_night WHERE local_date >= ? ORDER BY local_date DESC LIMIT 1", week1))
            .put("phone_day", q("SELECT media_min, headphone_min, photos FROM phone_daily WHERE local_date = ?", t))
            // Money and nudges
            .put("txns", q("SELECT ts, amount_paise AS p, direction, merchant_norm AS merchant, category FROM txn WHERE local_date >= ? AND direction IN ('DEBIT','REFUND','CREDIT') ORDER BY ts DESC LIMIT 10", today.minusDays(2).toString()))
            .put("subs", q("SELECT merchant, amount_paise AS p, next_due FROM subscription WHERE next_due BETWEEN ? AND ? ORDER BY next_due LIMIT 6", t, today.plusDays(14).toString()))
            .put("insights", q("SELECT ts, title, body FROM insight WHERE local_date = ? AND rule_id NOT LIKE 'pattern:%' ORDER BY ts DESC LIMIT 6", t))
    }

    companion object { const val PORT = 8787; private const val TAG = "Lyfra/Dashboard" }
}
