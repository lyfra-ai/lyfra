package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Test

class GymRepsTest {
    @Test fun perSetRepsAreKept() {
        assertEquals(listOf(14, 14, 12), Gym.repsPerSet("14,14,12"))
        assertEquals(listOf(12, 12, 7, 12), Gym.repsPerSet("12,12,7+12"))
        assertEquals(listOf(4, 12, 12), Gym.repsPerSet("4+12,12"))
        assertEquals(listOf(10), Gym.repsPerSet("10"))
        assertEquals(listOf(8), Gym.repsPerSet("8-10"))
    }
}
