package app.lyfra.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrialTest {
    @Test fun `the same relay is recognised whatever the case or trailing slash`() {
        assertTrue(Trial.sameRelay("https://trial.example.com/", "https://Trial.example.com"))
        assertTrue(Trial.sameRelay(" https://trial.example.com ", "https://trial.example.com"))
        assertFalse(Trial.sameRelay("https://mine.example.com", "https://trial.example.com"))
        assertFalse(Trial.sameRelay(null, "https://trial.example.com"))
        assertFalse(Trial.sameRelay("", ""))
    }

    @Test fun `a build without a trial address never offers one`() {
        // Unit tests are built without TRIAL_URL, like anyone's own build.
        assertFalse(Trial.available)
        assertFalse(Trial.isTrial("https://trial.example.com"))
        assertFalse(Trial.isTrial(""))
    }

    @Test fun `the relay's answer becomes days left`() {
        assertEquals(Trial.Status("active", 9, true), Trial.parse("""{"open":true,"days":14,"state":"active","ends":1,"daysLeft":9}"""))
        assertEquals(Trial.Status("none", 0, true), Trial.parse("""{"open":true,"days":14,"state":"none"}"""))
        assertEquals(Trial.Status("ended", 0, false), Trial.parse("""{"open":false,"days":14,"state":"ended","daysLeft":0}"""))
        assertNull(Trial.parse("not json"))
        assertEquals(90, Trial.parse("""{"state":"active","daysLeft":100000}""")!!.daysLeft)
    }

    @Test fun `what the app says about a trial`() {
        assertEquals("Free trial: 9 days left.", Trial.line(Trial.Status("active", 9, true)))
        assertEquals("Free trial: 1 day left.", Trial.line(Trial.Status("active", 1, true)))
        assertEquals(Trial.ENDED, Trial.line(Trial.Status("ended", 0, true)))
        assertTrue(Trial.line(Trial.Status("active", 5, false)).contains("closed"))
        assertTrue(Trial.line(Trial.Status("none", 0, true)).contains("14 days"))
    }

    @Test fun `the trial relay can't fetch photos or health pages, or touch Do Not Disturb and app pauses`() {
        for (k in listOf("inbox_photo", "health_record_page")) { assertFalse(k, Trial.allows(k, true)); assertTrue(k, Trial.allows(k, false)) }
        for (k in listOf("inbox_list", "health_records_list", "health_profile_get", "notify", "sql", "reminder_upsert", "automation_upsert", "automation_test"))
            assertTrue(k, Trial.allows(k, true))
        for (a in listOf("dnd_on", "dnd_off", "pause_app")) { assertFalse(a, Trial.allowsAction(a, true)); assertTrue(a, Trial.allowsAction(a, false)) }
        for (a in listOf("notify", "widget")) assertTrue(a, Trial.allowsAction(a, true))
        // Every action the automation language knows is either allowed on the trial or one of the three above.
        assertEquals(setOf("dnd_on", "dnd_off", "pause_app"), app.lyfra.automation.AutoModel.ACTIONS.filterNot { Trial.allowsAction(it, true) }.toSet())
    }
}
