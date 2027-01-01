package app.lyfra.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupExtrasTest {
    @Test fun `settings come back into their own files`() {
        assertEquals("lyfra_prefs", BackupExtras.restorePrefsFile("prefs"))
        assertEquals("lyfra_automation", BackupExtras.restorePrefsFile("automation"))
    }

    @Test fun `a backup can't overwrite what belongs to this install`() {
        for (b in listOf("secrets", "install", "update", "restore", "crash", "work", "tap")) assertNull(b, BackupExtras.restorePrefsFile(b))
        for (b in listOf("", "../x", "a/b", "Secrets", "x.xml", "a b")) assertNull(b, BackupExtras.restorePrefsFile(b))
    }

    @Test fun `only the secrets a backup writes are taken back`() {
        for (s in listOf("device_token", "named_places", "backup_pass")) assertTrue(s, BackupExtras.restorableSecret(s, "value"))
        for (s in listOf("restore_pass", "db_passphrase_v1", "anything", "")) assertFalse(s, BackupExtras.restorableSecret(s, "value"))
        assertFalse(BackupExtras.restorableSecret("device_token", ""))
    }

    @Test fun `a restored relay address must be a clean https one`() {
        for (u in listOf("https://x.workers.dev", "https://relay.example.com:8443", "https://example.com/lyfra", "https://localhost"))
            assertTrue(u, BackupExtras.restorableSecret("relay_url", u))
        for (u in listOf("http://x.workers.dev", "x.workers.dev", "https://", "https://nodot", "https://x.workers.dev/", "https://user@x.workers.dev",
            "https://x.workers.dev?a=1", "https://x.workers .dev", "javascript:alert(1)", "file:///data/x", "https://x.workers.dev\nHost: evil"))
            assertFalse(u, BackupExtras.restorableSecret("relay_url", u))
    }
}
