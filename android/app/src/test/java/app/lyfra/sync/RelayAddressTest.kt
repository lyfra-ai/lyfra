package app.lyfra.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RelayAddressTest {
    private val token = "a".repeat(64)

    @Test fun `tidies what people paste`() {
        assertEquals("https://x.workers.dev", cleanRelayUrl("  https://x.workers.dev/  "))
        assertEquals("https://x.workers.dev", cleanRelayUrl("x.workers.dev"))
        assertEquals("https://x.workers.dev", cleanRelayUrl("Https://x.workers.dev"))
        assertEquals("https://x.workers.dev", cleanRelayUrl("https://x.workers.dev/mcp"))
        assertEquals("https://x.workers.dev", cleanRelayUrl("https://x.workers.dev/mcp/abc123"))
        assertEquals("https://x.workers.dev", cleanRelayUrl("https://x.workers .dev"))
        assertEquals("", cleanRelayUrl("   "))
    }

    @Test fun `a host that merely starts with mcp is kept`() {
        assertEquals("https://mcp-relay.x.workers.dev", cleanRelayUrl("https://mcp-relay.x.workers.dev"))
        assertEquals("https://mcp.example.com", cleanRelayUrl("https://mcp.example.com/mcp/key"))
    }

    @Test fun `tokens lose invisible characters`() {
        assertEquals("abc", cleanToken(" a\u200Bb c\n"))
        assertEquals("abc", cleanToken("\u201Cabc\u201D"))
    }

    @Test fun `says why a value cannot be used`() {
        assertNull(relayProblem("x.workers.dev", token))
        assertNull(relayProblem("https://x.workers.dev/mcp/key", " $token "))
        assertNotNull(relayProblem("", token))
        assertNotNull(relayProblem("http://x.workers.dev", token))
        assertNotNull(relayProblem("https://nodots", token))
        assertNotNull(relayProblem("https://x.workers.dev", ""))
        assertNotNull(relayProblem("https://x.workers.dev", "short"))
        assertNotNull(relayProblem("https://x.workers.dev", "\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B"))
    }
}
