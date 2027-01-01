package app.lyfra.util

import android.content.Context
import org.json.JSONObject

/**
 * How strict the user wants Claude to be as a coach, overall and optionally per area. Stored on the phone;
 * Claude reads it (get_overview / get_coach_tone) and matches it in chat, check-ins, widget and notifications.
 */
object CoachTone {
    val TONES = listOf("gentle", "default", "aggressive", "brutal")
    val AREAS = listOf("gym", "food", "money", "phone", "sleep")
    val LABEL = mapOf("gentle" to "Gentle", "default" to "Default", "aggressive" to "Aggressive", "brutal" to "Brutal")
    val ABOUT = mapOf(
        "gentle" to "Soft suggestions and lots of encouragement; rarely pushes.",
        "default" to "Kind and encouraging; a skipped gym day is accepted without pressure.",
        "aggressive" to "Pushes noticeably harder on the gym, the phone, spending and food limits; follows up while a goal is off track.",
        "brutal" to "Very strict and direct (\"no, go to the gym now\"); holds you to every target. Never insulting, and health limits still win.",
    )
    val AREA_LABEL = mapOf("gym" to "Gym & activity", "food" to "Food & water", "money" to "Money", "phone" to "Phone & screen time", "sleep" to "Sleep")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lyfra_coach", Context.MODE_PRIVATE)

    /** Humour switch: off by default. On, Claude adds light wit to its messages, at any tone. */
    fun humour(ctx: Context): Boolean = prefs(ctx).getBoolean("humour", false)
    fun setHumour(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("humour", on).putLong("set_at", System.currentTimeMillis()).apply()

    /** What kind of humour, once it's on. Cheeky and Roast me only kick in when you're slipping; wins always get warm praise. */
    val STYLES = listOf("light", "cheeky", "roast")
    val STYLE_LABEL = mapOf("light" to "Light", "cheeky" to "Cheeky", "roast" to "Roast me")
    val STYLE_ABOUT = mapOf(
        "light" to "A bit of wit and a playful line now and then.",
        "cheeky" to "Gentle teasing when you slip (a skipped walk, over budget). Wins still get warm praise.",
        "roast" to "Goes all in when you slip: skipped workouts, missed targets, eating past the plan. Wins still get warm praise.",
    )
    fun humourStyle(ctx: Context): String = prefs(ctx).getString("humour_style", "light")!!.takeIf { it in STYLES } ?: "light"
    fun setHumourStyle(ctx: Context, s: String): Boolean {
        if (s !in STYLES) return false
        prefs(ctx).edit().putString("humour_style", s).putLong("set_at", System.currentTimeMillis()).apply(); return true
    }

    fun tone(ctx: Context): String = prefs(ctx).getString("tone", "default")!!.takeIf { it in TONES } ?: "default"
    /** Per-area override, or null when the area follows the overall tone. */
    fun area(ctx: Context, area: String): String? = prefs(ctx).getString("tone_$area", null)?.takeIf { it in TONES }

    /** [area] null sets the overall tone; [tone] null clears that area's override. */
    fun set(ctx: Context, tone: String?, area: String? = null): Boolean {
        if (tone != null && tone !in TONES) return false
        if (area != null && area !in AREAS) return false
        val e = prefs(ctx).edit()
        when {
            area == null -> e.putString("tone", tone ?: "default")
            tone == null -> e.remove("tone_$area")
            else -> e.putString("tone_$area", tone)
        }
        e.putLong("set_at", System.currentTimeMillis()).apply()
        return true
    }

    fun toJson(ctx: Context): JSONObject = JSONObject().put("tone", tone(ctx)).put("humour", humour(ctx)).put("humour_style", humourStyle(ctx)).put("areas", JSONObject().also { o ->
        AREAS.forEach { a -> area(ctx, a)?.let { o.put(a, it) } }
    }).put("set_at", prefs(ctx).getLong("set_at", 0L).takeIf { it > 0 } ?: JSONObject.NULL)
}
