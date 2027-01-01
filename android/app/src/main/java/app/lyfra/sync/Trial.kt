package app.lyfra.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The free 2-week trial relay, for trying Lyfra with an AI before setting up your own relay.
 * Only exists in builds made with a trial address (BuildConfig.TRIAL_URL); otherwise [available] is false
 * and nothing in the app mentions it. The 14 days are counted by the relay, not by this phone.
 */
object Trial {
    val url: String = app.lyfra.BuildConfig.TRIAL_URL
    val available: Boolean get() = url.isNotEmpty()
    const val DAYS = 14

    /** True when [relayUrl] is the trial relay (so the app shows days left and how to move to your own). */
    fun isTrial(relayUrl: String?): Boolean = available && sameRelay(relayUrl, url)
    fun sameRelay(a: String?, b: String?): Boolean = !a.isNullOrBlank() && !b.isNullOrBlank() && a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)

    /**
     * The trial relay is shared and run by someone else, so while a phone is on it the phone itself refuses the
     * commands that would hand over files (chat photos, health-record pages) or change how the phone behaves
     * (Do Not Disturb, pausing an app). On your own relay everything is allowed.
     */
    const val REFUSED = "not available on the free trial relay"
    private val TRIAL_OFF_KINDS = setOf("inbox_photo", "health_record_page")
    private val TRIAL_OFF_ACTIONS = setOf("dnd_on", "dnd_off", "pause_app")
    /** May the relay run this command [kind]? */
    fun allows(kind: String, isTrial: Boolean): Boolean = !isTrial || kind !in TRIAL_OFF_KINDS
    /** May the relay save or try out an automation whose action is of this type? */
    fun allowsAction(actionType: String, isTrial: Boolean): Boolean = !isTrial || actionType !in TRIAL_OFF_ACTIONS

    /** [state] is "active", "ended" or "none" (this phone has not connected yet). [open] false = the trial is closed for everyone. */
    data class Status(val state: String, val daysLeft: Int, val open: Boolean)

    fun parse(json: String): Status? = runCatching {
        val o = JSONObject(json)
        Status(o.optString("state", "none"), o.optInt("daysLeft", 0).coerceIn(0, 90), o.optBoolean("open", true))
    }.getOrNull()

    /** Asks the trial relay where this phone's trial stands. Null if it can't be reached. */
    suspend fun status(token: String?): Status? = withContext(Dispatchers.IO) {
        if (!available) return@withContext null
        runCatching {
            val c = (URL("$url/trial").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000; readTimeout = 10_000
                token?.let { setRequestProperty("Authorization", "Bearer $it") }
            }
            try { if (c.responseCode == 200) parse(c.inputStream.bufferedReader().use { it.readText() }) else null } finally { c.disconnect() }
        }.getOrNull()
    }

    fun line(s: Status?): String = when {
        s == null -> "Free trial."
        s.state == "ended" -> ENDED
        !s.open -> "The free trial is closed right now. Set up your own relay to keep using Lyfra with your AI."
        s.state == "active" -> "Free trial: ${s.daysLeft} day${if (s.daysLeft == 1) "" else "s"} left."
        else -> "Free trial: $DAYS days from the first connection."
    }
    const val ENDED = "Your free trial has ended. Set up your own relay (free, about ten minutes; the install guide shows how), then type its address here, tap Generate token and Save."
}
