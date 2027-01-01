package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BillDueTest {
    private val today = LocalDate.of(2026, 12, 9)
    @Test fun forms() {
        assertEquals(LocalDate.of(2026, 12, 15), BillDue.parse("15 Dec", today))
        assertEquals(LocalDate.of(2026, 12, 15), BillDue.parse("15th December", today))
        assertEquals(LocalDate.of(2026, 12, 15), BillDue.parse("Dec 15th", today))
        assertEquals(LocalDate.of(2026, 12, 15), BillDue.parse("15/12/2026", today))
        assertEquals(LocalDate.of(2026, 12, 15), BillDue.parse("15-12-26", today))
        assertEquals(LocalDate.of(2027, 1, 3), BillDue.parse("3 Jan", today))
        assertEquals(today, BillDue.parse("overdue", today))
        assertEquals(today.plusDays(1), BillDue.parse("tomorrow", today))
        assertNull(BillDue.parse("soon", today))
    }
}
