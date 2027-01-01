package app.lyfra.reminders

import android.app.NotificationManager
import android.content.Context
import org.json.JSONObject

/**
 * Notifications the assistant sends, each with its id so it can later be corrected or removed
 * (e.g. after a meal log is fixed). Kept for two days.
 */
object ClaudeMessages {
    private const val KEEP_MS = 2 * 86_400_000L
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_claude_msgs", Context.MODE_PRIVATE)
    private fun nid(id: String) = 6000 + (id.hashCode() and 0x3ff)

    fun notify(ctx: Context, id: String?, title: String, body: String?, kind: String?) {
        val key = id ?: "t${System.currentTimeMillis()}"
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        p.edit().apply {
            p.all.forEach { (k, v) -> if ((runCatching { JSONObject(v as String).getLong("at") }.getOrNull() ?: 0L) < now - KEEP_MS) remove(k) }
            putString(key, JSONObject().put("title", title.take(60)).put("body", body?.take(300) ?: JSONObject.NULL).put("kind", kind ?: JSONObject.NULL).put("at", now).toString())
        }.apply()
        Reminders.post(ctx, Reminders.CH_CLAUDE, nid(key), "AI · " + title.take(60), body?.take(300), kind)
    }

    /** @return true if a notification with this id was sent recently. */
    fun edit(ctx: Context, id: String, title: String?, body: String?, delete: Boolean): Boolean {
        val raw = prefs(ctx).getString(id, null) ?: return false
        val o = JSONObject(raw)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (delete) {
            nm.cancel(nid(id)); prefs(ctx).edit().remove(id).apply(); return true
        }
        val t = title ?: o.getString("title")
        val b = body ?: o.optString("body").takeIf { !o.isNull("body") }
        prefs(ctx).edit().putString(id, o.put("title", t).put("body", b ?: JSONObject.NULL).toString()).apply()
        // Re-show only if it's still in the shade, so a correction doesn't bring back one already dismissed.
        if (nm.activeNotifications.any { it.id == nid(id) }) Reminders.post(ctx, Reminders.CH_CLAUDE, nid(id), "AI · " + t + " (corrected)", b, o.optString("kind").ifEmpty { null })
        return true
    }
}
