package app.lyfra.sync

import android.content.Context
import android.database.Cursor
import app.lyfra.core.data.DatabaseKeyStore
import dagger.hilt.android.qualifiers.ApplicationContext
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone's own copy of what Claude may read, in the relay's exact schema (the SQL files in assets/mirror are
 * the relay's migrations), already anonymised. In live mode the relay forwards each tool's read-only
 * query here instead of storing the data in the cloud. Encrypted with the app's database key.
 */
@Singleton
class PhoneMirror @Inject constructor(@ApplicationContext private val ctx: Context) {
    /** One table's rows from a sync pass, with the window they cover. */
    data class Table(val name: String, val rows: List<JSONObject>, val keys: List<String>, val sortCol: String?, val from: Any?)

    private val file get() = ctx.getDatabasePath("mirror.db")
    private var writer: SQLiteDatabase? = null
    private var reader: SQLiteDatabase? = null

    @Synchronized private fun writer(): SQLiteDatabase = writer ?: run {
        System.loadLibrary("sqlcipher")
        file.parentFile?.mkdirs()
        // A backup was restored: this copy belongs to what the phone had before, so it starts again (see LyfraDatabase.finishRestore).
        ctx.getSharedPreferences("lyfra_prefs", Context.MODE_PRIVATE).let { p ->
            if (p.getBoolean(app.lyfra.core.data.BackupExtras.MIRROR_RESET, false)) { ctx.deleteDatabase("mirror.db"); p.edit().remove(app.lyfra.core.data.BackupExtras.MIRROR_RESET).commit() }
        }
        val db = SQLiteDatabase.openOrCreateDatabase(file, DatabaseKeyStore(ctx).getOrCreateKey(), null, null, null)
        db.rawQuery("PRAGMA busy_timeout = 5000", arrayOf<String>()).use { it.moveToFirst() }
        migrate(db)
        writer = db
        db
    }

    /** Separate read-only connection for Claude's queries: it physically cannot write. */
    @Synchronized private fun reader(): SQLiteDatabase = reader ?: run {
        writer() // creates and migrates the file first
        val db = SQLiteDatabase.openDatabase(file.path, DatabaseKeyStore(ctx).getOrCreateKey(), null, SQLiteDatabase.OPEN_READONLY, null, null)
        db.rawQuery("PRAGMA query_only = 1", arrayOf<String>()).use { it.moveToFirst() }
        db.rawQuery("PRAGMA busy_timeout = 5000", arrayOf<String>()).use { it.moveToFirst() }
        reader = db
        db
    }

    private fun migrate(db: SQLiteDatabase) {
        val files = ctx.assets.list("mirror").orEmpty().filter { it.endsWith(".sql") }.sorted()
        val have = db.version
        files.forEachIndexed { i, f ->
            if (i < have) return@forEachIndexed
            val sql = ctx.assets.open("mirror/$f").bufferedReader().readText()
            db.beginTransaction()
            try {
                // Migrations are plain DDL: strip comments, split on ';'.
                sql.lines().filterNot { it.trimStart().startsWith("--") }.joinToString("\n")
                    .split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { db.execSQL(it) }
                db.version = i + 1
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
    }

    /** True until the first full pass has been written. */
    val needsFull: Boolean get() = runCatching { writer().rawQuery("SELECT COUNT(*) FROM sync_log", arrayOf<String>()).use { it.moveToFirst(); it.getLong(0) == 0L } }.getOrDefault(true)

    val lastRefresh: Long get() = runCatching { writer().rawQuery("SELECT MAX(ts) FROM sync_log", arrayOf<String>()).use { it.moveToFirst(); it.getLong(0) } }.getOrDefault(0)

    /** Replace each table's window with the fresh rows (same semantics as the relay's ingest). */
    @Synchronized fun apply(tables: List<Table>) {
        val db = writer()
        val now = System.currentTimeMillis()
        var n = 0
        db.beginTransaction()
        try {
            for (t in tables) {
                val cols = columns(db, t.name)
                if (cols.isEmpty()) continue
                if (t.sortCol != null && t.from != null) db.execSQL("DELETE FROM ${t.name} WHERE \"${t.sortCol}\" >= ?", arrayOf(t.from))
                else db.execSQL("DELETE FROM ${t.name}")
                for (r in t.rows) {
                    val use = cols.filter { r.has(it) }
                    val args = use.map { c -> r.opt(c).let { v -> if (v == JSONObject.NULL) null else if (v is Boolean) (if (v) 1 else 0) else v } }
                    db.execSQL("INSERT OR REPLACE INTO ${t.name} (${use.joinToString(",") { "\"$it\"" }}) VALUES (${use.joinToString(",") { "?" }})", args.toTypedArray())
                    n++
                }
            }
            db.execSQL("DELETE FROM sync_log")
            // "device" carries the app version, so your AI (and the developer) can see what the phone runs.
            val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
            db.execSQL("INSERT INTO sync_log (ts, device, rows, bytes) VALUES (?, ?, ?, 0)", arrayOf<Any>(now, "phone $v" + (if (app.lyfra.util.Permissions.batteryOptimizationIgnored(ctx)) "" else " bg-restricted") +
                (app.lyfra.update.Updater.lastStatus(ctx)?.let { " | update: " + it.take(140) } ?: "") +
                (app.lyfra.util.CrashLog.last(ctx)?.let { " | crash: " + it.take(200) } ?: ""), n))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private val colCache = HashMap<String, List<String>>()
    private fun columns(db: SQLiteDatabase, table: String): List<String> = colCache.getOrPut(table) {
        db.rawQuery("PRAGMA table_info($table)", arrayOf<String>()).use { c -> buildList { while (c.moveToNext()) add(c.getString(1)) } }
    }

    /** Tables your AI may write, and the only statements allowed on them. */
    private val writable = setOf("intake", "goal", "note", "spend_label", "workout_log", "manual_spend", "txn_edit", "body_log", "todo")
    private val writeRx = Regex("^\\s*(?:INSERT(?:\\s+OR\\s+(?:IGNORE|REPLACE))?\\s+INTO|UPDATE)\\s+\"?(\\w+)\"?", RegexOption.IGNORE_CASE)

    /** Claude's writes (food log, goals…), checked: only INSERT/UPDATE on [writable] tables, all in one transaction. */
    @Synchronized fun exec(statements: JSONArray) {
        val db = writer()
        val list = (0 until statements.length()).map { statements.getJSONObject(it) }
        for (st in list) {
            val sql = st.getString("sql")
            val table = writeRx.find(sql)?.groupValues?.get(1)?.lowercase()
            require(table != null && table in writable && ';' !in sql.trim().trimEnd(';')) { "statement not allowed" }
        }
        db.beginTransaction()
        try {
            for (st in list) {
                val p = st.optJSONArray("params")
                val args = Array<Any?>(p?.length() ?: 0) { i -> p!!.opt(i).let { v -> if (v == JSONObject.NULL) null else if (v is Boolean) (if (v) 1 else 0) else v } }
                db.execSQL(st.getString("sql"), args)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Rows of a Claude-written table changed after [since] (by updated_at). */
    fun rowsSince(table: String, since: Long): List<JSONObject> {
        require(table in writable)
        val out = mutableListOf<JSONObject>()
        writer().rawQuery("SELECT * FROM $table WHERE updated_at > ? ORDER BY updated_at", since).use { c ->
            while (c.moveToNext()) out += JSONObject().apply { for (i in 0 until c.columnCount) put(c.getColumnName(i), value(c, i)) }
        }
        return out
    }

    /** Insert or replace rows (seeding from the app's database). */
    @Synchronized fun upsertRows(tables: Map<String, List<JSONObject>>) {
        val db = writer()
        db.beginTransaction()
        try {
            for ((t, rows) in tables) {
                val cols = columns(db, t)
                for (r in rows) {
                    val use = cols.filter { r.has(it) }
                    db.execSQL("INSERT OR REPLACE INTO $t (${use.joinToString(",") { "\"$it\"" }}) VALUES (${use.joinToString(",") { "?" }})",
                        use.map { c -> r.opt(c).let { v -> if (v == JSONObject.NULL) null else v } }.toTypedArray())
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /**
     * Runs one SELECT for the relay. Anything else is refused (and the connection is read-only anyway).
     * A query gets [QUERY_TIMEOUT_MS] and is then cancelled, so one that never ends can't keep the reader busy;
     * WITH RECURSIVE (the easy way to write such a query, and nothing the relay's tools use) is refused outright.
     */
    fun query(sql: String, params: JSONArray?): JSONArray {
        val s = sql.trim().trimEnd(';')
        queryProblem(s)?.let { throw IllegalArgumentException(it) }
        // Numbers stay numbers; anything SQLite can't bind as it is goes in as text.
        val args = Array<Any?>(params?.length() ?: 0) { i -> params!!.opt(i).let { if (it == JSONObject.NULL) null else if (it is Number || it is String || it is Boolean) it else it.toString() } }
        val out = JSONArray()
        val cancel = android.os.CancellationSignal()
        val timer = timeouts.schedule({ cancel.cancel() }, QUERY_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        try {
            reader().query(androidx.sqlite.db.SimpleSQLiteQuery(s, args), cancel).use { c ->
                while (c.moveToNext() && out.length() < MAX_ROWS) {
                    val o = JSONObject()
                    for (i in 0 until c.columnCount) o.put(c.getColumnName(i), value(c, i))
                    out.put(o)
                }
            }
        } catch (e: android.os.OperationCanceledException) {
            throw IllegalStateException("query took longer than ${QUERY_TIMEOUT_MS / 1000} s and was stopped")
        } finally { timer.cancel(false) }
        return out
    }
    private val timeouts = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mirror-query-timeout").apply { isDaemon = true } }

    private fun value(c: Cursor, i: Int): Any = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        else -> c.getString(i)
    }

    /** Settings → wipe / turning live mode off. */
    @Synchronized fun delete() {
        writer?.close(); reader?.close(); writer = null; reader = null; colCache.clear()
        ctx.deleteDatabase("mirror.db")
    }

    companion object {
        const val MAX_ROWS = 5000
        const val QUERY_TIMEOUT_MS = 15_000L
        private val SELECT = Regex("^(select|with)\\b", RegexOption.IGNORE_CASE)
        private val RECURSIVE = Regex("\\brecursive\\b", RegexOption.IGNORE_CASE)
        /** @return null when [sql] (trimmed, no trailing ';') may run as a read query, else why not. */
        fun queryProblem(sql: String): String? = when {
            !SELECT.containsMatchIn(sql) || ';' in sql -> "only single SELECT queries"
            RECURSIVE.containsMatchIn(sql) -> "recursive queries are not allowed"
            else -> null
        }
    }
}
