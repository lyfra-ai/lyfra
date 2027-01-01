package app.lyfra.automation

import org.json.JSONObject

/** Plain-English one-liners for a rule's trigger and action (Settings list). */
object AutoText {
    private fun days(t: JSONObject) = t.optString("days").takeIf { it.isNotEmpty() && it != "daily" }?.let { " ($it)" } ?: ""
    fun trigger(t: JSONObject): String = when (t.optString("type")) {
        "time" -> "At ${t.optString("at")}${days(t)}"
        "screen_on" -> "When you pick up the phone"
        "app_open" -> "When you open ${(0 until (t.optJSONArray("apps")?.length() ?: 0)).joinToString(", ") { t.getJSONArray("apps").getString(it) }}"
        "arrive" -> "Arriving at ${t.optString("place")}"
        "leave" -> "Leaving ${t.optString("place")}"
        "battery_below" -> "Battery below ${t.optInt("pct")}%"
        "plugged" -> "When charging starts"
        "unplugged" -> "When unplugged"
        "event_start" -> (t.optInt("minutes_before", 0).takeIf { it > 0 }?.let { "$it min before " } ?: "When ") + (t.optString("match").ifEmpty { null }?.let { "\"$it\" " } ?: "a meeting ") + "starts"
        "event_end" -> "When " + (t.optString("match").ifEmpty { null }?.let { "\"$it\"" } ?: "a meeting") + " ends"
        "steps_below" -> "At ${t.optString("by")} if under ${"%,d".format(t.optLong("steps"))} steps${days(t)}"
        else -> t.optString("type")
    }
    fun action(a: JSONObject): String = when (a.optString("type")) {
        "notify" -> "notify \"${a.optString("title")}\""
        "widget" -> "widget: \"${a.optString("text").take(40)}\""
        "dnd_on" -> "do not disturb on" + (a.optInt("minutes", 0).takeIf { it > 0 }?.let { " for $it min" } ?: "")
        "dnd_off" -> "do not disturb off"
        "pause_app" -> "pause before it opens"
        else -> a.optString("type")
    }
}
