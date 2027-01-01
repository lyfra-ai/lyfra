package app.lyfra.util

import java.time.LocalDate
import java.time.Month

/** Turns the due date written in a bill notification ("5 Dec", "05/12/2026", "Dec 5th", "tomorrow", "overdue") into a date. */
object BillDue {
    private val months = Month.entries.associateBy { it.name.take(3).lowercase() }

    fun parse(text: String?, today: LocalDate): LocalDate? {
        val t = text?.trim()?.lowercase() ?: return null
        when (t) { "today", "overdue" -> return today; "tomorrow" -> return today.plusDays(1) }
        val parts = Regex("[a-z]+|\\d+").findAll(t).map { it.value }.filter { it !in setOf("st", "nd", "rd", "th") }.toList()
        if (parts.size < 2) return null
        val (day, month, year) = when {
            parts[0].all(Char::isDigit) && parts[1].all(Char::isDigit) -> Triple(parts[0].toInt(), parts[1].toInt(), parts.getOrNull(2)?.toIntOrNull())
            parts[0].all(Char::isDigit) -> Triple(parts[0].toInt(), months[parts[1].take(3)]?.value ?: return null, parts.getOrNull(2)?.toIntOrNull())
            else -> Triple(parts[1].toIntOrNull() ?: return null, months[parts[0].take(3)]?.value ?: return null, parts.getOrNull(2)?.toIntOrNull())
        }
        if (month !in 1..12 || day !in 1..31) return null
        val y = year?.let { if (it < 100) 2000 + it else it }
        return runCatching {
            if (y != null) LocalDate.of(y, month, day)
            else LocalDate.of(today.year, month, day).let { if (it < today.minusDays(60)) it.plusYears(1) else it }
        }.getOrNull()
    }
}
