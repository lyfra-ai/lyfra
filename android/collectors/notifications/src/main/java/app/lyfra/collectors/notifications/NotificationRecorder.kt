package app.lyfra.collectors.notifications

import android.content.SharedPreferences
import androidx.core.content.edit
import app.lyfra.collectors.sms.TxnRecorder
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.NotificationEventEntity
import app.lyfra.core.model.LyfraTime

/** Applies per-app policy, parses, de-duplicates re-posts, and stores. Called from the listener service. */
class NotificationRecorder(
    private val db: LyfraDatabase,
    private val txns: TxnRecorder,
    private val prefs: SharedPreferences,
) {
    private val recent = object : LinkedHashMap<String, Int>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > 400
    }

    fun policyFor(pkg: String): Policy =
        prefs.getString("notif_policy_$pkg", null)?.let { runCatching { Policy.valueOf(it) }.getOrNull() }
            ?: NotificationRegistry.defaultPolicy(pkg)

    fun setPolicy(pkg: String, policy: Policy) = prefs.edit { putString("notif_policy_$pkg", policy.name) }

    /**
     * @param key StatusBarNotification key: apps re-post the same notification as it updates
     *   (order tracking), so identical content under the same key is stored once.
     * @return true if a row was written.
     */
    suspend fun onPosted(
        pkg: String, label: String?, title: String?, text: String?, category: String?, ts: Long, key: String,
    ): Boolean {
        val policy = policyFor(pkg)
        if (policy == Policy.OFF) return false
        val contentHash = (title.orEmpty() + "\u0000" + text.orEmpty()).hashCode()
        synchronized(recent) {
            if (recent[key] == contentHash) return false
            recent[key] = contentHash
        }

        val kind = NotificationRegistry.kindOf(pkg)
        val appName = NotificationRegistry.known[pkg]?.name ?: label ?: pkg
        val parsed = NotificationParsers.parse(kind, appName, title, text)

        val (storeTitle, storeText) = when (policy) {
            Policy.FULL -> title to text
            Policy.SUBJECT -> title to text?.lineSequence()?.firstOrNull()?.take(120)
            Policy.TITLE -> title to null
            Policy.COUNT, Policy.OFF -> null to null
        }
        db.notifications().insert(
            NotificationEventEntity(
                ts = ts,
                localDate = LyfraTime.localDate(ts),
                pkg = pkg,
                appLabel = appName,
                title = storeTitle?.take(200),
                text = storeText?.take(1000),
                category = category,
                parsedType = parsed?.type,
                parsedJson = parsed?.json(),
                policy = policy.name,
            ),
        )
        parsed?.txn?.let { txns.record(it, ts, "notif:$pkg", "$title. $text", sourceKey = "$key|$title|$text") }
        parsed?.restaurant?.let {
            if (parsed.type == "OrderPlaced") TxnRecorder.recordPlace(db.misc(), it, "restaurant", ts, "notif")
        }
        return true
    }
}
