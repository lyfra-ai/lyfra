package app.lyfra.reminders

import org.junit.Assert.assertEquals
import org.junit.Test

class RemindersTitleTest {
    @Test fun `a reminder the AI set says so, the user's own do not`() {
        assertEquals("AI · Drink water", Reminders.shownTitle("Drink water", "claude"))
        assertEquals("AI · Drink water", Reminders.shownTitle("AI · Drink water", "claude"))
        assertEquals("Drink water", Reminders.shownTitle("Drink water", "notes"))
        assertEquals("Drink water", Reminders.shownTitle("Drink water", null))
    }
}
