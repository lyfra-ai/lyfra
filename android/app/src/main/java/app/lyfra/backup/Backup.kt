package app.lyfra.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.DatabaseKeyStore
import app.lyfra.core.data.LyfraDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.time.LocalDate

/**
 * Encrypted backups to a folder you pick (e.g. Google Drive or a USB stick via the system picker).
 * The file is a SQLCipher database encrypted with YOUR backup passphrase (not this phone's key), so
 * it can be restored on a new phone. Weekly automatically, keeps the newest 4.
 */
object Backup {
    private const val TAG = "Lyfra/Backup"
    private const val PREFIX = "lyfra-backup-"
    private const val KEEP = 4

    fun folder(prefs: AppPrefs): Uri? = prefs.raw.getString("backup_tree", null)?.let(Uri::parse)
    fun setFolder(prefs: AppPrefs, uri: Uri?) = prefs.raw.edit().putString("backup_tree", uri?.toString()).apply()
    fun hasPassphrase(ctx: Context) = DatabaseKeyStore(ctx).getSecret("backup_pass") != null
    fun setPassphrase(ctx: Context, p: String) = DatabaseKeyStore(ctx).setSecret("backup_pass", p)
    fun lastBackup(prefs: AppPrefs) = prefs.raw.getLong("backup_last", 0)
    fun lastResult(prefs: AppPrefs): String? = prefs.raw.getString("backup_result", null)

    suspend fun maybeAuto(ctx: Context, db: LyfraDatabase, prefs: AppPrefs) {
        if (!hasPassphrase(ctx)) return
        if (System.currentTimeMillis() - lastBackup(prefs) < 7 * 86_400_000L) return
        run(ctx, prefs)
    }

    /** @return a short result for the UI. */
    fun run(ctx: Context, prefs: AppPrefs): String = try {
        val tree = folder(prefs)
        val pass = DatabaseKeyStore(ctx).getSecret("backup_pass") ?: error("Set a passphrase first")
        val tmp = ctx.getDatabasePath("backup-export.db")
        for (suffix in listOf("", "-wal", "-shm", "-journal")) File(tmp.path + suffix).delete()
        // Copy the live database files while holding the write lock (no one can change them mid-copy),
        // then open the copy and re-encrypt it with the backup passphrase instead of this phone's key.
        System.loadLibrary("sqlcipher")
        val key = DatabaseKeyStore(ctx).getOrCreateKey()
        val live = ctx.getDatabasePath(LyfraDatabase.NAME)
        val src = SQLiteDatabase.openDatabase(live.path, key, null, SQLiteDatabase.OPEN_READWRITE, null, null)
        try {
            src.rawQuery("PRAGMA wal_checkpoint(FULL)", arrayOf<String>()).use { it.moveToFirst() }
            src.beginTransaction()  // BEGIN EXCLUSIVE: writers wait until the copy is done
            try {
                live.copyTo(tmp, overwrite = true)
                File(live.path + "-wal").takeIf { it.exists() && it.length() > 0 }?.copyTo(File(tmp.path + "-wal"), overwrite = true)
            } finally { src.endTransaction() }
        } finally { src.close() }
        val copy = SQLiteDatabase.openDatabase(tmp.path, key, null, SQLiteDatabase.OPEN_READWRITE, null, null)
        try {
            copy.rawQuery("PRAGMA journal_mode=DELETE", arrayOf<String>()).use { it.moveToFirst() }  // folds the copied WAL in
            copy.rawQuery("SELECT count(*) FROM sqlite_master", arrayOf<String>()).use { it.moveToFirst() }
            app.lyfra.core.data.BackupExtras.write(ctx, copy)  // settings, automations, places… that live outside the database
            app.lyfra.core.data.BackupExtras.writeFiles(ctx, copy)  // chat photos and health-file pages
            copy.changePassword(pass)
        } finally { copy.close() }
        for (suffix in listOf("-wal", "-shm", "-journal")) File(tmp.path + suffix).delete()

        val cr = ctx.contentResolver
        // Date and time, so the newest backup is easy to pick when restoring.
        val name = "$PREFIX${java.time.LocalDateTime.now(app.lyfra.core.model.LyfraTime.ZONE).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))}.db"
        val where: String
        if (tree != null) {
            val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val out = DocumentsContract.createDocument(cr, dir, "application/octet-stream", name) ?: error("Couldn't create the file")
            cr.openOutputStream(out)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            prune(ctx, tree)
            where = "your chosen folder"
        } else {
            // No folder chosen: Downloads/Lyfra (no permission needed). Copy it to a computer/Drive when changing phones.
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/Lyfra")
            }
            val out = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("Couldn't create the file")
            cr.openOutputStream(out)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            where = "Downloads/Lyfra"
        }
        val size = tmp.length()
        tmp.delete()
        val msg = "Backed up ${size / 1024} KB to $where as $name"
        prefs.raw.edit().putLong("backup_last", System.currentTimeMillis()).putString("backup_result", msg).apply()
        Log.i(TAG, msg)
        msg
    } catch (e: Exception) {
        Log.w(TAG, "Backup failed", e)
        ("Backup failed: ${e.message?.take(100)}").also { prefs.raw.edit().putString("backup_result", it).apply() }
    }

    private fun prune(ctx: Context, tree: Uri) {
        val cr = ctx.contentResolver
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<Pair<String, String>>()
        cr.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) { val n = c.getString(1) ?: continue; if (n.startsWith(PREFIX)) found += c.getString(0) to n }
        }
        found.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
            runCatching { DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    /**
     * Restore: copy the chosen file next to the database; [LyfraDatabase.open] swaps it in on the
     * next start (re-encrypting it with this phone's key). The app restarts to finish.
     */
    fun stageRestore(ctx: Context, file: Uri, passphrase: String) {
        val dest = ctx.getDatabasePath(LyfraDatabase.RESTORE_FILE)
        ctx.contentResolver.openInputStream(file)!!.use { i -> dest.outputStream().use { i.copyTo(it) } }
        DatabaseKeyStore(ctx).setSecret("restore_pass", passphrase)
    }
}
