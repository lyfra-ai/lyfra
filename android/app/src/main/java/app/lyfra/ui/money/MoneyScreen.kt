package app.lyfra.ui.money

import app.lyfra.ui.components.chartValue
import app.lyfra.ui.components.hmMin
import app.lyfra.ui.components.dayPoint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.lyfra.collectors.sms.Merchants
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.dao.CategoryTotal
import app.lyfra.core.data.dao.MerchantTotal
import app.lyfra.core.data.entity.MerchantOverrideEntity
import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.core.model.LyfraTime
import app.lyfra.ui.components.Bars
import app.lyfra.ui.components.Donut
import app.lyfra.ui.components.HBar
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.Palette
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.components.Stat
import app.lyfra.ui.theme.StatusColors
import app.lyfra.util.Money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class MoneyState(
    val month: YearMonth = YearMonth.now(LyfraTime.ZONE),
    val spent: Long = 0,
    val received: Long = 0,
    val prevSpent: Long = 0,
    val invested: Long = 0,
    val cardBills: Long = 0,
    val transferred: Long = 0,
    val categories: List<CategoryTotal> = emptyList(),
    val merchants: List<MerchantTotal> = emptyList(),
    val txns: List<TxnEntity> = emptyList(),
    val daily: List<Long> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MoneyViewModel @Inject constructor(
    private val db: LyfraDatabase,
    private val sync: app.lyfra.sync.RelaySync,
    private val txns: app.lyfra.collectors.sms.TxnRecorder,
    @dagger.hilt.android.qualifiers.ApplicationContext private val ctx: android.content.Context,
) : ViewModel() {
    /** A query that fails shows that card empty and is reported (CrashLog), instead of closing the app. */
    private fun <T> kotlinx.coroutines.flow.Flow<T>.safe(fallback: T) = catch { e ->
        app.lyfra.util.CrashLog.record(ctx, "money", e); emit(fallback)
    }

    val labels = db.plans().observeLabels().safe(emptyList())

    /** Save a label rule (or switch one off): into the app, Claude's copy, and onto matching transactions. */
    private fun saveLabel(l: app.lyfra.core.data.entity.SpendLabelEntity) = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        db.plans().upsertLabels(listOf(l))
        sync.pushToMirror("spend_label", listOf(org.json.JSONObject().put("id", l.id).put("match", l.match).put("label", l.label)
            .put("active", if (l.active) 1 else 0).put("updated_at", l.updatedAt)))
        txns.applyLabels()
        sync.requestMirrorRefresh()
    }
    fun addLabel(match: String, label: String) = saveLabel(app.lyfra.core.data.entity.SpendLabelEntity(
        "app-" + match.lowercase().filter { it.isLetterOrDigit() }.take(40), match, label, true, System.currentTimeMillis()))
    fun removeLabel(l: app.lyfra.core.data.entity.SpendLabelEntity) = saveLabel(l.copy(active = false, updatedAt = System.currentTimeMillis()))

    val offset = MutableStateFlow(0L)

    val state: StateFlow<MoneyState> = offset.flatMapLatest { off ->
        val month = YearMonth.now(LyfraTime.ZONE).minusMonths(off)
        val from = month.atDay(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val to = month.plusMonths(1).atDay(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val prev = month.minusMonths(1).atDay(1).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
        val t = db.txns()
        combine(
            combine(
                combine(t.observeSpent(from, to), t.observeTotal("CREDIT", from, to), t.observeSpent(prev, from)) { a, b, c -> listOf(a, b, c) },
                t.observeTotal("INVEST", from, to), t.observeTotal("SELF", from, to), t.observeTotal("XFER", from, to),
            ) { a, d, e, f -> a + listOf(d, e, f) },
            t.observeSpendByCategory(from, to),
            t.observeSpendByMerchant(from, to, 15),
            t.observeSince(from),
        ) { tot, cats, merch, since ->
            val txns = since.filter { it.ts < to }
            val days = month.lengthOfMonth()
            val daily = (1..days).map { d ->
                val ds = month.atDay(d).atStartOfDay(LyfraTime.ZONE).toInstant().toEpochMilli()
                txns.filter { it.ts >= ds && it.ts < ds + 86_400_000L }.sumOf { app.lyfra.ui.today.netSpend(it) }
            }
            MoneyState(month, tot[0], tot[1], tot[2], tot[3], tot[4], tot[5], cats, merch, txns, daily)
        }
    }.safe(MoneyState()).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MoneyState())

    /** "week" (this week, Monday on) or "month" (the month shown), each against the period before. */
    val catPeriod = MutableStateFlow("week")
    data class CatRow(val category: String, val total: Long, val prev: Long, val count: Int)
    data class CatView(val label: String, val prevLabel: String, val rows: List<CatRow>, val txns: List<TxnEntity>)
    val byCategory: StateFlow<CatView?> = combine(catPeriod, offset) { p, off -> p to off }.flatMapLatest { (p, off) ->
        val z = LyfraTime.ZONE
        val (from, to, prevFrom, label, prevLabel) = if (p == "week") {
            val mon = LocalDate.now(z).with(java.time.DayOfWeek.MONDAY)
            val f = mon.atStartOfDay(z).toInstant().toEpochMilli()
            listOf(f, System.currentTimeMillis() + 1, mon.minusWeeks(1).atStartOfDay(z).toInstant().toEpochMilli(), "This week", "last week")
        } else {
            val m = YearMonth.now(z).minusMonths(off)
            listOf(m.atDay(1).atStartOfDay(z).toInstant().toEpochMilli(), m.plusMonths(1).atDay(1).atStartOfDay(z).toInstant().toEpochMilli(),
                m.minusMonths(1).atDay(1).atStartOfDay(z).toInstant().toEpochMilli(), m.month.name.lowercase().replaceFirstChar(Char::uppercase), "the month before")
        }
        val t = db.txns()
        combine(t.observeSpendByCategory(from as Long, to as Long), t.observeSpendByCategory(prevFrom as Long, from), t.observeSince(from)) { cur, prev, since ->
            val pm = prev.associate { it.category to it.totalPaise }
            CatView(label as String, prevLabel as String, cur.map { CatRow(it.category, it.totalPaise, pm[it.category] ?: 0, it.count) },
                since.filter { it.ts < to && it.direction in setOf("DEBIT", "REFUND") })
        }
    }.safe(null).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val subs = db.plans().observeSubscriptions().safe(emptyList())
    /** Merchant → "Netflix not opened in 34 days" (only when an installed app matches). */
    val subsUnused = db.plans().observeSubscriptions().map { l ->
        l.mapNotNull { s -> app.lyfra.util.SubRenewals.unusedText(runCatching { app.lyfra.util.SubRenewals.use(ctx, db, s.merchant) }.getOrNull())?.let { s.merchant to it } }.toMap()
    }.flowOn(kotlinx.coroutines.Dispatchers.IO).safe(emptyMap()).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    /** Spend by place label for the month shown (purchases with a location fix within 20 min). */
    val byPlace: StateFlow<List<Pair<String, Long>>> = state.map { st ->
        val buys = st.txns.filter { it.direction == "DEBIT" }
        app.lyfra.util.Whereabouts.spendPlaces(db, buys).entries.groupBy({ it.value }, { it.key.amountPaise })
            .map { (k, v) -> k to v.sum() }.sortedByDescending { it.second }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).safe(emptyList()).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun recategorise(t: TxnEntity, category: String, allFromMerchant: Boolean) = viewModelScope.launch {
        val m = t.merchantNorm
        if (allFromMerchant && m != null) {
            db.txns().upsertOverride(MerchantOverrideEntity(m, category))
            db.txns().recategorise(m, category)
        } else db.txns().recategoriseOne(t.id, category)
    }
}

@Composable
fun MoneyScreen(padding: PaddingValues, vm: MoneyViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val off by vm.offset.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<TxnEntity?>(null) }

    val today = LocalDate.now(LyfraTime.ZONE)
    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.offset.value = off + 1 }) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
                Text(
                    "${s.month.month.name.lowercase().replaceFirstChar(Char::uppercase)} ${s.month.year}",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = { if (off > 0) vm.offset.value = off - 1 }, enabled = off > 0) { Text("›", style = MaterialTheme.typography.headlineSmall) }
            }
        }
        // Today first, so a quick look at today's spending needs no scrolling.
        if (off == 0L) item {
            val todayTxns = s.txns.filter { LyfraTime.localDate(it.ts) == today.toString() }
            if (todayTxns.isNotEmpty()) DayTxnsCard(today.toString(), todayTxns, today) { editing = it }
            else SectionCard("Today", accent = app.lyfra.ui.theme.Grad.money) { Muted("Nothing spent or received yet today.") }
        }
        item {
            val subs by vm.subs.collectAsStateWithLifecycle(emptyList())
            val unused by vm.subsUnused.collectAsStateWithLifecycle()
            if (subs.isNotEmpty()) SectionCard("Subscriptions & bills", accent = app.lyfra.ui.theme.Grad.money) {
                val today = java.time.LocalDate.now(LyfraTime.ZONE)
                Muted("≈ ${app.lyfra.util.Money.rupees(subs.sumOf { it.amountPaise })} a month, detected from repeat payments.")
                subs.forEach { sub ->
                    val days = runCatching { java.time.temporal.ChronoUnit.DAYS.between(today, java.time.LocalDate.parse(sub.nextDue)) }.getOrNull()
                    app.lyfra.ui.components.KeyValue(sub.merchant, app.lyfra.util.Money.rupees(sub.amountPaise) + " · " + when {
                        days == null -> ""
                        days < 0 -> "was due ${-days}d ago"
                        days == 0L -> "due today"
                        days == 1L -> "due tomorrow"
                        else -> "in $days days"
                    }, if (days != null && days in 0..3) app.lyfra.ui.theme.StatusColors.warn else androidx.compose.ui.graphics.Color.Unspecified)
                    unused[sub.merchant]?.let { Muted("   ⚠️ $it") }
                }
            }
        }
        item {
            val where by vm.byPlace.collectAsStateWithLifecycle()
            if (where.sumOf { it.second } > 0) SectionCard("Where you spend", accent = app.lyfra.ui.theme.Grad.money) {
                val total = where.sumOf { it.second }.toFloat().coerceAtLeast(1f)
                where.forEachIndexed { i, (label, p) ->
                    app.lyfra.ui.components.HBar(
                        when (label) { "home" -> "🏠 Home"; "office" -> "💼 Office"; else -> "📍 Out" }, p / total,
                        app.lyfra.util.Money.short(p), app.lyfra.ui.components.Palette.series[i % app.lyfra.ui.components.Palette.series.size],
                    )
                }
                Muted("Purchases matched to your location within 20 min of paying.")
            }
        }
        item {
            SectionCard("Overview", accent = app.lyfra.ui.theme.Grad.money) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat(Money.rupees(s.spent), "spent")
                    Stat(Money.rupees(s.received), "received", color = StatusColors.good)
                    Stat(Money.rupees(s.prevSpent), "last month")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Stat(Money.rupees(s.invested), "invested", color = Palette.blue)
                    Stat(Money.rupees(s.transferred), "transferred", color = Palette.purple)
                    Stat(Money.rupees(s.cardBills), "card bills", color = Color.Gray)
                }
                Muted("Spent = purchases minus refunds. Transfers to people/accounts, investments and card-bill payments are shown separately, so nothing is counted twice.")
                if (s.categories.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Donut(s.categories.map { it.totalPaise.toFloat() }, Palette.series, Money.short(s.spent), "spent")
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            val max = s.categories.maxOf { it.totalPaise }.toFloat().coerceAtLeast(1f)
                            s.categories.forEachIndexed { i, c ->
                                HBar("${categoryIcon(c.category)} ${c.category}", c.totalPaise / max, Money.short(c.totalPaise), Palette.series[i % Palette.series.size])
                            }
                        }
                    }
                    Muted("Daily spend")
                    Bars(s.daily.map { it / 100f }, s.daily.indices.map { if ((it + 1) % 5 == 0 || it == 0) "${it + 1}" else "" }, Palette.pink, height = 90.dp,
                        points = s.daily.indices.map { dayPoint(s.month.atDay(it + 1).toString()) }, format = { "₹" + chartValue(it) + " spent" },
                        highlight = if (off == 0L) LocalDate.now(LyfraTime.ZONE).dayOfMonth - 1 else null)
                } else Muted("No spending recorded this month.")
            }
        }
        item {
            val labels by vm.labels.collectAsStateWithLifecycle(emptyList())
            SpendLabelsCard(labels, s.categories.associate { it.category to it.totalPaise }, vm::addLabel, vm::removeLabel)
        }
        item {
            val cv by vm.byCategory.collectAsStateWithLifecycle()
            val period by vm.catPeriod.collectAsStateWithLifecycle()
            var open by remember { mutableStateOf<String?>(null) }
            SectionCard("Spending by category", accent = app.lyfra.ui.theme.Grad.money) {
                app.lyfra.ui.components.Segmented(listOf("week" to "This week", "month" to "Month"), period, { vm.catPeriod.value = it; open = null })
                val v = cv
                if (v == null || v.rows.isEmpty()) Muted("No spending yet ${if (period == "week") "this week" else "this month"}.")
                else {
                    val total = v.rows.sumOf { it.total }
                    Text("${v.label}: ${Money.rupees(total)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val max = v.rows.maxOf { it.total }.toFloat().coerceAtLeast(1f)
                    v.rows.forEachIndexed { i, r ->
                        Column(Modifier.fillMaxWidth().clickable { open = if (open == r.category) null else r.category }) {
                            HBar("${categoryIcon(r.category)} ${r.category} (${r.count})", r.total / max, Money.short(r.total), Palette.series[i % Palette.series.size])
                            val d = r.total - r.prev
                            Text(if (r.prev == 0L) "new vs ${v.prevLabel}" else (if (d >= 0) "▲ " else "▼ ") + Money.rupees(kotlin.math.abs(d)) + " vs ${v.prevLabel}",
                                style = MaterialTheme.typography.labelSmall, color = if (d > 0) StatusColors.warn else StatusColors.good)
                            if (open == r.category) v.txns.filter { it.category == r.category }.sortedByDescending { it.ts }.take(15).forEach { t ->
                                Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 2.dp)) {
                                    Text("${LyfraTime.displayDate(t.ts).take(5)} · ${t.merchantNorm ?: "Unknown"}", Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text((if (t.direction == "REFUND") "+" else "") + Money.rupees(t.amountPaise), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Muted("Categories include the labels you set with your AI (e.g. payments to a vendor = vegetables). Tap one to see its payments.")
                }
            }
        }
        if (s.merchants.isNotEmpty()) item {
            SectionCard("Top merchants", accent = app.lyfra.ui.theme.Grad.money) {
                val max = s.merchants.maxOf { it.totalPaise }.toFloat().coerceAtLeast(1f)
                s.merchants.forEachIndexed { i, m ->
                    HBar("${m.merchant} (${m.count})", m.totalPaise / max, Money.short(m.totalPaise), Palette.series[i % Palette.series.size])
                }
            }
        }
        item { app.lyfra.ui.components.ListHeader("Transactions · tap to recategorise", s.txns.size) }
        // This month's list skips today; today has its own card at the top.
        items(s.txns.groupBy { LyfraTime.localDate(it.ts) }.entries.toList().filter { off != 0L || it.key != today.toString() }, key = { it.key }) { (date, dayTxns) ->
            DayTxnsCard(date, dayTxns, today) { editing = it }
        }
        if (s.txns.isEmpty()) item { Muted("Transactions appear from bank/UPI SMS (needs SMS permission) and payment-app notifications.") }
    }

    editing?.let { t ->
        var all by remember(t.id) { mutableStateOf(true) }
        app.lyfra.ui.components.EditSheet(t.merchantNorm ?: "This payment", { editing = null }, actions = {}) {
            Text(Money.rupees(t.amountPaise) + " · " + LyfraTime.displayDate(t.ts) + " " + LyfraTime.clock(t.ts),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            app.lyfra.ui.components.Segmented(listOf("all" to "Every payment here", "one" to "Just this one"), if (all) "all" else "one", { all = it == "all" })
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Merchants.Category.ALL.forEachIndexed { i, c ->
                    app.lyfra.ui.components.ChoicePill("${categoryIcon(c)} $c", c == t.category, Palette.series[i % Palette.series.size]) {
                        vm.recategorise(t, c, all); editing = null
                    }
                }
            }
        }
    }
}

/** One day's transactions in a card, with that day's spend. */
@Composable
private fun DayTxnsCard(date: String, dayTxns: List<TxnEntity>, today: LocalDate, onEdit: (TxnEntity) -> Unit) {
            val daySpend = dayTxns.sumOf { app.lyfra.ui.today.netSpend(it) }
            androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(app.lyfra.ui.components.friendlyDate(date, today), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        if (daySpend > 0) Text(Money.rupees(daySpend) + " spent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    dayTxns.forEachIndexed { i, t ->
                        val (emoji, tint) = when (t.direction) {
                            "CREDIT" -> "💰" to StatusColors.good
                            "REFUND" -> "↩️" to StatusColors.good
                            "SELF" -> "💳" to Color.Gray
                            "XFER" -> "↗️" to Palette.purple
                            "INVEST" -> "📈" to Palette.blue
                            else -> categoryIcon(t.category) to Palette.series[(t.category.hashCode() and 0x7fffffff) % Palette.series.size]
                        }
                        val sign = when (t.direction) { "CREDIT", "REFUND" -> "+"; "DEBIT" -> "−"; else -> "" }
                        app.lyfra.ui.components.ListItemRow(
                            emoji, tint, t.merchantNorm ?: t.vpa ?: "Unknown",
                            listOfNotNull(t.category, app.lyfra.ui.components.friendlyTime(LyfraTime.clock(t.ts)),
                                t.accountLast4?.let { "${t.channel.lowercase()} ··$it" }).joinToString(" · "),
                            sign + Money.rupees(t.amountPaise),
                            when (t.direction) { "CREDIT", "REFUND" -> StatusColors.good; "SELF", "XFER", "INVEST" -> MaterialTheme.colorScheme.onSurfaceVariant; else -> Color.Unspecified },
                            onClick = { onEdit(t) },
                        )
                    }
                }
            }
        }
