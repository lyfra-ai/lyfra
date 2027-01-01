package app.lyfra.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.setValue
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.lyfra.core.data.AppPrefs
import app.lyfra.service.CollectorService
import app.lyfra.ui.battery.BatteryScreen
import app.lyfra.ui.debug.DebugScreen
import app.lyfra.ui.onboarding.OnboardingScreen
import app.lyfra.ui.settings.SettingsScreen
import app.lyfra.ui.theme.LyfraTheme
import app.lyfra.ui.today.TodayScreen
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    TODAY("today", "Today", Icons.Filled.Home),
    MONEY("money", "Money", Icons.Filled.ShoppingCart),
    HEALTH("health", "Health", Icons.Filled.Favorite),
    INSIGHTS("insights", "Insights", Icons.Filled.Star),
    NOTES("notes", "Tasks", Icons.Filled.Edit),
    CHAT("chat", "Chat", Icons.AutoMirrored.Filled.Send),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}

/** v2: notification access, SMS, calendar, Health Connect, call log. v3: location, Bluetooth, photos. */
private const val ONBOARDING_VERSION = 3

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var prefs: AppPrefs
    @Inject lateinit var rules: app.lyfra.rules.RulesEngine
    @Inject lateinit var relay: app.lyfra.sync.RelaySync

    /** A nudge notification was tapped: count it as useful (resets the ignore streak). */
    private fun handleNudgeTap(intent: android.content.Intent?) {
        val id = intent?.getLongExtra(app.lyfra.nudge.NudgeNotifier.EXTRA_ID, -1) ?: -1
        val token = intent?.getStringExtra(app.lyfra.nudge.NudgeNotifier.EXTRA_TOKEN)
        if (id >= 0 && token == app.lyfra.nudge.NudgeNotifier.tapToken(this)) {
            intent?.removeExtra(app.lyfra.nudge.NudgeNotifier.EXTRA_ID)
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { rules.feedback(id, "tapped") }
        }
    }

    override fun onResume() {
        super.onResume()
        // A pending update (e.g. just after you allowed installs) goes in as soon as you open the app.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.lyfra.update.Updater.check(this@MainActivity, relay) } }
        // Pick up meals/water logged in a Claude chat since last time.
        app.lyfra.sync.RelaySync.pullNow(this)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleNudgeTap(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        handleNudgeTap(intent)
        if (prefs.onboardingDone && !prefs.collectionPaused) CollectorService.start(this)
        val coldStart = savedInstanceState == null
        setContent {
            LyfraTheme {
                var splash by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(coldStart) }
                androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(1300); splash = false }
                androidx.compose.foundation.layout.Box {
                    Root(prefs)
                    androidx.compose.animation.AnimatedVisibility(splash, enter = androidx.compose.animation.EnterTransition.None, exit = androidx.compose.animation.fadeOut()) { Splash() }
                    if (!splash) app.lyfra.ui.crash.CrashPrompt()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Root(prefs: AppPrefs) {
    val nav = rememberNavController()
    val start = if (prefs.onboardingDone && prefs.onboardingVersion >= ONBOARDING_VERSION) Tab.TODAY.route else "onboarding"
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tab = Tab.entries.firstOrNull { it.route == route }
    val title = tab?.label ?: when (route) { "debug" -> "Debug"; "battery" -> "Phone battery"; "trends" -> "Trends"; "help" -> "Help & features"; "feedback" -> "Feedback"; else -> null }

    fun go(r: String) = nav.navigate(r) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    val bg = MaterialTheme.colorScheme.background
    val glow = androidx.compose.ui.graphics.Brush.radialGradient(
        listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), bg), radius = 1400f,
        center = androidx.compose.ui.geometry.Offset(0f, 0f),
    )
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(bg).background(glow)) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            // Large left-aligned title; sub-pages get a back arrow. Today and Tasks draw their own header.
            if (title != null && tab != Tab.TODAY && tab != Tab.NOTES) androidx.compose.foundation.layout.Row(
                androidx.compose.ui.Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (tab == null) 4.dp else 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                if (tab == null) androidx.compose.material3.IconButton(onClick = { nav.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    letterSpacing = (-0.5).sp)
            } else androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.statusBarsPadding())
        },
        bottomBar = {
            if (tab != null || route == "debug" || route == "battery" || route == "trends" || route == "help" || route == "feedback") FloatingNav(tab) { go(it.route) }
        },
    ) { padding ->
        // Date-based screens get a fresh view model each day, so nothing left open overnight shows yesterday.
        val day = app.lyfra.ui.components.rememberCurrentDay().toString()
        NavHost(
            nav, startDestination = start,
            enterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(220), initialScale = 0.97f) },
            exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) },
            popEnterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) },
            popExitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) +
                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(120), targetScale = 0.97f) },
        ) {
            composable("onboarding") {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                OnboardingScreen(onDone = {
                    prefs.onboardingDone = true
                    prefs.onboardingVersion = ONBOARDING_VERSION
                    prefs.collectionPaused = false
                    CollectorService.start(ctx)
                    nav.navigate(Tab.TODAY.route) { popUpTo("onboarding") { inclusive = true } }
                })
            }
            composable(Tab.TODAY.route) {
                // The day Today shows: the real today, or an earlier day picked from the day bar (one view model per day).
                var shown by androidx.compose.runtime.saveable.rememberSaveable(day) { androidx.compose.runtime.mutableStateOf(day) }
                val vm = androidx.hilt.navigation.compose.hiltViewModel<app.lyfra.ui.today.DashboardViewModel, app.lyfra.ui.today.DashboardViewModel.Factory>(key = "today-$shown@$day") { it.create(shown) }  // keyed by the real day too: a page made yesterday still thinks it is "today"
                TodayScreen(padding, openMoney = { go(Tab.MONEY.route) }, openHealth = { go(Tab.HEALTH.route) }, openInsights = { go(Tab.INSIGHTS.route) }, vm = vm,
                    openTrends = { nav.navigate("trends") }, onDay = { shown = it }, openHelp = { nav.navigate("help") })
            }
            composable(Tab.MONEY.route) { app.lyfra.ui.money.MoneyScreen(padding, androidx.hilt.navigation.compose.hiltViewModel(key = "money-$day")) }
            composable(Tab.HEALTH.route) { app.lyfra.ui.health.HealthScreen(padding, openTrends = { nav.navigate("trends") }, openHealthFile = { nav.navigate("healthfile") }, vm = androidx.hilt.navigation.compose.hiltViewModel(key = "health-$day")) }
            composable("trends") { app.lyfra.ui.trends.TrendsScreen(padding) }
            composable("healthfile") { app.lyfra.ui.healthfile.HealthFileScreen(padding) }
            composable(Tab.INSIGHTS.route) { app.lyfra.ui.insights.InsightsScreen(padding, androidx.hilt.navigation.compose.hiltViewModel(key = "insights-$day")) }
            composable(Tab.NOTES.route) { app.lyfra.ui.notes.NotesScreen(padding) }
            composable(Tab.CHAT.route) { app.lyfra.ui.chat.ChatScreen(padding) }
            composable("battery") { BatteryScreen(padding) }
            composable(Tab.SETTINGS.route) {
                SettingsScreen(
                    padding, rerunOnboarding = { nav.navigate("onboarding") },
                    openDebug = { nav.navigate("debug") }, openBattery = { nav.navigate("battery") },
                    openHelp = { nav.navigate("help") }, openFeedback = { nav.navigate("feedback") },
                )
            }
            composable("debug") { DebugScreen(padding) }
            composable("help") { app.lyfra.ui.help.HelpScreen(padding) }
            composable("feedback") { app.lyfra.ui.feedback.FeedbackScreen(padding) }
        }
    }
    }
}

/** Floating pill navigation: the selected tab shows its name, the rest are icons. */
@Composable
private fun FloatingNav(selected: Tab?, onSelect: (Tab) -> Unit) {
    androidx.compose.material3.Surface(
        androidx.compose.ui.Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
        shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp,
    ) {
        androidx.compose.foundation.layout.Row(
            androidx.compose.ui.Modifier.padding(6.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Tab.entries.forEach { t ->
                val on = t == selected
                val bg by androidx.compose.animation.animateColorAsState(
                    if (on) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, label = "nav")
                androidx.compose.foundation.layout.Row(
                    androidx.compose.ui.Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(bg)
                        .clickable { onSelect(t) }.animateContentSize().padding(horizontal = if (on) 12.dp else 9.dp, vertical = 11.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Icon(t.icon, contentDescription = t.label, tint = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = androidx.compose.ui.Modifier.size(22.dp))
                    if (on) {
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(6.dp))
                        Text(t.label, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}
