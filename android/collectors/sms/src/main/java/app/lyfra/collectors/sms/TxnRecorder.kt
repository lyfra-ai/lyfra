package app.lyfra.collectors.sms

import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.PlaceEntity
import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.core.model.LyfraTime
import java.security.MessageDigest

/**
 * Stores parsed transactions idempotently and links duplicates: the same payment often arrives
 * as a bank SMS and an app notification (spec: same amount, within 5 min, same last-4 or merchant).
 * The SMS copy is kept as primary because it carries account and balance details.
 */
class TxnRecorder(private val db: LyfraDatabase) {
    /** Called for live (not backfilled) transactions, after dedupe. Used to trigger nudges. */
    var onLiveTxn: (suspend (TxnEntity) -> Unit)? = null

    /** The user's own name ("Asha Desai"): UPI payments to it are moves between own accounts. */
    var ownerName: () -> String? = { null }

    private fun isOwner(name: String?): Boolean {
        val owner = ownerName()?.lowercase()?.split(Regex("\\s+"))?.filter { it.length >= 3 } ?: return false
        val n = name?.lowercase()?.replace(Regex("[^a-z ]"), " ")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: return false
        return owner.isNotEmpty() && n.isNotEmpty() && n.all { w -> owner.any { it.startsWith(w) || w.startsWith(it) } } && n.first() == owner.first()
    }

    private val dao = db.txns()
    private val plans = db.plans()

    private suspend fun labelFor(vararg names: String?): String? {
        val hay = names.filterNotNull().joinToString(" ").lowercase()
        return plans.activeLabels().firstOrNull { safeMatch(it.match) && it.match.lowercase() in hay }?.label
    }

    /** At least 3 letters: a blank or tiny match ("", "a") would relabel every transaction. */
    private fun safeMatch(m: String) = m.trim().count { it.isLetter() } >= 3

    /** Re-apply all label rules to stored transactions; rules turned off go back to automatic categories. */
    suspend fun applyLabels(): Int {
        var n = 0
        val all = plans.allLabels()
        for (r in all.filter { !it.active }) {
            if (all.any { it.active && it.label == r.label }) continue
            for (t in dao.withCategory(r.label)) {
                val dir = if (t.direction == "REFUND") Direction.CREDIT else Direction.DEBIT
                val c = Merchants.normalise(t.merchantRaw, t.vpa, dir, t.channel, amountPaise = t.amountPaise).category
                dao.setCategory(t.id, c, if (t.direction == "DEBIT" && c == Merchants.Category.TRANSFERS) "XFER" else t.direction)
                n++
            }
        }
        for (r in all.filter { it.active && safeMatch(it.match) }) n += dao.applyLabel(r.match.trim().lowercase(), r.label)
        // One-off fixes from chat ("that ₹1,250 was a gift", "the ₹5,000 to Rahul was a loan").
        for (e in plans.txnEdits().filter { !it.deleted }) {
            // "ref:<id>" points at exactly one transaction (two identical payments can be told apart).
            val t = if (e.match?.startsWith("ref:") == true) dao.byRef(e.match!!.removePrefix("ref:")) ?: continue
            else {
                val m = e.match?.lowercase()
                dao.onDateWithAmount(e.localDate, e.amountPaise)
                    .filter { m == null || listOfNotNull(it.merchantNorm, it.merchantRaw, it.vpa).any { x -> m in x.lowercase() } }
                    .minByOrNull { kotlin.math.abs(it.amountPaise - e.amountPaise) } ?: continue
            }
            if (e.exclude) dao.setCategory(t.id, e.category ?: "Not spending", "XFER")
            else e.category?.let { dao.setCategory(t.id, it, if (t.direction == "XFER") "DEBIT" else t.direction) }
            n++
        }
        return n
    }
    private val misc = db.misc()

    /** @param origin "sms" or "notif:<package>". @return new row id, or null if already stored / duplicate. */
    /** [happenedAt]: when the alert says it happened, if that's an earlier day than it arrived (a late SMS). */
    suspend fun record(p: ParsedTxn, received: Long, origin: String, rawText: String, sourceKey: String = rawText, happenedAt: Long? = null): Long? {
        val ts = happenedAt ?: received
        // Identical alerts sometimes arrive twice from two sender IDs (AD-HDFCBK, JM-HDFCBK) within minutes.
        // Same text hours apart is a separate debit (two SIPs of the same amount on one mandate), so
        // only identical text within 15 minutes counts as a duplicate.
        if (origin == "sms") {
            val h = sha1(rawText)
            val dupNear = dao.smsSameTextNear(h, received - 15 * 60_000L, received + 15 * 60_000L) > 0 ||
                (happenedAt != null && dao.smsSameTextNear(h, ts - 15 * 60_000L, ts + 15 * 60_000L) > 0)
            if (dupNear) {
                if (happenedAt != null) dao.redateByHash(h, received - 15 * 60_000L, received + 15 * 60_000L, ts, LyfraTime.localDate(ts))
                p.merchantRaw?.let { raw ->
                    val n = Merchants.normalise(raw, p.vpa, p.direction, p.channel, hint = rawText, amountPaise = p.amountPaise).name
                    if (n != "Unknown") dao.nameUnknownByHash(h, raw, n, p.vpa)
                }
                return null
            }
        }
        val norm0 = Merchants.normalise(p.merchantRaw, p.vpa, p.direction, p.channel, hint = rawText, amountPaise = p.amountPaise)
        val toSelf = p.channel == "UPI" && isOwner(norm0.name)
        val norm = if (toSelf) Merchants.Normalised("Own account", Merchants.Category.TRANSFERS) else norm0
        // A payment app paying a card ("₹24,032 paid to SBI CARD"), or anything paid through CRED, is a card bill:
        // the money moves between your own accounts and the purchases were already counted on the card.
        val cardBillNotif = origin.startsWith("notif:") && p.direction == Direction.DEBIT &&
            (origin.startsWith("notif:$CRED") || Regex("\\bcard\\b|credit ?card|card ?bill", RegexOption.IGNORE_CASE).containsMatchIn(p.merchantRaw.orEmpty()))
        val isSelf = p.selfTransfer || norm.category == Merchants.Category.CARD_BILL || cardBillNotif
        // A refund/reversal from a known merchant counts against that merchant's category.
        val refundWords = Regex("refund|revers|cashback", RegexOption.IGNORE_CASE).containsMatchIn(rawText)
        val isRefund = p.direction == Direction.CREDIT && (refundWords || norm.category == Merchants.Category.REFUNDS)
        val spendCat = if (isRefund) Merchants.normalise(p.merchantRaw, p.vpa, Direction.DEBIT, p.channel, hint = rawText).category else null
        var category = when {
            isSelf -> Merchants.Category.CARD_BILL
            isRefund -> if (spendCat == null || spendCat in setOf(Merchants.Category.OTHER, Merchants.Category.TRANSFERS) ||
                Regex("cashback", RegexOption.IGNORE_CASE).containsMatchIn(rawText)) Merchants.Category.REFUNDS else spendCat
            else -> norm.category
        }
        if (!isSelf) dao.overrideFor(norm.name)?.let { category = it }
        // The user's own labels ("payments to Fresh Catch are fish") win; they make a payment a purchase.
        if (!isSelf && !isRefund && !toSelf && p.direction == Direction.DEBIT) labelFor(norm.name, p.merchantRaw, p.vpa)?.let { category = it }
        /*
         * direction: DEBIT spend · REFUND negative spend · CREDIT money in · XFER sent to people/accounts ·
         * INVEST · SELF card-bill payments. Only DEBIT − REFUND counts as "spent".
         */
        val direction = when {
            isSelf -> "SELF"
            isRefund -> "REFUND"
            p.direction == Direction.DEBIT && category == Merchants.Category.INVESTMENTS -> "INVEST"
            p.direction == Direction.DEBIT && category == Merchants.Category.TRANSFERS -> "XFER"
            toSelf -> "XFER" // money in from your own account isn't income
            else -> p.direction.name
        }
        val isSms = origin == "sms"
        val entity = TxnEntity(
            ts = ts,
            localDate = LyfraTime.localDate(ts),
            amountPaise = p.amountPaise,
            direction = direction,
            merchantRaw = p.merchantRaw?.take(80),
            merchantNorm = if (isSelf && norm.name == "Unknown") "Card bill" else norm.name,
            vpa = p.vpa,
            category = category,
            accountLast4 = p.accountLast4,
            channel = p.channel,
            balancePaise = p.balancePaise,
            refNo = p.refNo,
            source = if (isSms) "sms" else "notif",
            sourceRef = "$origin:${sha1(sourceKey)}",
            rawHash = sha1(rawText),
            duplicateOf = null,
            bank = p.bank,
        )

        val window = 5 * 60_000L
        val dup = dao.candidatesForDedupe(p.amountPaise, direction, ts - window, ts + window)
            .filter { originOf(it) != origin }
            .firstOrNull { c ->
                (c.accountLast4 != null && c.accountLast4 == p.accountLast4) ||
                    c.merchantNorm.equals(norm.name, ignoreCase = true) ||
                    c.accountLast4 == null || p.accountLast4 == null
            }

        val id = dao.insert(entity)
        if (id <= 0) {
            // Already stored (same source_ref). A late SMS stored under the day it arrived moves to the day it happened.
            if (happenedAt != null) dao.redate(entity.sourceRef, ts, entity.localDate)
            return null
        }
        linkCardBill(id, direction, p.amountPaise, ts)
        if (dup != null) {
            if (isSms && dup.source != "sms") dao.markDuplicate(dup.id, id) else dao.markDuplicate(id, dup.id)
        }
        // Safety net for a payment app's "paid you" notice read the wrong way round: a payment-app debit with
        // no merchant and a bank SMS crediting the same amount within 5 minutes are one transfer in.
        val misread = if (dup != null) null else when {
            !isSms && direction == "DEBIT" && norm.name == "Unknown" ->
                dao.candidatesForDedupe(p.amountPaise, "CREDIT", ts - window, ts + window).firstOrNull { originOf(it) == "sms" }
                    ?.also { dao.markDuplicate(id, it.id) }
            isSms && direction == "CREDIT" ->
                dao.candidatesForDedupe(p.amountPaise, "DEBIT", ts - window, ts + window)
                    .firstOrNull { it.source == "notif" && it.merchantNorm == "Unknown" && it.duplicateOf == null }
                    ?.also { dao.markDuplicate(it.id, id) }
            else -> null
        }
        if (direction == "DEBIT" && dup == null && misread == null) notePlace(norm, category, ts, origin)
        val live = System.currentTimeMillis() - ts < 30 * 60_000L
        if (live && dup == null && misread == null) onLiveTxn?.invoke(entity.copy(id = id))
        return id
    }

    /**
     * A card bill shows up twice: the card says "payment received" and the bank says "sent to X".
     * If one side is already known as a card-bill payment, mark the matching other side the same.
     */
    private suspend fun linkCardBill(id: Long, direction: String, amount: Long, ts: Long) {
        val window = 3 * 24 * 3_600_000L
        // Bills are often split (₹22,125 = ₹22,120 bank + ₹5 wallet), so allow ₹100 / 1% of difference.
        val tol = maxOf(100_00L, amount / 100)
        val near = dao.amountRangeBetween(amount - tol, amount + tol, ts - window, ts + window).filter { it.id != id }
        if (direction == "SELF") {
            near.filter { it.direction == "DEBIT" && it.channel != "CARD" && it.amountPaise == amount }.forEach { dao.markSelf(it.id) }
        } else if (direction == "DEBIT" && near.any { it.direction == "SELF" && it.channel == "CARD" && it.amountPaise == amount }) {
            dao.markSelf(id)
        }
        // One bill = one payment: when both the card ("payment received") and the bank ("sent") report
        // it, keep the card side (full amount) and link the bank side as its duplicate.
        val me = dao.byId(id) ?: return
        if (me.direction != "SELF") return
        val partner = near.firstOrNull { it.direction == "SELF" && it.duplicateOf == null && (it.channel == "CARD") != (me.channel == "CARD") } ?: return
        if (me.channel == "CARD") dao.markDuplicate(partner.id, me.id) else dao.markDuplicate(me.id, partner.id)
    }

    /**
     * SMS truncate merchant names differently ("Sunrise Tra", "Sunrise Traders RA"). Merge names that
     * share their first 10 letters into the longest one, and re-derive its category.
     */
    suspend fun canonicaliseMerchants() {
        val names = dao.merchantNames()
        val groups = names.groupBy { it.lowercase().filter(Char::isLetterOrDigit).take(10) }
            .filter { (k, v) -> k.length >= 8 && v.size > 1 }
        for ((_, variants) in groups) {
            val canonical = variants.maxBy { it.length }
            val cat = Merchants.normalise(canonical, null, Direction.DEBIT, "CARD").category
            val override = dao.overrideFor(canonical)
            for (v in variants) dao.renameMerchant(v, canonical, override ?: cat.takeUnless { it == Merchants.Category.OTHER || it == Merchants.Category.LOCAL })
        }
    }

    private fun originOf(t: TxnEntity): String =
        if (t.source == "sms") "sms" else t.sourceRef.substringBeforeLast(':')

    private suspend fun notePlace(norm: Merchants.Normalised, category: String, ts: Long, origin: String) {
        if (norm.name == "Unknown" || category == Merchants.Category.TRANSFERS) return
        val type = if (category == Merchants.Category.DINING) "restaurant" else "merchant"
        recordPlace(misc, norm.name, type, ts, origin.substringBefore(':'))
    }

    companion object {
        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        const val CRED = "com.dreamplug.androidapp"

        suspend fun recordPlace(misc: app.lyfra.core.data.dao.MiscDao, name: String, type: String, ts: Long, source: String) {
            val existing = misc.place(name, type)
            if (existing == null) {
                misc.upsertPlace(PlaceEntity(nameNorm = name, type = type, firstSeen = ts, lastSeen = ts, visitCount = 1, source = source))
            } else {
                misc.upsertPlace(
                    existing.copy(
                        firstSeen = minOf(existing.firstSeen, ts),
                        lastSeen = maxOf(existing.lastSeen, ts),
                        visitCount = existing.visitCount + 1,
                    ),
                )
            }
        }
    }
}
