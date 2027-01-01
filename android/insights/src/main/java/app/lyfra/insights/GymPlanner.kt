package app.lyfra.insights

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Which muscle group is due today and how hard to train, from the user's own logged workouts and the
 * morning recovery score. Works with any split the user defines (push/pull/legs, upper/lower, a bro split);
 * a missed day continues the rotation instead of restarting the week. Without a split it rotates through
 * the groups the user actually trains.
 */
object GymPlanner {
    data class SplitDay(val name: String, val muscles: Set<String>)
    data class Session(val date: String, val title: String, val muscles: Set<String>)
    data class Plan(
        val day: String?, val muscles: List<String>, val intensity: String, val reasons: List<String>,
        val overdue: List<Pair<String, Long>>, val doneToday: Boolean,
    ) {
        fun toJson(): JSONObject = JSONObject().put("day", day ?: JSONObject.NULL).put("muscles", JSONArray(muscles)).put("intensity", intensity)
            .put("reasons", JSONArray(reasons)).put("done_today", doneToday)
            .put("overdue", JSONArray().apply { overdue.forEach { (m, d) -> put(JSONObject().put("muscle", m).put("days_since", d)) } })
        val headline: String get() = when {
            doneToday -> "Trained today" + (day?.let { ": $it" } ?: "")
            intensity == "rest" -> "Rest day"
            else -> (day ?: muscles.joinToString(" + ").replaceFirstChar(Char::uppercase)) + " · $intensity"
        }
    }

    /** A muscle not trained for this many days is flagged. */
    const val OVERDUE_DAYS = 8L

    private fun norm(m: String) = m.trim().lowercase()

    fun splitFromJson(s: String?): List<SplitDay> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val ms = o.getJSONArray("muscles"); SplitDay(o.getString("name"), (0 until ms.length()).map { norm(ms.getString(it)) }.toSet())
        }
    }.getOrDefault(emptyList())

    fun splitToJson(l: List<SplitDay>): String = JSONArray().apply { l.forEach { d -> put(JSONObject().put("name", d.name).put("muscles", JSONArray(d.muscles.toList()))) } }.toString()

    /** Which split day a session was (by name in the title, else by most muscles in common). */
    private fun matchDay(s: Session, split: List<SplitDay>): Int? {
        split.indexOfFirst { s.title.contains(it.name, ignoreCase = true) }.takeIf { it >= 0 }?.let { return it }
        val best = split.withIndex().maxByOrNull { (_, d) -> d.muscles.count { it in s.muscles } } ?: return null
        return best.index.takeIf { split[it].muscles.any { m -> m in s.muscles } }
    }

    /**
     * @param sessions logged workouts (oldest first or any order), muscles lower-case ("cardio" is ignored for rotation)
     * @param recoveryScore today's recovery 0–100, or null if there's none yet
     */
    fun plan(today: LocalDate, split: List<SplitDay>, sessions: List<Session>, recoveryScore: Int?, sleepDebtMin: Int?): Plan {
        val strength = sessions.map { it.copy(muscles = it.muscles.map(::norm).filter { m -> m != "cardio" && m.isNotBlank() }.toSet()) }
            .filter { it.muscles.isNotEmpty() }.sortedBy { it.date }
        val t = today.toString()
        val last = strength.lastOrNull()
        val lastDate = mutableMapOf<String, String>()
        strength.forEach { s -> s.muscles.forEach { lastDate[it] = s.date } }
        fun since(m: String) = lastDate[m]?.let { ChronoUnit.DAYS.between(LocalDate.parse(it), today) }
        val universe = if (split.isNotEmpty()) split.flatMap { it.muscles }.toSet() else lastDate.keys
        val overdue = universe.mapNotNull { m -> (since(m) ?: 99L).takeIf { it >= OVERDUE_DAYS }?.let { m to it } }.sortedByDescending { it.second }
        val reasons = mutableListOf<String>()

        // Trained already today: nothing more to plan.
        val todays = strength.filter { it.date == t }
        if (todays.isNotEmpty()) {
            val d = if (split.isNotEmpty()) matchDay(todays.last(), split)?.let { split[it].name } else null
            return Plan(d, todays.flatMap { it.muscles }.distinct(), "done", listOf("Workout already logged today."), overdue, true)
        }

        // Next in the rotation: the split day after the last one done (a missed day just continues).
        val (dayName, muscles) = if (split.isNotEmpty()) {
            val i = last?.let { matchDay(it, split) }
            val next = if (i == null) 0 else (i + 1) % split.size
            if (i != null) reasons += "Last session (${last.date}) was ${split[i].name}, so ${split[next].name} is next."
            else reasons += "Starting your split at ${split[next].name}."
            split[next].name to split[next].muscles.toList()
        } else {
            // No split: the groups you train, longest-rested first (two of them).
            val due = lastDate.keys.sortedByDescending { since(it) ?: 0L }.take(2)
            if (due.isNotEmpty()) reasons += "Longest rested of what you train: " + due.joinToString { "$it (${since(it)} days)" } + "."
            null to due
        }

        // How hard: recovery first, then recent load.
        val recentDays = strength.map { it.date }.distinct().count { ChronoUnit.DAYS.between(LocalDate.parse(it), today) in 1..3 }
        val intensity = when {
            muscles.isEmpty() -> "no plan"
            recoveryScore != null && recoveryScore < 34 -> { reasons += "Recovery is low ($recoveryScore/100)."; if (recentDays >= 3) "rest" else "light" }
            recentDays >= 3 && (recoveryScore ?: 50) < 67 -> { reasons += "Trained 3 days running; recovery $recoveryScore/100."; "rest" }
            recoveryScore != null && recoveryScore >= 67 -> { reasons += "Recovery is good ($recoveryScore/100)."; "heavy" }
            recoveryScore != null -> { reasons += "Recovery is moderate ($recoveryScore/100)."; "moderate" }
            else -> { reasons += "No recovery score yet today."; "moderate" }
        }.let { if (it == "heavy" && (sleepDebtMin ?: 0) >= 120) { reasons += "But ${sleepDebtMin!! / 60}h sleep debt this week."; "moderate" } else it }
        if (overdue.isNotEmpty()) reasons += "Not trained for a while: " + overdue.take(3).joinToString { (m, d) -> if (d >= 99) "$m (not in the log)" else "$m ($d days)" } + "."
        return Plan(dayName, muscles, intensity, reasons, overdue, false)
    }
}
