package app.lyfra.update

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class UpdaterTest {
    @Test fun `a download is copied whole with its checksum`() {
        val out = ByteArrayOutputStream()
        // SHA-256 of "abc".
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Updater.copyCapped(ByteArrayInputStream("abc".toByteArray()), out, 3))
        assertArrayEquals("abc".toByteArray(), out.toByteArray())
    }

    @Test fun `a download past the cap is stopped`() {
        val out = ByteArrayOutputStream()
        assertThrows(Updater.TooBig::class.java) { Updater.copyCapped(ByteArrayInputStream(ByteArray(200_000)), out, 150_000) }
        assertEquals(true, out.size() <= 150_000)
    }

    @Test fun `only a newer build of this app is installed`() {
        assertNull(Updater.archiveProblem("app.lyfra", 6001, "app.lyfra", 6000))
        assertEquals("the download is not an app file", Updater.archiveProblem(null, 0, "app.lyfra", 6000))
        assertEquals("the download is a different app", Updater.archiveProblem("com.other", 9999, "app.lyfra", 6000))
        assertEquals("the download is not newer than this version", Updater.archiveProblem("app.lyfra", 6000, "app.lyfra", 6000))
        assertEquals("the download is not newer than this version", Updater.archiveProblem("app.lyfra", 5999, "app.lyfra", 6000))
    }
}
