package app.lyfra.ui.help

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lyfra.ui.components.Muted
import app.lyfra.ui.components.SectionCard
import app.lyfra.ui.theme.Grad

/** One thing Lyfra does: what it is, where to find it, how to use it, and what to ask Claude. */
data class Feature(val emoji: String, val title: String, val where: String, val what: String, val how: String, val ask: List<String> = emptyList())

object Features {
    val gettingStarted = listOf(
        "1. Allow the permissions Lyfra asks for (Settings → Permissions shows what's on). Each one is optional; more permissions, more of your day.",
        "2. Connect your AI: Settings → AI connection → type the address of your relay (a free one you create yourself; the install guide shows how), tap Generate token, then Save & sync, and wait for ● Connected. Then in your AI app add a custom MCP connector (in Claude: Settings → Connectors) with the relay address + /mcp and paste Copy key on the sign-in page, or paste the whole Copy link instead.",
        "3. Talk to your AI as usual: \"How did I sleep?\", \"What did I spend this week?\". It reads your phone live; nothing is stored in the cloud.",
        "4. Add the Lyfra widget to your home screen, and the \"Note for your AI\" tile to Quick Settings.",
    )

    val all = listOf(
        Feature("🏠", "Today", "Today tab",
            "Your day on one page: sleep, steps, screen time and spend rings, then cards for recovery, goals, training, mood, food, money, places, meetings, phone use, notifications and calls.",
            "Tap a card to open its tab. Pull the Sync button if something looks old.",
            listOf("Give me a quick check-in on today")),
        Feature("📅", "Earlier days", "Today tab → day bar at the top",
            "Every card on Today can show an earlier day: that day's notifications, meetings, spend, food, workouts, mood, screen time and places.",
            "Tap ‹ to go back a day, › to go forward, the date to pick any day, and Today to come back.",
            listOf("What did I do last Tuesday?", "Compare yesterday with today")),
        Feature("💸", "Money", "Money tab",
            "Spending from your bank and UPI SMS and payment-app notifications, by category and place. Card-bill payments, transfers and investments are kept apart from spending. Repeat payments are listed as subscriptions.",
            "Tap a transaction to change its category. Subscriptions show when each renews; you get a reminder 2 days before, and a warning when you haven't opened that app in 30 days.",
            listOf("What did I spend on food delivery this month?", "Payments to Fresh Catch are fish", "Which subscriptions am I not using?")),
        Feature("❤️", "Health", "Health tab",
            "Sleep, steps, heart rate, HRV and recovery from your watch or fitness app through Health Connect, plus weigh-ins from your scale. Your health file keeps conditions, allergies, medicines and uploaded reports for your AI to read.",
            "Allow Health Connect in Settings → Permissions. Add reports in Health → Health file.",
            listOf("How's my recovery this week?", "Read my latest blood report")),
        Feature("🍽", "Food & water", "Today → Food & water card · Chat tab",
            "Meals and water you tell your AI about, with calories, protein and more; also written to Health Connect. After a Swiggy or Zomato delivery, a notification asks what you ate.",
            "Tell your AI what you ate, send a meal photo in Chat, or reply on the delivery notification.",
            listOf("I had 2 dosas and a filter coffee", "How's my protein today?")),
        Feature("🏋️", "Gym", "Today → Training card",
            "Your AI plans the day's session from your actual week. Tick exercises off on Today, or tell your AI what you did, with reps and weight per set. New personal bests show on Today.",
            "Ask your AI what to train. Tap Finish session if you skip the rest.",
            listOf("What should I train today?", "Did chest: bench 50×10, 55×8, 55×7", "What are my personal bests?")),
        Feature("✅", "Tasks & habits", "Tasks tab",
            "Tasks you and your AI share, with due dates, checklists and reminders. A task can nag until it's done. Repeating tasks are habits and count a streak (🔥). Bill reminders from notifications become tasks and close when you pay.",
            "Add one with +, or ask your AI. Mark daily/weekly to make it a habit.",
            listOf("Remind me to call the bank tomorrow at 11 and keep nagging", "Make 'drink 2.5 L water' a daily habit")),
        Feature("💬", "Chat inbox", "Chat tab",
            "Leave notes and photos for your AI when you're busy: meals, gym notes, scale screenshots. Your AI handles them at the time you sent them, the next time you talk, and replies here.",
            "Type or attach a photo and send. Use the widget's + Note or the Quick Settings tile from anywhere."),
        Feature("📲", "Widget & quick capture", "Home screen widget · Quick Settings tile",
            "The widget shows today's rings, your AI's notes, tasks due, deliveries arriving and your next flight or train. + Note (and the \"Note for your AI\" tile) sends a note, voice note or photo to your AI's inbox.",
            "Long-press the home screen → Widgets → Lyfra. For the tile: pull down Quick Settings → edit (pencil) → drag in Note for your AI."),
        Feature("🔔", "Notifications, put to use", "Settings → Using your notifications",
            "Bill reminders become tasks, food deliveries ask what you ate, deliveries and travel go on the widget, and a keep-in-touch person's unread message nudges you. Your AI can see how much you're interrupted (never the text).",
            "Turn each one on or off in Settings. Choose what's stored per app in Settings → Notification privacy.",
            listOf("How many notifications did I get while asleep this week?")),
        Feature("⚡", "Automations", "Settings → Automations",
            "Rules your phone runs by itself: at a time, when you unlock, open an app, arrive or leave a place, a meeting starts, battery is low, steps are behind, or a notification arrives. They can notify you or turn on do-not-disturb.",
            "Ask your AI to set one up; Settings lists them and whether each ran.",
            listOf("Turn on do-not-disturb when a meeting starts", "If I'm under 5,000 steps at 6 pm, nudge me")),
        Feature("📊", "Insights & weekly report", "Insights tab",
            "Patterns in your own data (sleep after late coffee or late meals, weekend spending, phone peaks), and a weekly report card every Sunday with your AI's note on your week.",
            "Open Insights; swipe through weeks on the report card.",
            listOf("Does late coffee hurt my sleep?", "Write a note on my week")),
        Feature("😊", "Mood", "Today → Mood card",
            "Tap how you feel any time; every change is kept. An optional evening check-in asks at 21:00.",
            "Turn the check-in on or off in Settings → Check-in & weather."),
        Feature("👥", "Keep in touch", "Settings → Keep in touch",
            "People you want to call every so often. Lyfra reads your call log and nudges you when someone is overdue.",
            "Add a person and how often; snooze from the notification."),
        Feature("🌙", "Wind-down", "Settings → Wind-down",
            "During your wind-down hours (or once a day's budget is used), opening a chosen app shows a short breathing pause first, and a bedtime reminder tells you the sleep you'd get if you stopped now.",
            "Turn it on and pick the apps in Settings → Wind-down."),
        Feature("🗣", "Coach tone", "Settings → Coach tone",
            "How your AI talks to you, overall and per area (gym, food, money, phone, sleep), with a humour switch.",
            "Pick a tone in Settings, or ask your AI to change it."),
        Feature("📍", "Places & drives", "Today → Places & drives",
            "Time at home, office and elsewhere, and your drives, learned on the phone. Exact location never leaves the phone.",
            "Name a place by asking your AI while you're there.",
            listOf("This is my gym, remember it")),
        Feature("🔒", "Privacy", "Everywhere",
            "Your data stays on this phone in an encrypted database. Your AI's questions go through your own relay to the phone and back; nothing is stored in the cloud. Other people's names are shortened to initials for your AI.",
            "Pause all collection in Settings → Collection; choose per-app notification storage; turn sources off in Data sources."),
        Feature("💾", "Backup", "Settings → Backup",
            "Everything lives only on this phone, so it backs itself up weekly, encrypted with your passphrase, to Downloads/Lyfra or a folder you choose (keeps the last 4).",
            "Set a passphrase in Settings → Backup. Restore on a new phone from the same screen."),
        Feature("⬆️", "Updates", "Top of Today · Settings → App version",
            "New versions arrive by themselves. When one is waiting, or an install failed, a banner at the top of Today says so with an Update now / Retry button.",
            "Tap Update now. Settings → App version → Check for updates checks right away."),
    )

    val faq = listOf(
        "Your AI says my phone isn't connected" to "Open Lyfra once and keep it unrestricted in Android's battery settings (Settings → Apps → Lyfra → Battery → Unrestricted). If your AI says the phone was slow to answer, the request probably went through; ask your AI to check.",
        "Something is missing on Today" to "Check Settings → Permissions and Data sources. Ask your AI \"check my data status\" for what's been collected and when.",
        "Where is my data?" to "On this phone only. Your AI reads it live through your relay; the relay keeps nothing.",
        "My AI says my phone is offline" to "Check Settings → AI connection shows ● Connected. If it does, your AI is signed in with an old key (this happens after Generate token): disconnect Lyfra in your AI app, connect again and paste the current Copy key.",
        "How do I connect my AI on another device?" to "Settings → AI connection → Copy link, Share or QR code, then add it as an MCP connector in your AI app (Claude, or any app that supports MCP).",
        "Can I see an earlier day?" to "Yes: use the day bar at the top of Today.",
    )

    fun matches(f: Feature, q: String) = q.isBlank() || listOf(f.title, f.what, f.how, f.where, f.ask.joinToString(" ")).any { it.contains(q.trim(), ignoreCase = true) }
}

/** "What's new" after an update (once per version), and a welcome before the first look at Help. */
object WhatsNew {
    private const val PREFS = "lyfra_whats_new"
    /** Bump when the list below changes. */
    const val ID = 3
    val items = listOf(
        "📅 Go back to any earlier day on Today: every card follows the day bar",
        "📖 Help & features: everything Lyfra does, in Settings and here",
        "🏆 Gym personal bests on Today",
        "🔥 Habit streaks on repeating tasks",
        "💳 Subscription renewal reminders, with a warning for apps you don't open",
        "📲 + Note on the widget and a Quick Settings tile for your AI's inbox",
        "⬆️ Update banner at the top of Today",
    )
    fun shouldShow(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("seen", 0) < ID
    fun firstTime(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("seen", 0) == 0
    fun dismiss(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("seen", ID).apply()
}

/** Card on Today after an update (or on first use): what's new, and a way into Help. */
@Composable
fun WhatsNewCard(openHelp: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var show by remember { mutableStateOf(WhatsNew.shouldShow(ctx)) }
    if (!show) return
    val first = remember { WhatsNew.firstTime(ctx) }
    SectionCard(if (first) "Welcome to Lyfra" else "New in this version", accent = Grad.insight) {
        if (first) Muted("Your phone's picture of your day: sleep, money, food, training, time and people, kept on this phone and readable by your AI when you ask.")
        else WhatsNew.items.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Row {
            androidx.compose.material3.Button(onClick = { WhatsNew.dismiss(ctx); show = false; openHelp() }) { Text(if (first) "See what it can do" else "All features") }
            TextButton(onClick = { WhatsNew.dismiss(ctx); show = false }) { Text("Got it") }
        }
    }
}

@Composable
fun HelpScreen(padding: PaddingValues) {
    var q by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search features, e.g. \"streak\" or \"subscription\"") },
            shape = RoundedCornerShape(18.dp))
        if (q.isBlank()) SectionCard("Getting started", accent = Grad.day) {
            Features.gettingStarted.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        val shown = Features.all.filter { Features.matches(it, q) }
        if (shown.isEmpty()) Muted("Nothing matches \"$q\". Try another word, or just ask your AI.")
        if (q.isBlank()) Text("Everything Lyfra does (${Features.all.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        shown.forEach { FeatureRow(it, startOpen = q.isNotBlank()) }
        if (q.isBlank()) SectionCard("Questions", accent = Grad.day) {
            Features.faq.forEach { (question, answer) ->
                Text(question, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Muted(answer)
            }
        }
        Muted("Lyfra ${app.lyfra.BuildConfig.VERSION_NAME}. Found a problem? Tell your AI \"report a Lyfra bug: …\" and it files it for you.")
    }
}

@Composable
private fun FeatureRow(f: Feature, startOpen: Boolean) {
    var open by remember(startOpen) { mutableStateOf(startOpen) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface)
            .clickable { open = !open }.animateContentSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.emoji, style = MaterialTheme.typography.titleLarge, modifier = Modifier.width(40.dp))
            Column(Modifier.weight(1f)) {
                Text(f.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(f.where, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text(if (open) "−" else "+", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(f.what, style = MaterialTheme.typography.bodyMedium, maxLines = if (open) Int.MAX_VALUE else 2)
        if (open) {
            Text("How: " + f.how, style = MaterialTheme.typography.bodyMedium)
            if (f.ask.isNotEmpty()) {
                Text("Ask your AI", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                f.ask.forEach { a ->
                    Text("“$a”", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFFEEF2FF)).padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
    }
}
