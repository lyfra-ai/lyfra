package app.lyfra.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GymPlannerTest {
    private val ppl = listOf(
        GymPlanner.SplitDay("Push", setOf("chest", "shoulders", "triceps")),
        GymPlanner.SplitDay("Pull", setOf("back", "biceps")),
        GymPlanner.SplitDay("Legs", setOf("legs")),
    )
    private val today = LocalDate.parse("2026-12-03")
    private fun s(d: String, title: String, vararg m: String) = GymPlanner.Session(d, title, m.toSet())

    @Test fun continuesTheRotationAfterAMissedDay() {
        // Push on Monday, nothing Tuesday: Wednesday is Pull, not back to Push.
        val p = GymPlanner.plan(today, ppl, listOf(s("2026-12-01", "Chest & triceps", "chest", "triceps")), 80, 0)
        assertEquals("Pull", p.day)
        assertEquals("heavy", p.intensity)
    }

    @Test fun lowRecoveryMeansLightOrRest() {
        val p = GymPlanner.plan(today, ppl, listOf(s("2026-12-02", "Legs A", "legs", "cardio")), 25, 0)
        assertEquals("Push", p.day)
        assertEquals("light", p.intensity)
        val tired = GymPlanner.plan(today, ppl, listOf(s("2026-11-30", "Push", "chest"), s("2026-12-01", "Pull", "back"), s("2026-12-02", "Legs", "legs")), 50, 0)
        assertEquals("rest", tired.intensity)
    }

    @Test fun noSplitRotatesLongestRestedAndFlagsOverdue() {
        val p = GymPlanner.plan(today, emptyList(), listOf(s("2026-11-20", "Back", "back"), s("2026-12-01", "Legs", "legs"), s("2026-12-02", "Chest", "chest")), null, null)
        assertEquals("back", p.muscles.first())
        assertEquals("moderate", p.intensity)
        assertTrue(p.overdue.any { it.first == "back" && it.second == 13L })
    }

    @Test fun alreadyTrainedToday() {
        val p = GymPlanner.plan(today, ppl, listOf(s("2026-12-03", "Pull day", "back")), 70, 0)
        assertTrue(p.doneToday)
        assertEquals("Pull", p.day)
    }
}
