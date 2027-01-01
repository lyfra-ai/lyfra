package app.lyfra.insights

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * One line → a task: "call mom tomorrow 6pm !high #family" = title "call mom", due tomorrow, reminder 18:00,
 * high priority, tag family. Words it doesn't recognise stay in the title.
 */
object QuickAdd {
    data class Parsed(val title: String, val due: String?, val remindAt: String?, val priority: Int?, val tags: List<String>, val repeat: String?)

    private val time12 = Regex("^(\\d{1,2})(?::(\\d{2}))?(am|pm)$")
    private val time24 = Regex("^(\\d{1,2}):(\\d{2})$")

    fun parse(input: String, today: LocalDate): Parsed {
        val words = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        var due: LocalDate? = null; var time: String? = null; var pri: Int? = null; var repeat: String? = null
        val tags = mutableListOf<String>(); val keep = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val w = words[i]; val l = w.lowercase().trimEnd(',', '.')
            val next = words.getOrNull(i + 1)?.lowercase()
            when {
                l.startsWith("#") && l.length > 1 -> tags += l.drop(1)
                l in setOf("!high", "!h", "!1", "!!!") -> pri = 1
                l in setOf("!medium", "!med", "!m", "!2", "!!") -> pri = 2
                l in setOf("!low", "!l", "!3", "!") -> pri = 3
                l == "today" || l == "tonight" -> { due = today; if (l == "tonight" && time == null) time = "20:00" }
                l == "tomorrow" || l == "tmrw" || l == "tmr" -> due = today.plusDays(1)
                l == "daily" || (l == "every" && next == "day") -> { repeat = "daily"; if (l == "every") i++ }
                l == "weekly" || (l == "every" && next == "week") -> { repeat = "weekly"; if (l == "every") i++ }
                l == "at" && next != null && toTime(next) != null -> { time = toTime(next); i++ }
                toTime(l) != null && (time12.matches(l) || time24.matches(l)) -> time = toTime(l)
                weekday(l) != null -> {
                    val d = weekday(l)!!
                    var x = today.plusDays(1); while (x.dayOfWeek != d) x = x.plusDays(1); due = x
                }
                (l == "on" || l == "next") && next != null && weekday(next) != null -> {}
                else -> keep += w
            }
            i++
        }
        if ((time != null || repeat != null) && due == null) due = today
        return Parsed(keep.joinToString(" ").trim(), due?.toString(), time, pri, tags.distinct(), repeat)
    }

    private fun toTime(s: String): String? {
        time24.matchEntire(s)?.let { m ->
            val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
            return if (h in 0..23 && mi in 0..59) "%02d:%02d".format(java.util.Locale.ROOT, h, mi) else null
        }
        time12.matchEntire(s)?.let { m ->
            var h = m.groupValues[1].toInt(); val mi = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h !in 1..12 || mi !in 0..59) return null
            if (m.groupValues[3] == "pm" && h != 12) h += 12
            if (m.groupValues[3] == "am" && h == 12) h = 0
            return "%02d:%02d".format(java.util.Locale.ROOT, h, mi)
        }
        return null
    }

    private fun weekday(s: String): DayOfWeek? = DayOfWeek.entries.firstOrNull { d ->
        val n = d.name.lowercase(); s == n || s == n.take(3)
    }
}
