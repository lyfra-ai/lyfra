package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubRenewalsTest {
    @Test fun merchantWords() {
        assertEquals(listOf("netflix"), SubRenewals.tokens("NETFLIX COM"))
        assertEquals(listOf("spotify"), SubRenewals.tokens("Spotify India Pvt"))
        assertEquals(emptyList<String>(), SubRenewals.tokens("Google Play"))
    }

    @Test fun unusedOnlyWithEnoughHistory() {
        assertNull(SubRenewals.unusedText(SubRenewals.Use("Netflix", 40, 20)))
        assertNull(SubRenewals.unusedText(SubRenewals.Use("Netflix", 3, 60)))
        assertEquals("Netflix not opened in 34 days", SubRenewals.unusedText(SubRenewals.Use("Netflix", 34, 60)))
        assertNull(SubRenewals.unusedText(null))
    }
}
