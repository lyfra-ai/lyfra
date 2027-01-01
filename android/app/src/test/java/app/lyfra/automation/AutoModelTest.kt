package app.lyfra.automation

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AutoModelTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), ist)
    private fun j(s: String) = JSONObject(s)
    private fun state(now: String, steps: Long? = null, place: String? = null, meeting: Boolean? = null) =
        AutoModel.State(at(now), steps, place, meeting, false, 80)

    @Test fun validates() {
        assertNull(AutoModel.validate(j("""{"type":"time","at":"21:30","days":"weekdays"}"""), null, j("""{"type":"notify","title":"Wind down"}""")))
        assertEquals("time needs at: HH:MM", AutoModel.validate(j("""{"type":"time","at":"9pm"}"""), null, j("""{"type":"notify","title":"x"}""")))
        assertEquals("pause_app only works with an app_open trigger", AutoModel.validate(j("""{"type":"screen_on"}"""), null, j("""{"type":"pause_app"}""")))
        assertEquals("between needs HH:MM-HH:MM", AutoModel.validate(j("""{"type":"screen_on"}"""), j("""{"between":"22:00"}"""), j("""{"type":"dnd_off"}""")))
        assertEquals("unknown trigger type 'sunset'", AutoModel.validate(j("""{"type":"sunset"}"""), null, j("""{"type":"dnd_off"}""")))
    }

    @Test fun nextFixedRespectsDays() {
        // Friday 22:00 → next weekday 21:30 is Monday.
        val n = AutoModel.nextFixed(j("""{"type":"time","at":"21:30","days":"weekdays"}"""), at("2026-12-11T22:00"))!!
        assertEquals(at("2026-12-14T21:30"), n)
        assertEquals(at("2026-12-11T18:00"), AutoModel.nextFixed(j("""{"type":"steps_below","steps":6000,"by":"18:00"}"""), at("2026-12-11T09:00")))
    }

    @Test fun conditions() {
        val c = j("""{"between":"22:00-06:00","steps_below":5000,"not_at_place":"gym"}""")
        assertTrue(AutoModel.conditionsHold(c, state("2026-12-11T23:00", steps = 3000, place = "home")))
        assertFalse(AutoModel.conditionsHold(c, state("2026-12-11T21:00", steps = 3000, place = "home")))
        assertFalse(AutoModel.conditionsHold(c, state("2026-12-11T23:00", steps = 3000, place = "gym")))
        assertFalse("unknown steps don't satisfy a steps condition", AutoModel.conditionsHold(c, state("2026-12-11T23:00", steps = null, place = "home")))
        assertTrue(AutoModel.conditionsHold(j("""{"in_meeting":true}"""), state("2026-12-11T11:00", meeting = true)))
    }

    @Test fun fillsPlaceholdersAndMatches() {
        assertEquals("Only 3,200 steps at 18:00", AutoModel.fill("Only {steps} steps at {time}", state("2026-12-11T18:00", steps = 3200)))
        assertTrue(AutoModel.appMatches(j("""{"type":"app_open","apps":["Instagram"]}"""), "com.instagram.android", "Instagram"))
        assertTrue(AutoModel.eventMatches(j("""{"type":"event_start"}"""), "Standup"))
        assertFalse(AutoModel.eventMatches(j("""{"type":"event_start","match":"review"}"""), "Standup"))
    }

    @Test fun notificationTrigger() {
        val t = org.json.JSONObject("""{"type":"notification","apps":["Slack"],"match":"urgent"}""")
        org.junit.Assert.assertNull(AutoModel.validate(t, null, org.json.JSONObject("""{"type":"notify","title":"Slack: {app}"}""")))
        org.junit.Assert.assertTrue(AutoModel.notifMatches(t, "com.Slack", "Slack", "#ops", "URGENT: db down", true))
        org.junit.Assert.assertFalse(AutoModel.notifMatches(t, "com.Slack", "Slack", "#ops", "lunch?", true))
        org.junit.Assert.assertFalse(AutoModel.notifMatches(t, "com.whatsapp", "WhatsApp", "x", "urgent", true))
        org.junit.Assert.assertNotNull(AutoModel.validate(org.json.JSONObject("""{"type":"notification"}"""), null, org.json.JSONObject("""{"type":"notify","title":"x"}""")))
    }

    @Test fun `a rule with match text never fires where the AI may not read the text`() {
        val words = j("""{"type":"notification","apps":["Slack"],"match":"urgent"}""")
        assertFalse(AutoModel.notifMatches(words, "com.Slack", "Slack", "#ops", "URGENT: db down", false))
        assertFalse(AutoModel.notifMatches(words, "com.Slack", "Slack", null, null, false))
        assertFalse(AutoModel.notifMatches(j("""{"type":"notification","match":"otp"}"""), "com.bank", "Bank", "Your OTP is 1234", null, false))
        // A rule that only names the app still works: it never looks at the text.
        val appOnly = j("""{"type":"notification","apps":["Slack"]}""")
        assertTrue(AutoModel.notifMatches(appOnly, "com.Slack", "Slack", null, null, false))
        assertFalse(AutoModel.notifMatches(appOnly, "com.whatsapp", "WhatsApp", null, null, false))
    }

    @Test fun `a 51st rule is refused but an existing one can still be changed`() {
        assertNull(AutoModel.capProblem(49, isNew = true))
        assertEquals("there are already 50 automations (the most allowed); delete one first", AutoModel.capProblem(50, isNew = true))
        assertNull(AutoModel.capProblem(50, isNew = false))
    }
}
