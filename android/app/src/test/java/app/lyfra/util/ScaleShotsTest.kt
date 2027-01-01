package app.lyfra.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleShotsTest {
    private val apps = ScaleShots.DEFAULT_APPS

    @Test fun samsungNamesWithTheAppMatch() {
        assertTrue(ScaleShots.matches("Screenshot_20261208_091512_Zepp Life.jpg", apps))
        assertTrue(ScaleShots.matches("Screenshot_20261208_091512_Mi Fitness.png", apps))
        assertTrue(ScaleShots.matches("Screenshot_20261208_091512_ZeppLife.jpg", listOf("zepp life")))
    }

    @Test fun otherScreenshotsAndPhotosDont() {
        assertFalse(ScaleShots.matches("Screenshot_20261208_091512_WhatsApp.jpg", apps))
        assertFalse(ScaleShots.matches("Screenshot_20261208-091512.png", apps))
        assertFalse(ScaleShots.matches("IMG_20261208_Zepp Life.jpg", apps))
    }

    @Test fun firstScreenAsksForTheOnScreenDateLaterScreensPointAtIt() {
        val first = ScaleShots.text("Zepp Life", 1_796_000_000_000, null)
        assertTrue(first.contains("date and time of the reading shown on the screen"))
        assertTrue(first.contains("never date it by when the screenshot was taken"))
        val more = ScaleShots.text("Zepp Life", 1_796_000_060_000, "scale-1")
        assertTrue(more.contains("same reading as scale-1"))
        assertTrue(more.contains("only shows trend graphs"))
    }
}
