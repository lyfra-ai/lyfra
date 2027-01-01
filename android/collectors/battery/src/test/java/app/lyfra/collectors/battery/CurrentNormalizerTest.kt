package app.lyfra.collectors.battery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrentNormalizerTest {
    @Test
    fun standardMicroAmps() {
        val cal = CurrentNormalizer.detect(List(20) { -250_000L - it * 1000 })
        assertEquals(1, cal.unitMultiplier)
        assertFalse(cal.signFlipped)
        assertEquals(-250_000L, CurrentNormalizer.normalize(-250_000L, cal))
    }

    @Test
    fun milliAmpsPositiveWhileDischarging() {
        val cal = CurrentNormalizer.detect(List(20) { 300L + it })
        assertEquals(1000, cal.unitMultiplier)
        assertTrue(cal.signFlipped)
        assertEquals(-300_000L, CurrentNormalizer.normalize(300L, cal))
    }

    @Test
    fun idleMicroAmpsNotMistakenForMilliAmps() {
        // Deep-idle samples ~8 mA mixed with screen-on ~400 mA, all in µA.
        val raws = List(10) { -8_000L } + List(10) { -400_000L }
        assertEquals(1, CurrentNormalizer.detect(raws).unitMultiplier)
    }

    @Test
    fun tooFewSamplesKeepsDefault() {
        val cal = CurrentNormalizer.detect(listOf(100L, 200L))
        assertEquals(1, cal.unitMultiplier)
        assertFalse(cal.signFlipped)
    }

    @Test
    fun zeroOrNullIsNull() {
        assertNull(CurrentNormalizer.normalize(0L, CurrentNormalizer.DEFAULT))
        assertNull(CurrentNormalizer.normalize(null, CurrentNormalizer.DEFAULT))
    }
}
