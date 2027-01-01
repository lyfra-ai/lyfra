package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Test

class VsUsualTest {
    @Test fun `percent says above, below or usual in words`() {
        assertEquals("14% below your usual", VsUsual.percent(49.0, 57.0))
        assertEquals("10% above your usual", VsUsual.percent(55.0, 50.0))
        assertEquals("your usual", VsUsual.percent(50.1, 50.0))
    }

    @Test fun `amount keeps the unit and never shows a sign`() {
        assertEquals("3 bpm above your usual", VsUsual.amount(61.0, 58.0, "bpm"))
        assertEquals("2 bpm below your usual", VsUsual.amount(56.0, 58.0, "bpm"))
        assertEquals("your usual", VsUsual.amount(58.2, 58.0, "bpm"))
    }
}
