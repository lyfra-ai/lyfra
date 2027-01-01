package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TodayCardsTest {
    private val start = TodayCards.all.map { it.id }

    @Test fun `nothing saved gives the starting order`() {
        assertEquals(start, TodayCards.order(null))
        assertEquals(start, TodayCards.order(""))
        assertEquals(emptySet<String>(), TodayCards.hidden(null))
    }

    @Test fun `a saved order is kept and unknown or repeated names are dropped`() {
        val saved = (listOf("money", "nope", "mood", "money") + start.filter { it != "money" && it != "mood" }).joinToString(",")
        val got = TodayCards.order(saved)
        assertEquals(listOf("money", "mood"), got.take(2))
        assertEquals(start.toSet(), got.toSet())
        assertEquals(start.size, got.size)
    }

    @Test fun `a card missing from the saved order lands after its neighbour from the starting order`() {
        // Saved before "sleep" existed, with activity moved to the end.
        val saved = (start.filter { it != "sleep" && it != "activity" } + "activity").joinToString(",")
        val got = TodayCards.order(saved)
        assertEquals("sleep", got[got.indexOf("activity") + 1])
        assertEquals(start.size, got.size)
    }

    @Test fun `a missing first card goes to the top`() {
        assertEquals("connect", TodayCards.order(start.drop(1).reversed().joinToString(",")).first())
    }

    @Test fun `moving swaps neighbours and stops at the ends`() {
        val o = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), TodayCards.move(o, "b", -1))
        assertEquals(listOf("a", "c", "b"), TodayCards.move(o, "b", 1))
        assertEquals(o, TodayCards.move(o, "a", -1))
        assertEquals(o, TodayCards.move(o, "c", 1))
        assertEquals(o, TodayCards.move(o, "zzz", 1))
    }

    @Test fun `hidden cards are left out and survive a round trip`() {
        val hidden = TodayCards.hidden(TodayCards.save(listOf("heart", "recovery", "nope")))
        assertEquals(setOf("heart", "recovery"), hidden)
        assertEquals(start.filter { it != "heart" && it != "recovery" }, TodayCards.visible(TodayCards.order(null), hidden))
    }
}
