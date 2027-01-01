package app.lyfra.collectors.battery

import app.lyfra.collectors.battery.selfcost.EnergyModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyModelTest {
    @Test
    fun typicalDayIsUnderBudget() {
        // 24 hourly wake-ups, 60 s CPU, 300 battery events, 1 MB network on a 5000 mAh phone.
        val mj = EnergyModel.milliJoules(cpuMs = 60_000, wakeups = 24, netBytes = 1_000_000, events = 300)
        val pct = EnergyModel.batteryPct(mj, 5000)
        assertTrue("expected < 2%, was $pct", pct < 2.0)
    }

    @Test
    fun percentMath() {
        // 5000 mAh × 3.85 V × 3.6 = 69,300 J; 693 J is 1%.
        assertEquals(1.0, EnergyModel.batteryPct(693_000.0, 5000), 1e-6)
    }
}
