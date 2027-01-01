package app.lyfra.collectors.battery

import app.lyfra.collectors.battery.forecast.BatteryForecaster
import app.lyfra.core.model.BatteryPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BatteryForecasterTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val t0 = ZonedDateTime.of(2026, 11, 20, 0, 0, 0, 0, zone).toInstant().toEpochMilli()

    /** A point every time the level drops by 1% at [ratePerHour]. */
    private fun steadyDrain(start: Long, hours: Double, ratePerHour: Double, startLevel: Int, screenOn: Boolean) =
        buildList {
            val step = (hour / ratePerHour).toLong()
            var t = start
            var level = startLevel
            while (t <= start + (hours * hour).toLong() && level >= 1) {
                add(BatteryPoint(t, level, plugged = false, screenOn = screenOn))
                t += step; level--
            }
        }

    @Test
    fun constantScreenOffDrainPredictsLinearEmpty() {
        // 4 days at 2 %/h, screen always off, recharged to 100 every 48h of data.
        val pts = mutableListOf<BatteryPoint>()
        var start = t0
        repeat(4) {
            val day = steadyDrain(start, 24.0, 2.0, 100, screenOn = false)
            pts += day
            val plugTs = day.last().ts + 10 * minute
            pts += BatteryPoint(plugTs, day.last().level, plugged = true, screenOn = false)
            start = plugTs + hour
        }
        val now = start
        val model = BatteryForecaster.buildModel(pts, now, zone)
        assertEquals(2.0, model.globalOffRate, 0.15)

        // With no screen-on history at all, the forecast still mixes in the default on-fraction,
        // so check the idle (screen-off) estimate which must be ~50 h from 100%.
        val f = BatteryForecaster.forecast(model, now, 100, zone)
        val idleHours = (f.idleEmptyAt!! - now) / hour.toDouble()
        assertEquals(50.0, idleHours, 4.0)
    }

    @Test
    fun separatesScreenOnAndOffRates() {
        // Alternate 1h screen-on at 12 %/h and 3h screen-off at 1 %/h, across several days.
        val pts = mutableListOf<BatteryPoint>()
        var t = t0
        var level = 100
        repeat(5 * 6) {
            // screen-on hour: drop 12%
            repeat(12) { pts += BatteryPoint(t, level, false, true); t += 5 * minute; level-- }
            pts += BatteryPoint(t, level, false, false) // screen off event
            // screen-off 3h: drop 3%
            repeat(3) { t += hour; level--; pts += BatteryPoint(t, level, false, false) }
            if (level < 30) { pts += BatteryPoint(t + 1, level, true, false); t += 2 * hour; level = 100 }
        }
        val model = BatteryForecaster.buildModel(pts, t, zone)
        assertEquals(12.0, model.globalOnRate, 2.0)
        assertEquals(1.0, model.globalOffRate, 0.4)
    }

    @Test
    fun walkStopsAt15AndEmpty() {
        val model = BatteryForecaster.buildModel(emptyList(), t0, zone)
        val f = BatteryForecaster.forecast(model, t0, 50, zone)
        assertNotNull(f.emptyAt)
        assertNotNull(f.at15)
        assertTrue(f.at15!! < f.emptyAt!!)
        assertTrue(f.idleEmptyAt!! > f.emptyAt!!)
        // At default 1 %/h idle, 50% lasts ~50h.
        assertEquals(50.0, (f.idleEmptyAt!! - t0) / hour.toDouble(), 0.5)
    }

    @Test
    fun noAt15WhenAlreadyLow() {
        val model = BatteryForecaster.buildModel(emptyList(), t0, zone)
        assertNull(BatteryForecaster.forecast(model, t0, 12, zone).at15)
    }

    @Test
    fun gapsAreIgnored() {
        // 2 points 10 hours apart with a 20% drop (service was killed): must not teach a rate.
        val pts = listOf(BatteryPoint(t0, 90, false, false), BatteryPoint(t0 + 10 * hour, 70, false, false))
        val model = BatteryForecaster.buildModel(pts, t0 + 10 * hour, zone)
        assertEquals(BatteryForecaster.DEFAULT_OFF_RATE, model.globalOffRate, 1e-9)
        assertEquals(0.0, model.hoursOfHistory, 1e-9)
    }

    @Test
    fun learnsChargeRate() {
        val pts = (0..40).map { BatteryPoint(t0 + it * 90_000L, 50 + it, plugged = true, screenOn = false) }
        val model = BatteryForecaster.buildModel(pts, t0 + 41 * 90_000L, zone)
        // 1% per 1.5 min = 40 %/h
        assertEquals(40.0, model.chargeRatePerHour!!, 1.0)
        val full = BatteryForecaster.learnedFullAt(model, t0, 80)!!
        assertEquals(30.0, (full - t0) / minute.toDouble(), 1.0)
    }

    @Test
    fun confidenceBandBracketsEstimate() {
        // Sessions with different speeds: 2, 3, 4, 5 %/h, screen off.
        val pts = mutableListOf<BatteryPoint>()
        var start = t0
        for (rate in listOf(2.0, 3.0, 4.0, 5.0, 3.5)) {
            val s = steadyDrain(start, 8.0, rate, 100, false)
            pts += s
            pts += BatteryPoint(s.last().ts + minute, s.last().level, true, false)
            start = s.last().ts + 3 * hour
        }
        val model = BatteryForecaster.buildModel(pts, start, zone)
        assertEquals(5, model.sessionCount)
        val f = BatteryForecaster.forecast(model, start, 80, zone)
        assertTrue(f.rangeSoonestEmptyAt!! <= f.emptyAt!!)
        assertTrue(f.rangeLatestEmptyAt!! >= f.emptyAt!!)
    }

    @Test
    fun hourOfDayUsesIst() {
        val sixThirtyIst = ZonedDateTime.of(2026, 11, 30, 6, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(6, BatteryForecaster.hourOfDay(sixThirtyIst, zone))
    }
}
