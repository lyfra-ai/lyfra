package app.lyfra.util

import app.lyfra.core.data.entity.SleepSessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepNightTest {
    private fun s(id: String, date: String, start: Long, end: Long, min: Int, deep: Int = 0) =
        SleepSessionEntity(id, start, end, date, min, deep, min - deep, 0, 5, 0.9, "test")

    @Test fun `two sessions of one night are added up from first bedtime to last wake-up`() {
        val n = SleepNight.of(listOf(s("a", "2026-01-02", 1000, 5000, 467, 60), s("b", "2026-01-02", 6000, 7000, 13)), "2026-01-02")!!
        assertEquals(480, n.durationMin)
        assertEquals(1000L, n.start); assertEquals(7000L, n.end)
        assertEquals(60, n.deepMin); assertEquals(10, n.awakeMin)
    }

    @Test fun `a short second session listed last no longer stands for the night`() {
        val n = SleepNight.of(listOf(s("old", "2026-01-01", 0, 10, 400), s("a", "2026-01-02", 1000, 5000, 467), s("b", "2026-01-02", 6000, 7000, 13)), "2026-01-02")!!
        assertEquals(480, n.durationMin)
    }

    @Test fun `with nothing for the date the most recent night is used`() {
        val n = SleepNight.of(listOf(s("old", "2026-01-01", 0, 10, 400), s("old2", "2026-01-01", 20, 30, 20)), "2026-01-02")!!
        assertEquals(420, n.durationMin)
    }

    @Test fun `one session stays as it is and no sessions give nothing`() {
        val one = s("a", "2026-01-02", 1000, 5000, 467)
        assertEquals(one, SleepNight.of(listOf(one), "2026-01-02"))
        assertNull(SleepNight.of(emptyList(), "2026-01-02"))
    }
}
