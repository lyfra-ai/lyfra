package app.lyfra.util

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Claude's short note on a week (set_weekly_note), shown on the weekly card and returned with get_weekly_report. */
object WeeklyNote {
    private const val PREFS = "lyfra_weekly_note"
    val changes = MutableStateFlow(0L)
    fun get(ctx: Context, weekStart: String): String? = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(weekStart, null)
    fun set(ctx: Context, weekStart: String, text: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply { if (text.isNullOrBlank()) remove(weekStart) else putString(weekStart, text.trim().take(600)) }.apply()
        changes.value = System.currentTimeMillis()
    }
}
