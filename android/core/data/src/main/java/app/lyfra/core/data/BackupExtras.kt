package app.lyfra.core.data

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What lives outside the database but is still yours: settings, automations, coach tone, gym plan, widget
 * messages, weekly notes, wind-down, saved places and the relay connection. A backup writes them into one
 * extra table of the (passphrase-encrypted) backup file; a restore puts them back and drops the table.
 * Backups from the older LifeLens app (prefs named lifelens_*) restore into the lyfra_* names.
 *
 * Chat photos and health-file pages are files encrypted with a key that never leaves this phone, so they
 * go into the backup decrypted (the backup file itself is encrypted with the passphrase) and are encrypted
 * again with this phone's key on restore.
 */
object BackupExtras {
    const val TABLE = "lyfra_backup_extra"
    const val FILES = "lyfra_backup_file"
    private const val KEY_PREFIX = "lyfra"
    /** Private folders of encrypted files, each with its own Keystore key ("<prefix>_<folder>_key"). */
    private val folders = listOf("inbox", "records")
    /** A database row must fit the cursor window on restore; photos are ~0.2 MB, so this only skips oddities. */
    private const val MAX_FILE = 1_800_000

    private fun enc(ctx: Context, folder: String, f: File): EncryptedFile {
        val key = MasterKey.Builder(ctx, "${KEY_PREFIX}_${folder}_key").setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedFile.Builder(ctx, f, key, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB).build()
    }

    /** Copies the photos and health-file pages into [copy], decrypted. @return how many. */
    fun writeFiles(ctx: Context, copy: SQLiteDatabase): Int {
        copy.execSQL("DROP TABLE IF EXISTS $FILES")
        copy.execSQL("CREATE TABLE $FILES (folder TEXT NOT NULL, name TEXT NOT NULL, data BLOB NOT NULL, PRIMARY KEY (folder, name))")
        var n = 0
        for (folder in folders) {
            File(ctx.filesDir, folder).listFiles().orEmpty().filter { it.isFile }.forEach { f ->
                val bytes = runCatching { enc(ctx, folder, f).openFileInput().use { it.readBytes() } }.getOrNull() ?: return@forEach
                if (bytes.size > MAX_FILE) return@forEach
                copy.execSQL("INSERT OR REPLACE INTO $FILES (folder, name, data) VALUES (?, ?, ?)", arrayOf<Any>(folder, f.name, bytes))
                n++
            }
        }
        return n
    }

    /** Puts the files back, encrypted with this phone's keys, and removes the table. @return how many. */
    fun restoreFiles(ctx: Context, db: SQLiteDatabase): Int {
        val has = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(FILES)).use { it.moveToFirst() && it.getInt(0) > 0 }
        if (!has) return 0
        var n = 0
        val names = db.rawQuery("SELECT folder, name FROM $FILES", arrayOf<String>()).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }
        for ((folder, name) in names) {
            if (folder !in folders || name.contains('/') || name.startsWith(".")) continue
            runCatching {
                val bytes = db.rawQuery("SELECT data FROM $FILES WHERE folder = ? AND name = ?", arrayOf(folder, name)).use { c -> if (c.moveToFirst()) c.getBlob(0) else null } ?: return@runCatching
                val f = File(File(ctx.filesDir, folder).apply { mkdirs() }, name)
                f.delete()
                enc(ctx, folder, f).openFileOutput().use { it.write(bytes) }
                n++
            }
        }
        db.execSQL("DROP TABLE $FILES")
        return n
    }

    /** App bookkeeping that belongs to this install, not to the user's data. */
    private val skipFiles = setOf("update", "restore", "crash", "work", "tap", "secrets", "install")
    /** Set by a restore: the AI's copy on the phone is deleted and rebuilt from the restored data when it is next opened. */
    const val MIRROR_RESET = "mirror_reset"
    private val skipKeys = setOf("backup_tree", "backup_last", "backup_result", "sync_last_result", "mirror_claude_seeded", "mirror_claude_seeded_v2", "mirror_claude_seeded_v3", MIRROR_RESET)
    /** The AI's copy of the data belongs to this install (it isn't in the backup), so neither are its bookmarks. */
    private fun skip(k: String) = k in skipKeys || k.startsWith("mirror_cursor_")
    /** Secrets (Keystore-encrypted on the phone) that travel inside the encrypted backup. */
    private val secrets = listOf("relay_url", "device_token", "named_places", "backup_pass")

    /**
     * A backup file is something a person picks and restores, so it could have been made (or changed) by someone
     * else. Restore therefore takes back only what [write] would have put there, and nothing that belongs to this
     * install: not its keys ("lyfra_secrets"), its link identity ("lyfra_install") or its update state ("lyfra_update").
     * @return the prefs file a "prefs:<base>" row may be restored into, or null to leave it out.
     */
    fun restorePrefsFile(base: String): String? = if (base in skipFiles || !Regex("^[a-z0-9_]{1,40}$").matches(base)) null else "lyfra_$base"

    /**
     * Only the secrets [write] saves come back. A relay address must look like one the app would have saved itself
     * (https://, a real host name, no spaces, sign-in part, query or trailing slash; the same rules as relayProblem
     * in the app, which this module can't call); anything else is dropped and the person sets the relay up again.
     */
    fun restorableSecret(name: String, value: String): Boolean = when {
        name !in secrets || value.isEmpty() -> false
        name == "relay_url" -> Regex("^https://[^\\s/@?#\\\\]+(/[^\\s?#\\\\]*[^\\s?#\\\\/])?$").matches(value) &&
            runCatching { java.net.URI(value).host }.getOrNull().let { h -> h != null && (h.contains('.') || h == "localhost") }
        else -> true
    }

    private fun ownName(file: String): String? {
        val n = file.removeSuffix(".xml")
        val base = when {
            n.startsWith("lyfra_") -> n.removePrefix("lyfra_")
            n.startsWith("lifelens_") -> n.removePrefix("lifelens_")
            else -> return null
        }
        return if (base in skipFiles) null else base
    }

    /** Writes settings and secrets into [copy] (the backup copy, before it's re-keyed with the passphrase). */
    fun write(ctx: Context, copy: SQLiteDatabase) {
        copy.execSQL("DROP TABLE IF EXISTS $TABLE")
        copy.execSQL("CREATE TABLE $TABLE (name TEXT PRIMARY KEY NOT NULL, json TEXT NOT NULL)")
        val dir = File(ctx.applicationInfo.dataDir, "shared_prefs")
        dir.listFiles().orEmpty().forEach { f ->
            val base = ownName(f.name) ?: return@forEach
            val prefsName = f.name.removeSuffix(".xml")
            val o = JSONObject()
            ctx.getSharedPreferences(prefsName, Context.MODE_PRIVATE).all.forEach { (k, v) ->
                if (skip(k) || v == null) return@forEach
                o.put(k, when (v) {
                    is Boolean -> JSONObject().put("t", "b").put("v", v)
                    is Int -> JSONObject().put("t", "i").put("v", v)
                    is Long -> JSONObject().put("t", "l").put("v", v)
                    is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                    is Set<*> -> JSONObject().put("t", "s").put("v", JSONArray(v.map { it.toString() }))
                    else -> JSONObject().put("t", "str").put("v", v.toString())
                })
            }
            if (o.length() > 0) copy.execSQL("INSERT OR REPLACE INTO $TABLE (name, json) VALUES (?, ?)", arrayOf("prefs:$base", o.toString()))
        }
        val store = DatabaseKeyStore(ctx)
        secrets.forEach { s -> store.getSecret(s)?.let { copy.execSQL("INSERT OR REPLACE INTO $TABLE (name, json) VALUES (?, ?)", arrayOf("secret:$s", JSONObject().put("v", it).toString())) } }
    }

    /** Puts them back from a restored backup (opened with its passphrase) and removes the table. @return how many were restored. */
    fun restore(ctx: Context, db: SQLiteDatabase): Int {
        val has = db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(TABLE)).use { it.moveToFirst() && it.getInt(0) > 0 }
        if (!has) return 0
        var n = 0
        val store = DatabaseKeyStore(ctx)
        db.rawQuery("SELECT name, json FROM $TABLE", arrayOf<String>()).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0); val o = JSONObject(c.getString(1))
                when {
                    name.startsWith("secret:") -> name.removePrefix("secret:").let { s -> o.optString("v").let { v -> if (restorableSecret(s, v)) { store.setSecret(s, v); n++ } } }
                    name.startsWith("prefs:") -> {
                        val ed = ctx.getSharedPreferences(restorePrefsFile(name.removePrefix("prefs:")) ?: continue, Context.MODE_PRIVATE).edit()
                        o.keys().forEach { k ->
                            if (skip(k)) return@forEach
                            val e = o.getJSONObject(k)
                            when (e.getString("t")) {
                                "b" -> ed.putBoolean(k, e.getBoolean("v"))
                                "i" -> ed.putInt(k, e.getInt("v"))
                                "l" -> ed.putLong(k, e.getLong("v"))
                                "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                                "s" -> ed.putStringSet(k, e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                                else -> ed.putString(k, e.getString("v"))
                            }
                        }
                        ed.commit(); n++
                    }
                }
            }
        }
        db.execSQL("DROP TABLE $TABLE")
        return n
    }
}
