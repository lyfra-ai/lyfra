package app.lyfra.util

/**
 * The cards on the Today page: which exist, the order they start in, and how a person's own order and hidden
 * cards are saved (two comma-separated lists in the app's settings, so they travel in backups).
 *
 * The starting order puts first what a phone gives on its own (mood, steps, sleep, screen time, money, calendar).
 * Cards that need a band, a gym plan or an AI come lower or only show once they have data.
 */
object TodayCards {
    data class Card(val id: String, val label: String, val from: String)

    const val ORDER_KEY = "today_order"
    const val HIDDEN_KEY = "today_hidden"

    val all = listOf(
        Card("connect", "Connect sleep, steps & heart", "shown until Health Connect has data"),
        Card("recovery", "Recovery", "needs a band or watch (HRV, resting heart rate)"),
        Card("goals", "Goals", "shows once you set goals"),
        Card("mood", "Mood", "you tap it"),
        Card("activity", "Activity", "steps from the phone or a band"),
        Card("sleep", "Sleep", "from Health Connect"),
        Card("heart", "Heart", "needs a band or watch"),
        Card("phone", "Phone use", "from the phone"),
        Card("money", "Money", "from bank and UPI messages"),
        Card("day", "Your day", "from your calendar"),
        Card("food", "Food & water", "logged through your AI"),
        Card("training", "Training", "gym plan and workouts"),
        Card("about", "About you", "patterns found in your data"),
        Card("weekly", "Weekly report", "shows on Sundays"),
        Card("journal", "Journal", "notes you told your AI"),
        Card("places", "Places & drives", "from location"),
        Card("notifications", "Notifications", "from the phone"),
        Card("calls", "Calls", "from the phone"),
        Card("restaurants", "Restaurants you've ordered from", "from order messages"),
    )
    private val ids = all.map { it.id }

    private fun parse(saved: String?) = saved.orEmpty().split(',').map { it.trim() }.filter { it in ids }.distinct()

    /** The saved order, with any card it doesn't mention (added in a later version) put where the starting order has it. */
    fun order(saved: String?): List<String> {
        val out = parse(saved).toMutableList()
        ids.forEachIndexed { i, id ->
            if (id in out) return@forEachIndexed
            // After the nearest earlier card of the starting order that is already placed, else at the top.
            val before = ids.take(i).lastOrNull { it in out }
            out.add(if (before == null) 0 else out.indexOf(before) + 1, id)
        }
        return out
    }

    fun hidden(saved: String?): Set<String> = parse(saved).toSet()

    /** Cards to draw, in order. */
    fun visible(order: List<String>, hidden: Set<String>) = order.filter { it !in hidden }

    /** [id] moved one place up (-1) or down (+1); unchanged at either end. */
    fun move(order: List<String>, id: String, by: Int): List<String> {
        val i = order.indexOf(id); val j = i + by
        if (i < 0 || j !in order.indices) return order
        return order.toMutableList().apply { set(i, order[j]); set(j, id) }
    }

    fun save(list: Collection<String>) = list.joinToString(",")
    fun label(id: String) = all.first { it.id == id }
}
