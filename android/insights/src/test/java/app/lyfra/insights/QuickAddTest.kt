package app.lyfra.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class QuickAddTest {
    private val today = LocalDate.parse("2026-12-03") // a Thursday

    @Test fun everythingInOneLine() {
        val p = QuickAdd.parse("call mom tomorrow 6pm !high #family", today)
        assertEquals("call mom", p.title)
        assertEquals("2026-12-04", p.due)
        assertEquals("18:00", p.remindAt)
        assertEquals(1, p.priority)
        assertEquals(listOf("family"), p.tags)
    }

    @Test fun weekdayIsTheNextOne() {
        assertEquals("2026-12-07", QuickAdd.parse("gym on monday", today).due)
        assertEquals("2026-12-10", QuickAdd.parse("review thu", today).due) // today is Thursday → next week
        assertEquals("gym", QuickAdd.parse("gym on monday", today).title)
    }

    @Test fun timeAloneMeansToday() {
        val p = QuickAdd.parse("take meds at 9:30", today)
        assertEquals("take meds", p.title); assertEquals("2026-12-03", p.due); assertEquals("09:30", p.remindAt)
        assertEquals("00:15", QuickAdd.parse("x 12:15am", today).remindAt)
    }

    @Test fun repeatsAndPlainText() {
        val p = QuickAdd.parse("water plants every day 8am", today)
        assertEquals("water plants", p.title); assertEquals("daily", p.repeat); assertEquals("08:00", p.remindAt)
        val plain = QuickAdd.parse("buy 2 kg rice", today)
        assertEquals("buy 2 kg rice", plain.title); assertNull(plain.due); assertNull(plain.remindAt)
    }
}
