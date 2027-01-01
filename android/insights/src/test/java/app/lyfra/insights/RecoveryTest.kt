package app.lyfra.insights

import app.lyfra.core.data.entity.HealthDailyEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class RecoveryTest {
    private val d0 = LocalDate.parse("2026-11-30")
    private fun day(i: Int, hrv: Double?, rhr: Double?) =
        HealthDailyEntity(localDate = d0.minusDays(i.toLong()).toString(), steps = null, activeMin = null, calories = null, restingHr = rhr,
            hrMin = null, hrMax = null, hrvMs = hrv, spo2Avg = null, weightKg = null, source = null, updatedAt = 0)

    @Test fun normalDayScoresFifty() {
        val daily = (0..30).map { day(it, 50.0, 60.0) }.associateBy { it.localDate }
        val r = Recovery.day(d0.toString(), daily, mapOf(d0.toString() to 225), 450)
        assertEquals(50, r.hrvPart); assertEquals(50, r.rhrPart); assertEquals(50, r.sleepPart); assertEquals(50, r.score)
    }

    @Test fun goodNight() {
        val daily = (1..30).map { day(it, 50.0, 60.0) }.associateBy { it.localDate } + (d0.toString() to day(0, 62.5, 55.0))
        val r = Recovery.day(d0.toString(), daily, mapOf(d0.toString() to 450), 450)
        assertEquals(100, r.score)
        assertEquals("Ready", r.label)
    }

    @Test fun needsTwoParts() {
        val daily = mapOf(d0.toString() to day(0, 50.0, 60.0)) // no baseline
        val r = Recovery.day(d0.toString(), daily, mapOf(d0.toString() to 400), 450)
        assertNull(r.score)
    }

    @Test fun debtAndBedtime() {
        val sleep = (0..6).associate { d0.minusDays(it.toLong()).toString() to 400 }
        assertEquals(7 * 50, Recovery.debt(d0.toString(), sleep, 450))
        assertEquals("00:30", Recovery.bedtime(8 * 60, 450))
    }
}
