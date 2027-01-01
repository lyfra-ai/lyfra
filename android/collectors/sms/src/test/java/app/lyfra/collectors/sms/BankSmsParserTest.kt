package app.lyfra.collectors.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 40+ anonymised samples: real-world formats with names/numbers changed. */
class BankSmsParserTest {

    private fun p(s: String, relaxed: Boolean = false) = BankSmsParser.parse(s, relaxed)

    private fun assertTxn(
        s: String, paise: Long, dir: Direction, last4: String? = null, merchantContains: String? = null,
        channel: String? = null, balance: Long? = null, relaxed: Boolean = false, category: String? = null,
    ) {
        val t = p(s, relaxed)
        assertNotNull("should parse: $s", t)
        t!!
        assertEquals("amount in: $s", paise, t.amountPaise)
        assertEquals("direction in: $s", dir, t.direction)
        last4?.let { assertEquals("last4 in: $s", it, t.accountLast4) }
        merchantContains?.let {
            val m = (t.merchantRaw ?: "") + " " + (t.vpa ?: "")
            assert(m.contains(it, ignoreCase = true)) { "merchant '$m' should contain '$it' in: $s" }
        }
        channel?.let { assertEquals("channel in: $s", it, t.channel) }
        balance?.let { assertEquals("balance in: $s", it, t.balancePaise) }
        category?.let { assertEquals("category in: $s", it, Merchants.normalise(t.merchantRaw, t.vpa, t.direction, t.channel).category) }
    }

    // ---------- HDFC UPI ----------
    @Test fun hdfcUpiSent() = assertTxn(
        "Sent Rs.250.00\nFrom HDFC Bank A/C *4321\nTo SWIGGY\nOn 29/11/26\nRef 433212345678\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808",
        25000, Direction.DEBIT, "4321", "swiggy", "UPI", category = "Food delivery")

    @Test fun hdfcUpiSentToPerson() = assertTxn(
        "Sent Rs.1500.00 From HDFC Bank A/C *4321 To RAHUL NAIK On 28/11/26 Ref 433198765432 Not You? Call 18002586161",
        150000, Direction.DEBIT, "4321", "rahul", "UPI", category = "Transfers")

    @Test fun hdfcUpiReceived() = assertTxn(
        "Rs.500.00 credited to HDFC Bank A/c XX4321 on 27-11-26 by VPA priya.d@okicici (UPI Ref No 433155512345)",
        50000, Direction.CREDIT, "4321", "priya", "UPI")

    @Test fun hdfcUpiDebitedFormat() = assertTxn(
        "Rs 349.00 debited from a/c **4321 on 30-11-26 to VPA zomato-order@ptybl(UPI Ref No 433300011122). Not you? Call on 18002586161 to report",
        34900, Direction.DEBIT, "4321", "zomato", "UPI", category = "Food delivery")

    @Test fun hdfcMoneyReceived() = assertTxn(
        "Money Received - INR 2,000.00 in your HDFC Bank A/c xx4321 on 25-11-26 by A/c linked to VPA 9876543210@ybl (UPI Ref No 433012121212)",
        200000, Direction.CREDIT, "4321", channel = "UPI")

    // ---------- HDFC / Tata Neu credit card ----------
    @Test fun hdfcCardSpent() = assertTxn(
        "Spent Rs.1,240.00 On HDFC Bank Card 5678 At SWIGGY On 2026-11-29:20:11:05.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 5678 to 7308080808",
        124000, Direction.DEBIT, "5678", "swiggy", "CARD", category = "Food delivery")

    @Test fun hdfcCardThankYou() = assertTxn(
        "Thank you for using your HDFC Bank Credit Card ending 5678 for Rs 499.00 at AMAZON PAY INDIA on 26-11-2026 14:22:10. Authorization code:- 012345",
        49900, Direction.DEBIT, "5678", "amazon", "CARD", category = "Shopping")

    @Test fun tataNeuCardTxn() = assertTxn(
        "Txn of Rs. 12,500.00 on Tata Neu HDFC Bank Credit Card XX5678 at CROMA RETAIL on 22-11-26. Avl limit Rs 1,23,456.78. Not you? call 18002586161",
        1250000, Direction.DEBIT, "5678", "croma", "CARD", category = "Shopping")

    @Test fun cardRefund() = assertTxn(
        "Refund of Rs 899.00 credited to your HDFC Bank Credit Card XX5678 from MYNTRA on 21-11-26",
        89900, Direction.CREDIT, "5678", "myntra", category = "Refunds")

    @Test fun ccBillPayment() = assertTxn(
        "Payment of Rs 23,456.00 received towards your HDFC Bank Credit Card ending 5678 on 15-11-26. Thank you.",
        2345600, Direction.DEBIT, "5678")

    // ---------- Salary, NEFT, IMPS ----------
    @Test fun salaryNeft() = assertTxn(
        "UPDATE: INR 80,000.00 deposited in HDFC Bank A/c XX4321 on 30-NOV-26 for NEFT Cr-CITI0000001-ACME SOFTWARE PVT LTD-SALARY NOV 26.Avl bal:INR 1,45,678.90. Cheque deposits in A/C are subject to clearing",
        8000000, Direction.CREDIT, "4321", channel = "NEFT", balance = 14567890, category = "Income")

    @Test fun impsDebit() = assertTxn(
        "IMPS INR 10,000.00 sent from HDFC Bank A/c XX4321 on 20-11-26 to A/c xx9876 (IFSC SBIN0001234) Ref 433011223344. Not you? Call 18002586161",
        1000000, Direction.DEBIT, "4321", channel = "IMPS")

    @Test fun neftDebit() = assertTxn(
        "Rs.25000.00 debited from A/c XX4321 on 18-11-26 for NEFT to LANDLORD NAME. Avl Bal Rs.80,000.00",
        2500000, Direction.DEBIT, "4321", channel = "NEFT", balance = 8000000)

    // ---------- ATM ----------
    @Test fun atmWithdrawal() = assertTxn(
        "Rs.2000 withdrawn at ATM HDFC0001 from A/c XX4321 on 17-11-26. Avl Bal Rs.78,000.50",
        200000, Direction.DEBIT, "4321", channel = "ATM", balance = 7800050)

    // ---------- Other banks ----------
    @Test fun sbiUpi() = assertTxn(
        "Dear UPI user A/C X1234 debited by 150.0 on date 28Nov26 trf to BLINKIT Refno 433100000001. If not u? call 1800111109. -SBI",
        15000, Direction.DEBIT, "1234", "blinkit", category = "Groceries")

    @Test fun sbiUpiWithCurrency() = assertTxn(
        "Dear SBI User, your A/c X1234-debited by Rs.150.00 on 28Nov26 transfer to BLINKIT Ref No 433100000001. If not done by u, fwd this SMS to 9223008333",
        15000, Direction.DEBIT, "1234")

    @Test fun iciciDebit() = assertTxn(
        "ICICI Bank Acct XX111 debited for Rs 799.00 on 24-Nov-26; ZEPTO credited. UPI:433222333444. Call 18002662 for dispute.",
        79900, Direction.DEBIT, "111", channel = "UPI")

    @Test fun axisCard() = assertTxn(
        "INR 2,340.00 spent on AXIS Bank Card no. XX9012 at INDIAN OIL PETROL PUMP on 23-11-26. Avl Lmt: INR 45,000.00",
        234000, Direction.DEBIT, "9012", "indian oil", "CARD", category = "Fuel")

    @Test fun kotakSent() = assertTxn(
        "Sent Rs.120.00 from Kotak Bank AC X5555 to rapido@ybl on 19-11-26.UPI Ref 433000000099. Not you, https://kotak.com/KBANKT/Fraud",
        12000, Direction.DEBIT, "5555", "rapido", "UPI", category = "Travel")

    @Test fun infoMerchant() = assertTxn(
        "Your A/c XX4321 is debited with INR 2,999.00 on 16-11-26. Info: NETFLIX.COM. Avl Bal: INR 60,000.00",
        299900, Direction.DEBIT, "4321", "netflix", balance = 6000000, category = "Bills")

    @Test fun rupeeSymbol() = assertTxn(
        "₹1,23,456.78 debited from your HDFC Bank A/c XX4321 towards ZERODHA BROKING via NEFT on 10-11-26",
        12345678, Direction.DEBIT, "4321", channel = "NEFT")

    @Test fun reversal() = assertTxn(
        "Rs.349.00 reversed to your A/c XX4321 on 30-11-26 for UPI txn 433300011122 (ZOMATO).",
        34900, Direction.CREDIT, "4321")

    // ---------- Payment app notifications (relaxed) ----------
    @Test fun gpayPaid() = assertTxn("₹250 paid to Swiggy", 25000, Direction.DEBIT, merchantContains = null, relaxed = true)
    @Test fun phonePeSent() = assertTxn("Paid ₹1,200 to Coastal Fish Curry House successfully", 120000, Direction.DEBIT, relaxed = true)
    @Test fun gpayReceived() = assertTxn("Rahul sent you ₹500 · Received ₹500", 50000, Direction.DEBIT, relaxed = true)
    @Test fun paytmReceived() = assertTxn("Received ₹300.00 from Priya D in your Paytm UPI", 30000, Direction.CREDIT, relaxed = true)

    // ---------- Must be ignored ----------
    @Test fun otpIgnored() = assertNull(p("123456 is your OTP for txn of Rs 2,500.00 at AMAZON on HDFC Bank Card 5678. Valid for 5 mins. Do not share OTP with anyone."))
    @Test fun otpUpiIgnored() = assertNull(p("Your OTP to register UPI on HDFC Bank A/c XX4321 is 987654. Never share it."))
    @Test fun loanPromoIgnored() = assertNull(p("Congratulations! You have a pre-approved personal loan of Rs 5,00,000 from HDFC Bank. Apply now: hdfcbk.io/xyz T&C"))
    @Test fun cashbackPromoIgnored() = assertNull(p("Get up to Rs.500 cashback on Swiggy orders with your HDFC Bank Card. Offer valid till 31-12-26. T&C apply"))
    @Test fun dueReminderIgnored() = assertNull(p("Payment of Rs.23,456.00 for HDFC Bank Credit Card XX5678 is due on 05-12-26. Minimum amount due Rs.1,200.00"))
    @Test fun statementIgnored() = assertNull(p("Your HDFC Bank Credit Card XX5678 statement has been generated. Total Amt Due Rs 23,456.00, Min Amt Due Rs 1,200"))
    @Test fun collectRequestIgnored() = assertNull(p("Rahul has requested money of Rs.500 from you on Google Pay. On approving, Rs.500 will be debited from your A/c XX4321"))
    @Test fun failedIgnored() = assertNull(p("Your UPI transaction of Rs 250.00 to swiggy@icici from A/c XX4321 has failed. Ref 433200000000"))
    @Test fun mandateIgnored() = assertNull(p("Your e-Mandate for Rs.649.00 towards NETFLIX on A/c XX4321 is registered. Amount will be debited monthly."))
    @Test fun balanceOnlyIgnored() = assertNull(p("Avl Bal in HDFC Bank A/c XX4321 as on 29-11-26 is Rs.45,678.00. Download the app."))
    @Test fun plainChatIgnored() = assertNull(p("Hey, can you send me Rs 500 for dinner tonight?"))
    @Test fun deliveryIgnored() = assertNull(p("Your Amazon order #405-1234567 has been delivered. Rate your experience."))
    @Test fun noMarkerStrictIgnored() = assertNull(p("Paid ₹1,200 to Coastal Fish Curry House successfully"))

    // ---------- Real-world message formats (every detail made up) ----------
    @Test fun yesBankCardOnUpi() = assertTxn(
        "INR 250.00 spent on YES BANK Card X7777 @UPI_ANIL KUMAR SHARMA 29-11-2026 10:34:20 am. Avl Lmt INR 90,000.00. SMS BLKCC 7777 to 9800000000 if not you",
        25000, Direction.DEBIT, "7777", "anil", "CARD", category = "Local shops")

    @Test fun yesBankSweetShop() = assertTxn(
        "INR 186.00 spent on YES BANK Card X7777 @UPI_SHREE SWEET PA 28-11-2026 06:41:04 pm. Avl Lmt INR 90,186.00.",
        18600, Direction.DEBIT, "7777", "shree", category = "Dining out")

    // Small shops on a card over UPI: the payee is whatever sits before the date.
    private fun cardUpiName(payee: String): String {
        val s = "INR 70.00 spent on YES BANK Card X7777 @UPI_$payee 26-12-2026 12:31:04 pm. Avl Lmt INR 90,186.00."
        val t = p(s)!!
        return Merchants.normalise(t.merchantRaw, t.vpa, t.direction, t.channel, hint = s, amountPaise = t.amountPaise).name
    }
    @Test fun cardUpiPayeeWithSlash() = assertEquals("M/s. Coco Point", cardUpiName("M/S. COCO POINT"))
    @Test fun cardUpiPayeeWithBrackets() = assertEquals("Mr. Ramesh (coconut)", cardUpiName("Mr. RAMESH (COCONUT)"))
    @Test fun cardUpiPayeePhoneNumber() = assertEquals("Payee ··0000", cardUpiName("9800000000"))
    @Test fun cardUpiPayeePhoneHandle() = assertEquals("Payee ··0000", cardUpiName("9800000000@ybl"))
    @Test fun cardUpiPayeeHandleIsNotTheBank() = assertEquals("Paytmqr5abcde", cardUpiName("paytmqr5abcde@ptys"))
    @Test fun cardUpiPayeeLongName() = assert(cardUpiName("TENDER COCONUT 24X7 STALL NEAR BUS STAND MAIN ROAD").startsWith("Tender Coconut"))
    @Test fun cardUpiNoPayee() = assertEquals("Unknown", cardUpiName("NA"))

    @Test fun axisCardPaymentReceivedIsSelf() {
        val t = p("Payment of INR 15000 has been received towards your Axis Bank Credit Card XX8888 on 30-11-26 - Axis Bank")!!
        assertEquals(1500000L, t.amountPaise)
        assertEquals(true, t.selfTransfer)
    }

    @Test fun amexTransaction() = assertTxn(
        "AMEX: A transaction of INR 4,321.50 was made on your Card ending 1212 at ACME SOLUTIONS PVT LTD on 27-11-2026. Call 18004190691 if this was not made by you.",
        432150, Direction.DEBIT, "1212", "acme")

    @Test fun sbiCardSpent() = assertTxn(
        "Rs.416.00 spent on your SBI Credit Card ending 3434 at Flipkart on 28/11/26. Trxn. not done by you? Report at https://sbicard.com/Dispute",
        41600, Direction.DEBIT, "3434", "flipkart", "CARD", category = "Shopping")

    @Test fun emiPromoIgnored() = assertNull(p("This festive season, convert eligible spends of INR 25000 on your Axis Bank Credit Card ending XX8888 into FLEXI EMI. T&Cs apply. Convert now: https://axbk.in/x"))
    @Test fun yesDueIgnored() = assertNull(p("Payment of Credit Card X7777 is due on 04/12/26. Min due Rs.199.50. Total Due Rs.9999.50. Pay before last date to avoid charges."))

    @Test fun sipDeducted() = assertTxn(
        "PAYMENT ALERT!  INR 10000.00 deducted from HDFC Bank A/C No 4321 towards INDIAN CLEARING CORP UMRN: HDFC7000000000000001",
        1000000, Direction.DEBIT, "4321", "indian clearing", category = "Investments")

    @Test fun amexPaymentReceivedIsSelf() {
        val t = p("Dear Customer, a payment of INR 12,345.00 was received on your Amex Card ***12345 13/11/2026. It may take 24-48 hours for your payment to be credited. Thank you.")!!
        assertEquals(true, t.selfTransfer)
        assertEquals("2345", t.accountLast4)
    }

    @Test fun bankToAmexIsCardBill() = assertTxn(
        "Sent Rs.12345.00 From HDFC Bank A/C *4321 To American Express On 13/11/26 Ref 600000000001 Not You? Call 18002586161",
        1234500, Direction.DEBIT, category = "Card bill payment")

    @Test fun salaryWithoutMerchant() {
        val body = "Update! INR 75,000.00 deposited in HDFC Bank A/c XX4321 on 06-NOV-26 for A2AINT01 - ACME PVT LTD A/C ADMIN - Salary - Name.Avl bal"
        val t = p(body)!!
        assertEquals("Income", Merchants.normalise(t.merchantRaw, t.vpa, t.direction, t.channel, hint = body).category)
    }

    @Test fun atmWithdrawal2() = assertTxn(
        "Withdrawn Rs.10000 From HDFC Bank Card x5678 At MG ROAD OATM On 2026-10-31:17:23:29 Bal Rs.40000.00",
        1000000, Direction.DEBIT, "5678", channel = "ATM", category = "Cash")

    @Test fun cardCashbackIsRefund() = assertTxn(
        "Congratulations! Cashback of INR 783 has been credited to your Axis Bank Flipkart Credit Card XX8888 towards your last month spends - Axis Bank",
        78300, Direction.CREDIT, "8888", category = "Refunds")

    @Test fun hdfcCardUpiTxn() {
        val t = p("Txn Rs.824.60 On HDFC Bank Card 5656 At NA  by UPI 600000000002 On 22-11 Not You? Call 18002586161")!!
        assertEquals(82460L, t.amountPaise)
        assertEquals("CARD", t.channel)
        assertNull("UPI ref is not a merchant", t.merchantRaw)
    }

    @Test fun kuberNotUber() = assertEquals("Local shops",
        Merchants.normalise("ASHA DEVI NAIK", null, Direction.DEBIT, "CARD").category)

    @Test fun axisMerchantAfterTime() = assertTxn(
        "Spent INR 5400 Axis Bank Card no. XX6060 03-10-26 19:56:48 IST Sunrise Tra Avl Limit: INR 100000 Not you? SMS BLOCK 6060 to 919900000002",
        540000, Direction.DEBIT, "6060", "sunrise")

    @Test fun axisReversalIsCredit() = assertTxn(
        "Txn reversal of INR 7059 at FLIPKART PA was successful. Card no. XX8888 07-10-26 12:02:25 IST Avl Limit: INR 100000 Axis Bank",
        705900, Direction.CREDIT, "8888", "flipkart")

    @Test fun onlineBankingTransfer() = assertTxn(
        "Amt Deducted! Rs.1,50,000.00 from your HDFC Bank A/c XX4321 for Money Transfer via HDFC Bank Online Banking. Not you?Call 18002586161",
        15000000, Direction.DEBIT, "4321", category = "Transfers")

    @Test fun ipoHoldIgnored() = assertNull(p("Funds on Hold! Rs. 250000.00 held in HDFC Bank A/c (XX4321) for ASBA No.2400000000000001 (ACME). Any Questions? Reach out to the branch/RM"))

    @Test fun merchantNameCleanup() {
        assertEquals("Garden Multicuisi", Merchants.pretty("Garden Multicuisi WAS Successful"))
        assertEquals("UPI transfer in", Merchants.normalise("VPA *a123@okicici", "*a123@okicici", Direction.CREDIT, "UPI").name)
        assertEquals("UPI transfer", Merchants.normalise("919800000001", null, Direction.DEBIT, "UPI").name)
        val self = Merchants.normalise("VPA asha@ybl", "asha@ybl", Direction.DEBIT, "UPI")
        assertEquals("Transfers", self.category)
        assertEquals("Other", Merchants.normalise("SUNRISE TRADERS RA", null, Direction.DEBIT, "CARD", amountPaise = 7_780_000).category)
        assertEquals("Local shops", Merchants.normalise("ANIL KUMAR SHARMA", null, Direction.DEBIT, "CARD", amountPaise = 25_000).category)
    }

    @Test fun prettyStripsVpa() {
        assertEquals("Demo", Merchants.pretty("VPA *demo@axisbank"))
    }

    // ---------- Helpers ----------
    @Test fun paiseConversion() {
        assertEquals(12345678L, BankSmsParser.toPaise("1,23,456.78"))
        assertEquals(50000L, BankSmsParser.toPaise("500"))
        assertEquals(50050L, BankSmsParser.toPaise("500.5"))
    }

    @Test fun merchantNormalisation() {
        assertEquals("Swiggy", Merchants.normalise("Bundl Technologies", null, Direction.DEBIT, "CARD").name)
        assertEquals("Zomato", Merchants.normalise("ZOMATO LTD", null, Direction.DEBIT, "UPI").name)
        assertEquals("Swiggy", Merchants.normalise("SWIGGY*ORDER 12345", null, Direction.DEBIT, "CARD").name)
        assertEquals("Dining out", Merchants.normalise("SUNSET GRILL RESTAURANT", null, Direction.DEBIT, "CARD").category)
        assertEquals("Transfers", Merchants.normalise(null, "9876543210@ybl", Direction.DEBIT, "UPI").category)
    }

    // ---------- Late alerts: the day it happened, not the day the SMS arrived ----------
    private val Z = java.time.ZoneId.of("Asia/Kolkata")
    private fun at(d: String, t: String = "09:00") = java.time.LocalDateTime.parse("${d}T$t").atZone(Z).toInstant().toEpochMilli()
    private fun happened(body: String, received: String) = BankSmsParser.happenedAt(body, at(received), Z)?.let {
        java.time.Instant.ofEpochMilli(it).atZone(Z).toLocalDateTime().toString()
    }

    @Test fun lateSmsDates() {
        assertEquals("2026-11-29T10:34", happened("INR 250.00 spent on YES BANK Card X7777 @UPI_ANIL KUMAR SHARMA 29-11-2026 10:34:20 am. Avl Lmt INR 90,000.00", "2026-12-12"))
        assertEquals("2026-11-27T12:00", happened("Rs.500.00 credited to HDFC Bank A/c XX4321 on 27-11-26 by VPA priya.d@okicici (UPI Ref No 433155512345)", "2026-12-12"))
        assertEquals("2026-11-06T12:00", happened("Update! INR 75,000.00 deposited in HDFC Bank A/c XX4321 on 06-NOV-26 for Salary", "2026-12-12"))
        assertEquals("2026-10-31T17:23", happened("Withdrawn Rs.10000 From HDFC Bank Card x5678 At MG ROAD OATM On 2026-10-31:17:23:29 Bal Rs.40000.00", "2026-11-02"))
        assertEquals("2026-11-22T12:00", happened("Txn Rs.824.60 On HDFC Bank Card 5656 At NA  by UPI 600000000002 On 22-11 Not You? Call 18002586161", "2026-12-12"))
        assertEquals("2025-12-30T12:00", happened("Txn Rs.824.60 On HDFC Bank Card 5656 At NA by UPI 600000000002 On 30-12 Not You?", "2026-01-02"))
        assertEquals("2026-12-05T19:56", happened("Spent INR 540 Axis Bank Card no. XX6060 05-12-26 19:56:48 IST Sunrise Tra Avl Limit: INR 100000", "2026-12-12"))
    }

    @Test fun sameDayOrNoDateStays() {
        assertNull(happened("Sent Rs.120.00 from Kotak Bank AC X5555 to rapido@ybl on 12-12-26.UPI Ref 433000000099.", "2026-12-12"))
        assertNull(happened("Rs.416.00 spent on your SBI Credit Card ending 3434 at Flipkart. Trxn. not done by you?", "2026-12-12"))
        assertNull("amounts aren't dates", happened("Bal Rs.12.11.25 was nothing; Rs.199.50. Total Due Rs.9999.50", "2026-12-12"))
        assertNull("too old to be this alert's date", happened("Card ending 3434 valid till 01/01/24", "2026-12-12"))
    }
}
