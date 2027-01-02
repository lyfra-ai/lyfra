package app.lyfra.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BillMatchTest {
    private val d3 = LocalDate.parse("2027-03-14")

    @Test fun readsAmountCardAndDue() {
        assertEquals(321050L, BillMatch.paise("Pay PhonePe bill ₹3,210.50 · card 1234 (due 14 Mar)"))
        assertEquals(64500L, BillMatch.paise("645"))
        assertNull(BillMatch.paise("Pay PhonePe bill (due 12 Mar)"))
        assertEquals("1234", BillMatch.card("Pay PhonePe bill ₹3,210.50 · card 1234 (due 14 Mar)"))
        assertEquals(d3, BillMatch.due("bill-phonepe-2027-03-14"))
    }

    @Test fun sameAmountFromTwoAppsIsOneBill() {
        assertTrue(BillMatch.sameBill(64500, null, LocalDate.parse("2027-03-20"), 64500, null, LocalDate.parse("2027-03-20")))
        assertTrue(BillMatch.sameBill(64500, null, LocalDate.parse("2027-03-20"), 64500, "1234", LocalDate.parse("2027-03-19")))
    }

    @Test fun sameCardIsOneBillEvenWithTotalAndMinimumDue() =
        assertTrue(BillMatch.sameBill(321050, "1234", d3, 543000, "1234", d3))

    @Test fun differentAmountsWithNoCardStaySeparate() {
        assertFalse(BillMatch.sameBill(321050, null, d3, 543000, null, d3))
        assertFalse(BillMatch.sameBill(null, null, d3, null, null, d3))
        assertFalse(BillMatch.sameBill(321050, "1234", d3, 321050, "9876", d3))
        assertFalse(BillMatch.sameBill(64500, null, d3, 64500, null, LocalDate.parse("2027-04-14")))
    }

    @Test fun paymentSettlesBill() {
        assertTrue(BillMatch.paidBy(321050, null, 321050, "SELF", null))
        assertTrue(BillMatch.paidBy(25000, null, 25000, "DEBIT", "5555"))
        assertTrue(BillMatch.paidBy(543000, "1234", 500000, "SELF", "1234"))
        assertFalse(BillMatch.paidBy(321050, null, 321000, "DEBIT", null))
        assertFalse(BillMatch.paidBy(321050, null, 321050, "CREDIT", null))
        assertFalse(BillMatch.paidBy(null, "1234", 500000, "DEBIT", "1234"))
        assertFalse(BillMatch.paidBy(null, null, 100000, "SELF", null))
    }
}
