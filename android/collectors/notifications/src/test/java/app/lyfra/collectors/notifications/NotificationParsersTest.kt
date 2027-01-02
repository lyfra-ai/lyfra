package app.lyfra.collectors.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationParsersTest {
    private fun p(kind: Kind, app: String, title: String, text: String) = NotificationParsers.parse(kind, app, title, text)

    @Test fun swiggyPlaced() {
        val r = p(Kind.FOOD, "Swiggy", "Order confirmed!", "Your order from Sunset Grill is being prepared")!!
        assertEquals("OrderPlaced", r.type)
        assertEquals("Sunset Grill", r.restaurant)
    }
    @Test fun zomatoDelivered() = assertEquals("OrderDelivered", p(Kind.FOOD, "Zomato", "Order delivered", "Enjoy your meal from Fisherman's Wharf!")!!.type)
    @Test fun swiggyOnWay() = assertEquals("OrderUpdate", p(Kind.FOOD, "Swiggy", "Rakesh is on the way", "Arriving in 12 mins")!!.type)
    @Test fun foodPromoIgnored() = assertNull(p(Kind.FOOD, "Swiggy", "Hungry? 😋", "Flat 50% off on biryani tonight"))
    @Test fun amazonDelivered() = assertEquals("OrderDelivered", p(Kind.SHOPPING, "Amazon", "Delivered: Boat earbuds", "Your package was delivered")!!.type)
    @Test fun flipkartShipped() = assertEquals("OrderUpdate", p(Kind.SHOPPING, "Flipkart", "Shipped", "Your order has been shipped")!!.type)
    @Test fun uberBooked() = assertEquals("RideBooked", p(Kind.RIDE, "Uber", "Your driver is arriving", "Suresh · White Dzire KA01 1234")!!.type)
    @Test fun rapidoDone() = assertEquals("RideCompleted", p(Kind.RIDE, "Rapido", "Thanks for riding with Rapido", "Pay ₹86 to captain")!!.type)
    @Test fun gpayPayment() {
        val r = p(Kind.PAYMENT, "Google Pay", "Payment successful", "₹250 paid to Swiggy")!!
        assertEquals("Payment", r.type)
        assertEquals(25000L, r.txn!!.amountPaise)
    }
    @Test fun hdfcAppPayment() {
        val r = p(Kind.BANK, "HDFC Bank", "Transaction alert", "Rs.1,240.00 spent on HDFC Bank Card XX5678 at SWIGGY on 29-11-26")!!
        assertEquals(124000L, r.txn!!.amountPaise)
    }
    @Test fun bankOtpIgnored() = assertNull(p(Kind.BANK, "HDFC Bank", "OTP", "123456 is your OTP for Rs 500 txn. Do not share."))
    @Test fun whatsappSenderOnly() {
        val r = p(Kind.CHAT, "WhatsApp", "Priya", "Dinner at 8?")!!
        assertEquals("MessageReceived", r.type)
        assertEquals("{\"app\":\"WhatsApp\",\"sender\":\"Priya\"}", r.json())
    }
    @Test fun calendarReminder() = assertEquals("MeetingReminder", p(Kind.CALENDAR, "Google Calendar", "Sprint planning", "10:00 – 11:00")!!.type)
    @Test fun gmailSubject() {
        val r = p(Kind.EMAIL, "Gmail", "Acme HR", "Payslip for November\nPlease find attached")!!
        assertEquals("Payslip for November", r.fields["subject"])
    }
    @Test fun policiesDefault() {
        assertEquals(Policy.TITLE, NotificationRegistry.defaultPolicy("com.whatsapp"))
        assertEquals(Policy.COUNT, NotificationRegistry.defaultPolicy("com.Slack"))
        assertEquals(Policy.OFF, NotificationRegistry.defaultPolicy("com.android.systemui"))
        assertEquals(Policy.TITLE, NotificationRegistry.defaultPolicy("com.example.unknown"))
    }

    // A CRED "bill is overdue" reminder is not a spend.
    @Test fun credOverdueReminderIsNotAPayment() {
        val r = p(Kind.PAYMENT, "CRED", "Asha, your electricity bill is overdue",
            "tap to instantly complete payment of ₹695.00 towards City Power (CPD). ignore if you've already paid.")
        assertEquals("BillReminder", r!!.type)
        assertNull(r.txn)
    }
    @Test fun dueDateReminderIsNotAPayment() =
        assertNull(p(Kind.PAYMENT, "CRED", "Credit card bill due", "₹12,450 is due on 05 Dec. Pay now to earn rewards")!!.txn)

    // A Google Pay notice with an amount in it is not a spend.
    @Test fun gpayCashbackIsNotASpend() = assertNull(p(Kind.PAYMENT, "Google Pay", "You won ₹5.04 cashback", "Scratch card added to your rewards")!!.txn)
    @Test fun gpayRequestIsNotASpend() = assertNull(p(Kind.PAYMENT, "Google Pay", "Rahul requested ₹5", "Pay ₹5 to Rahul for chai")!!.txn)
    @Test fun gpayPaidYouIsNotASpend() = assertNull(p(Kind.PAYMENT, "Google Pay", "Rahul paid you ₹100.00", "Paid to your bank account")?.txn)
    @Test fun gpaySentToYouIsNotASpend() = assertNull(p(Kind.PAYMENT, "Google Pay", "₹100 sent to you", "From Rahul")?.txn)
    @Test fun gpayYouPaidStillCounts() = org.junit.Assert.assertNotNull(p(Kind.PAYMENT, "Google Pay", "You paid ₹100 to Rahul", "Payment successful")?.txn)
    @Test fun gpayReceivedIsNotASpend() = assertNull(p(Kind.PAYMENT, "Google Pay", "You received ₹500", "From Rahul")?.txn)
    @Test fun gpayPaidStillCounts() {
        val r = p(Kind.PAYMENT, "Google Pay", "₹250 paid to Swiggy", "Payment successful")
        assertEquals("Payment", r!!.type)
    }

    // A cashback offer in the title is not the bill amount.
    @Test fun cashbackOfferIsNotTheBillAmount() {
        val r = p(Kind.PAYMENT, "PhonePe", "Up to ₹1000 cashback on payment", "Your Credit Card Payment bill of ₹3,210.50 is due on 14 Mar 2027")!!
        assertEquals("BillReminder", r.type)
        assertEquals("3,210.50", r.fields["amount"])
        val none = p(Kind.PAYMENT, "PhonePe", "Up to ₹1000 cashback on payment", "Your Credit Card Payment bill is due on 12 Mar 2027")!!
        assertEquals("BillReminder", none.type)
        assertNull(none.fields["amount"])
        assertEquals("12 Mar 2027", none.fields["due"])
    }
    @Test fun billReminderCardDigits() {
        assertEquals("1234", p(Kind.PAYMENT, "CRED", "Card bill", "Your bill of ₹5,430.00 for card ending 1234 is due on 14 Mar")!!.fields["card"])
        assertEquals("9876", p(Kind.BANK, "City Bank", "Statement", "Total due Rs 2,100 on card XX9876, due by 05/01/2027")!!.fields["card"])
        assertNull(p(Kind.PAYMENT, "Paytm", "Bill", "Your Credit Card bill of ₹5,430.2 is due on 14 Mar 2027")!!.fields["card"])
    }

    @Test fun billDueDate() {
        val r = p(Kind.PAYMENT, "CRED", "HDFC card bill", "₹12,450 due on 5 Dec. Pay now to avoid late fees")!!
        assertEquals("BillReminder", r.type)
        assertEquals("5 Dec", r.fields["due"])
        assertEquals("12,450", r.fields["amount"])
        assertEquals("overdue", p(Kind.BANK, "HDFC Bank", "Bill overdue", "Your electricity bill of Rs 695 is overdue")!!.fields["due"])
        assertEquals("tomorrow", p(Kind.PAYMENT, "Paytm", "Reminder", "Your Airtel bill of ₹499 is due tomorrow")!!.fields["due"])
    }
    @Test fun deliveryToday() {
        assertEquals("1", p(Kind.SHOPPING, "Amazon", "Out for delivery", "Your package will arrive by 8 pm")!!.fields["today"])
        assertNull(p(Kind.SHOPPING, "Flipkart", "Shipped", "Your order has been shipped")!!.fields["today"])
    }
    @Test fun travelAdIsNotATrip() {
        assertNull(p(Kind.TRAVEL, "MakeMyTrip", "Monday Flight Jackpot is Here", "Use code FLYMON for up to 15% off on flights with ACME Bank credit cards. Book now!"))
        assertNull(p(Kind.TRAVEL, "ixigo", "Train tickets at lowest fares", "Flat ₹100 off on your next train booking"))
    }
    @Test fun travelStatusWithoutNumberStillCounts() =
        assertEquals("Travel", p(Kind.TRAVEL, "IndiGo", "Boarding has started", "Please proceed to gate 12 for your flight")!!.type)
    @Test fun travelWithPnrSurvivesPromoWords() =
        assertEquals("Travel", p(Kind.TRAVEL, "MakeMyTrip", "Booking confirmed", "Flight 6E 2134 DEL-BLR, PNR AB12CD. Save on your next trip with code FLY")!!.type)

    @Test fun flightFromBookingApp() {
        val r = p(Kind.TRAVEL, "IndiGo", "Web check-in is open", "Flight 6E 2134 DEL-BLR departs 18:40. PNR: AB12CD")!!
        assertEquals("Travel", r.type)
        assertEquals("flight", r.fields["mode"]); assertEquals("6E 2134", r.fields["number"]); assertEquals("AB12CD", r.fields["pnr"]); assertEquals("18:40", r.fields["time"])
    }
    @Test fun trainFromUnknownAppNeedsANumber() {
        assertEquals("train", p(Kind.OTHER, "Where is my Train", "Chart prepared", "Train 12051 PNR 4512345678 coach B2 berth 34")!!.fields["mode"])
        assertNull(p(Kind.OTHER, "Some game", "Train your dragon", "New level unlocked"))
    }
}
