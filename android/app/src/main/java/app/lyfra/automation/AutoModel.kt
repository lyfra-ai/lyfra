package app.lyfra.automation

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * The automation language: what Claude sends over MCP and the phone runs. Pure (no Android), so it's unit-tested.
 *
 * trigger:    {type: time, at: "HH:MM", days?} | {type: screen_on} | {type: app_open, apps: [package or app name]}
 *             | {type: arrive|leave, place} | {type: battery_below, pct} | {type: plugged} | {type: unplugged}
 *             | {type: event_start, minutes_before?, match?} | {type: event_end, match?} | {type: steps_below, steps, by: "HH:MM", days?}
 *             | {type: notification, apps?: [package or app name], match?: text in the title or text}
 * conditions: {between?: "HH:MM-HH:MM", days?, steps_below?, steps_above?, at_place?, not_at_place?, in_meeting?, charging?, battery_below?}
 * action:     {type: notify, title, body?} | {type: widget, text} | {type: dnd_on, minutes?} | {type: dnd_off} | {type: pause_app}
 * Text may use {steps} {battery} {app} {place} {time} {event}.
 */
object AutoModel {
    val TRIGGERS = setOf("time", "screen_on", "app_open", "arrive", "leave", "battery_below", "plugged", "unplugged", "event_start", "event_end", "steps_below", "notification")
    val ACTIONS = setOf("notify", "widget", "dnd_on", "dnd_off", "pause_app")
    /** Triggers the phone checks on an alarm at a known time. */
    val TIMED = setOf("time", "event_start", "event_end", "steps_below")

    private val HHMM = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$")
    private val DAYS = Regex("^(daily|weekdays|weekends|((mon|tue|wed|thu|fri|sat|sun)(,(mon|tue|wed|thu|fri|sat|sun))*))$")

    fun time(s: String): LocalTime = LocalTime.parse(s.padStart(5, '0'))

    fun dayOk(days: String?, d: LocalDate): Boolean = when (days ?: "daily") {
        "daily" -> true
        "weekdays" -> d.dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        "weekends" -> d.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        else -> d.dayOfWeek.name.take(3).lowercase() in days!!.split(",")
    }

    /** "HH:MM-HH:MM", wrapping past midnight when the end is earlier. */
    fun inWindow(window: String, t: LocalTime): Boolean {
        val (a, b) = window.split("-").map { time(it.trim()) }
        return if (a <= b) t >= a && t < b else t >= a || t < b
    }

    /** @return null when valid, else what's wrong (sent back to Claude). */
    fun validate(trigger: JSONObject, conditions: JSONObject?, action: JSONObject): String? {
        val t = trigger.optString("type")
        if (t !in TRIGGERS) return "unknown trigger type '$t'"
        when (t) {
            "time" -> if (!HHMM.matches(trigger.optString("at"))) return "time needs at: HH:MM"
            "steps_below" -> { if (!HHMM.matches(trigger.optString("by"))) return "steps_below needs by: HH:MM"; if (trigger.optInt("steps", 0) <= 0) return "steps_below needs steps" }
            "app_open" -> if ((trigger.optJSONArray("apps")?.length() ?: 0) == 0) return "app_open needs apps"
            "notification" -> if ((trigger.optJSONArray("apps")?.length() ?: 0) == 0 && trigger.optString("match").isBlank()) return "notification needs apps or match"
            "arrive", "leave" -> if (trigger.optString("place").isBlank()) return "$t needs place"
            "battery_below" -> if (trigger.optInt("pct", 0) !in 1..99) return "battery_below needs pct 1-99"
        }
        trigger.optString("days").takeIf { it.isNotEmpty() }?.let { if (!DAYS.matches(it)) return "bad days '$it'" }
        conditions?.let { c ->
            c.optString("between").takeIf { it.isNotEmpty() }?.let { w -> if (w.split("-").let { it.size != 2 || !it.all { x -> HHMM.matches(x.trim()) } }) return "between needs HH:MM-HH:MM" }
            c.optString("days").takeIf { it.isNotEmpty() }?.let { if (!DAYS.matches(it)) return "bad days '$it'" }
        }
        val a = action.optString("type")
        if (a !in ACTIONS) return "unknown action type '$a'"
        if (a == "notify" && action.optString("title").isBlank()) return "notify needs title"
        if (a == "widget" && action.optString("text").isBlank()) return "widget needs text"
        if (a == "pause_app" && t != "app_open") return "pause_app only works with an app_open trigger"
        return null
    }

    /** Next moment a timed trigger is due after [after] (event triggers are handled with the calendar). */
    fun nextFixed(trigger: JSONObject, after: ZonedDateTime): ZonedDateTime? {
        val at = when (trigger.optString("type")) { "time" -> trigger.optString("at"); "steps_below" -> trigger.optString("by"); else -> return null }
        val t = time(at)
        for (i in 0..8) {
            val d = after.toLocalDate().plusDays(i.toLong())
            if (!dayOk(trigger.optString("days").ifEmpty { null }, d)) continue
            val z = d.atTime(t).atZone(after.zone)
            if (z.isAfter(after)) return z
        }
        return null
    }

    /** What the phone knows when checking conditions. Null fields are unknown, so a condition on them doesn't hold. */
    data class State(
        val now: ZonedDateTime, val steps: Long?, val place: String?, val inMeeting: Boolean?, val charging: Boolean?, val battery: Int?,
        val app: String? = null, val event: String? = null,
    )

    fun conditionsHold(c: JSONObject?, s: State): Boolean {
        if (c == null) return true
        c.optString("between").takeIf { it.isNotEmpty() }?.let { if (!inWindow(it, s.now.toLocalTime())) return false }
        c.optString("days").takeIf { it.isNotEmpty() }?.let { if (!dayOk(it, s.now.toLocalDate())) return false }
        if (c.has("steps_below")) { if (s.steps == null || s.steps >= c.getLong("steps_below")) return false }
        if (c.has("steps_above")) { if (s.steps == null || s.steps <= c.getLong("steps_above")) return false }
        c.optString("at_place").takeIf { it.isNotEmpty() }?.let { if (!it.equals(s.place, true)) return false }
        c.optString("not_at_place").takeIf { it.isNotEmpty() }?.let { if (s.place == null || it.equals(s.place, true)) return false }
        if (c.has("in_meeting")) { if (s.inMeeting == null || s.inMeeting != c.getBoolean("in_meeting")) return false }
        if (c.has("charging")) { if (s.charging == null || s.charging != c.getBoolean("charging")) return false }
        if (c.has("battery_below")) { if (s.battery == null || s.battery >= c.getInt("battery_below")) return false }
        return true
    }

    fun fill(text: String, s: State): String = text
        .replace("{steps}", s.steps?.let { "%,d".format(it) } ?: "?")
        .replace("{battery}", s.battery?.let { "$it%" } ?: "?")
        .replace("{app}", s.app ?: "the app")
        .replace("{place}", s.place ?: "?")
        .replace("{event}", s.event ?: "the event")
        .replace("{time}", "%02d:%02d".format(java.util.Locale.ROOT, s.now.hour, s.now.minute))

    /** Does an app_open trigger match this package / app name? */
    fun appMatches(trigger: JSONObject, pkg: String, label: String?): Boolean {
        val apps = trigger.optJSONArray("apps") ?: JSONArray()
        return (0 until apps.length()).map { apps.getString(it).trim() }.any { it.equals(pkg, true) || (label != null && it.equals(label, true)) }
    }

    /**
     * Does a notification trigger match? Apps (if given) by package or name; match (if given) anywhere in title or text.
     * A rule with match text is only checked when [textAllowed]: the app is set to "Title + text" and "Let your AI see
     * notification text" is on. Otherwise whoever can save rules and read their fire counts could find out what a
     * notification said, one guessed word at a time.
     */
    fun notifMatches(trigger: JSONObject, pkg: String, label: String?, title: String?, text: String?, textAllowed: Boolean): Boolean {
        val apps = trigger.optJSONArray("apps")
        if (apps != null && apps.length() > 0 && !appMatches(trigger, pkg, label)) return false
        val m = trigger.optString("match").trim()
        if (m.isEmpty()) return true
        return textAllowed && "${title.orEmpty()}\n${text.orEmpty()}".contains(m, ignoreCase = true)
    }

    /** Most rules kept at once; each one is checked on every event, and nobody needs more. */
    const val MAX_RULES = 50
    /** @return null when a rule may be saved, else why not. Changing an existing rule is always fine. */
    fun capProblem(existing: Int, isNew: Boolean): String? =
        if (isNew && existing >= MAX_RULES) "there are already $MAX_RULES automations (the most allowed); delete one first" else null

    /** Does an event trigger match this event title (no match = any busy, timed event)? */
    fun eventMatches(trigger: JSONObject, title: String?): Boolean {
        val m = trigger.optString("match").trim()
        return m.isEmpty() || (title ?: "").contains(m, ignoreCase = true)
    }
}
