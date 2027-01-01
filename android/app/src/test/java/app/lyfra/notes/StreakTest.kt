package app.lyfra.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class StreakTest {
    @Test fun dailyStreakGrowsAndBreaks() {
        assertEquals(1, Todos.streakAfter(null, 0, "2026-12-10", "daily"))
        assertEquals(4, Todos.streakAfter("2026-12-09", 3, "2026-12-10", "daily"))
        assertEquals(3, Todos.streakAfter("2026-12-10", 3, "2026-12-10", "daily"))   // twice the same day
        assertEquals(1, Todos.streakAfter("2026-12-07", 3, "2026-12-10", "daily"))   // missed days
    }

    @Test fun weeklyStreak() {
        assertEquals(3, Todos.streakAfter("2026-12-03", 2, "2026-12-10", "weekly"))
        assertEquals(1, Todos.streakAfter("2026-11-20", 2, "2026-12-10", "weekly"))
    }
}
