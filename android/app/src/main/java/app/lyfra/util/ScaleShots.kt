package app.lyfra.util

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.InboxMessageEntity
import app.lyfra.core.model.LyfraTime
import java.io.File

/**
 * Screenshots taken in the user's scale app become Chat messages for Claude: it reads every value and saves
 * them with log_body, dated by the reading shown on screen (not when the screenshot was taken). Samsung (and most phones) put the app's name in
 * the screenshot's file name, e.g. "Screenshot_20261208_091512_Zepp Life.jpg"; only those are picked up.
 * The gallery original is never touched; Lyfra's encrypted copy is deleted once Claude has handled it.
 */
object ScaleShots {
    private const val TAG = "Lyfra/ScaleShots"
    const val PREFIX = "📏 Scale screenshot"
    val DEFAULT_APPS = listOf("Zepp Life", "Mi Fitness", "Zepp")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_scale_shots", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("enabled", on).apply()
    fun apps(ctx: Context): List<String> = prefs(ctx).getString("apps", null)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: DEFAULT_APPS
    fun setApps(ctx: Context, apps: List<String>) = prefs(ctx).edit().putString("apps", apps.joinToString(",")).apply()

    /** "Screenshot_20261208_091512_Zepp Life.jpg" → true for "Zepp Life" (also matches without spaces/case). */
    fun matches(fileName: String, apps: List<String>): Boolean {
        if (!fileName.startsWith("Screenshot", ignoreCase = true)) return false
        val n = fileName.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9]"), "")
        return apps.any { a -> a.lowercase().replace(Regex("[^a-z0-9]"), "").let { it.length >= 3 && n.endsWith(it) } }
    }

    private fun granted(ctx: Context) = Permissions.granted(ctx,
        if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE)

    /** New matching screenshots → pending Chat messages. Once per screenshot. @return how many were queued. */
    suspend fun scan(ctx: Context, db: LyfraDatabase, now: Long = System.currentTimeMillis()): Int {
        if (!enabled(ctx) || !granted(ctx)) return 0
        val p = prefs(ctx)
        // First run: the last 2 days, so this morning's weigh-in isn't missed.
        val since = p.getLong("since_s", now / 1000 - 2 * 86_400)
        val apps = apps(ctx)
        val seen = p.getStringSet("seen", emptySet())!!.toMutableSet()
        var newest = since
        var queued = 0
        val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DATE_TAKEN)
        runCatching {
            ctx.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, "${MediaStore.Images.Media.DATE_ADDED} > ?",
                arrayOf(since.toString()), "${MediaStore.Images.Media.DATE_ADDED} ASC")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0); val name = c.getString(1) ?: continue; val added = c.getLong(2)
                    newest = maxOf(newest, added)
                    if (!matches(name, apps) || "$id" in seen) continue
                    val taken = c.getLong(3).takeIf { it > 0 } ?: (added * 1000)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    // A copy (shrunk, encrypted) in Lyfra's own storage; the original stays as it is.
                    val photo = runCatching { Inbox.savePhoto(ctx, uri) }.onFailure { Log.w(TAG, "copy failed", it) }.getOrNull() ?: continue
                    val app = apps.firstOrNull { matches(name, listOf(it)) } ?: "scale app"
                    // Several screenshots of one reading arrive within minutes: the first carries the instructions, the rest point at it.
                    val lastKey = "last_" + app.lowercase()
                    val first = p.getString(lastKey, null)?.split("|")?.takeIf { it.size == 2 && taken - it[1].toLong() in 0..BURST_MS }?.get(0)
                    db.plans().upsertInbox(InboxMessageEntity("scale-$id", taken, "me", text(app, taken, first), photo, "pending", null, null, null))
                    p.edit().putString(lastKey, "${first ?: "scale-$id"}|$taken").apply()
                    seen += "$id"; queued++
                }
            }
        }.onFailure { Log.w(TAG, "scan failed", it) }
        p.edit().putLong("since_s", newest).putStringSet("seen", seen.toList().takeLast(200).toSet()).apply()
        if (queued > 0) Log.i(TAG, "Queued $queued scale screenshot(s)")
        return queued
    }

    /** Screenshots of the same app this close together are one reading. */
    const val BURST_MS = 5 * 60_000L

    /** What Claude is told. The date comes from the screen itself (the app may show an older reading), never the screenshot time. */
    fun text(app: String, taken: Long, firstOfReading: String?): String {
        val at = "${LyfraTime.localDate(taken)} ${LyfraTime.clock(taken)}"
        return if (firstOfReading != null)
            "$PREFIX ($app, taken $at), another screen of the same reading as $firstOfReading: combine its values with that one into a single log_body entry. " +
                "If it only shows trend graphs or history, skip it. Lyfra deletes its copy afterwards."
        else "$PREFIX ($app, taken $at). Read the date and time of the reading shown on the screen (e.g. '8 Dec, 8:58 am'): the app may be showing an " +
            "earlier weigh-in, so never date it by when the screenshot was taken (that's only the latest it can be). If no date is shown, assume it's the " +
            "latest weigh-in before $at. Check get_body first: if that weigh-in is already there (e.g. from Health Connect), add the missing values to it " +
            "instead of making a new entry. Read every value (weight, body fat, BMI, visceral fat, muscle, water %, bone, protein %, BMR, body age, body score, " +
            "ideal weight: whatever it shows). The next few screenshots may be more screens of the same reading. Graph-only screens or anything that isn't " +
            "a weigh-in: just mark them handled. Lyfra deletes its copy afterwards."
    }

    /** After Claude handled them: drop Lyfra's copies of scale screenshots (never the gallery originals). */
    suspend fun cleanUp(ctx: Context, db: LyfraDatabase, ids: List<String>) {
        ids.mapNotNull { db.plans().inboxMessage(it) }.filter { it.text?.startsWith(PREFIX) == true && it.photo != null }.forEach { m ->
            File(File(ctx.filesDir, "inbox"), m.photo!!).delete()
            db.plans().upsertInbox(m.copy(photo = null, status = "done"))
        }
    }
}
