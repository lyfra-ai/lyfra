package app.lyfra.collectors.sms

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Developer-only audit: runs the parser over a local inbox export (AUDIT_FILE=path to TSV of
 * sender, epoch ms, body) and writes a report next to it. Skipped when the variable isn't set,
 * so no personal data is ever part of the test suite.
 */
class InboxAuditTest {
    @Test
    fun audit() {
        val path = System.getenv("AUDIT_FILE")
        assumeTrue(path != null && File(path).exists())
        val money = Regex("(?:rs\\.?|inr|₹)\\s*[0-9]", RegexOption.IGNORE_CASE)
        val parsed = StringBuilder("dir\tamount\tchannel\tlast4\tself\tmerchant_raw\tnorm\tcategory\tsender\tbody\n")
        val missed = StringBuilder()
        File(path!!).readLines().forEach { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) return@forEach
            val (sender, _, body) = parts
            if (Regex("-P$", RegexOption.IGNORE_CASE).containsMatchIn(sender)) return@forEach
            val t = BankSmsParser.parse(body)
            if (t != null) {
                val n = Merchants.normalise(t.merchantRaw, t.vpa, t.direction, t.channel, hint = body)
                val cat = if (t.selfTransfer || n.category == Merchants.Category.CARD_BILL) "SELF:card bill" else if (n.category == "Investments" && t.direction == Direction.DEBIT) "INVEST" else n.category
                parsed.append("${t.direction}\t${t.amountPaise / 100.0}\t${t.channel}\t${t.accountLast4}\t${t.selfTransfer}\t${t.merchantRaw}\t${n.name}\t$cat\t$sender\t${body.take(160)}\n")
            } else if (money.containsMatchIn(body)) {
                missed.append("$sender\t${body.take(200)}\n")
            }
        }
        File(File(path).parentFile, "parsed.tsv").writeText(parsed.toString())
        File(File(path).parentFile, "missed.tsv").writeText(missed.toString())
    }
}
