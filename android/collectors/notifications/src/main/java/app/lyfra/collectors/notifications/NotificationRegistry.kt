package app.lyfra.collectors.notifications

/** How much of a notification is stored. Parsing always sees the full text in memory. */
enum class Policy(val label: String) {
    FULL("Title + text"),
    SUBJECT("Title + first line"),
    TITLE("Title only"),
    COUNT("Count only"),
    OFF("Ignore"),
}

enum class Kind { FOOD, GROCERY, SHOPPING, RIDE, BANK, PAYMENT, EMAIL, CHAT, WORK_CHAT, CALENDAR, SMS_APP, TRAVEL, OTHER }

data class KnownApp(val pkg: String, val name: String, val kind: Kind, val defaultPolicy: Policy)

/** Parser registry keyed by package (spec 4, collector 2). */
object NotificationRegistry {
    private fun app(pkg: String, name: String, kind: Kind, policy: Policy) = pkg to KnownApp(pkg, name, kind, policy)

    val known: Map<String, KnownApp> = mapOf(
        app("in.swiggy.android", "Swiggy", Kind.FOOD, Policy.FULL),
        app("com.application.zomato", "Zomato", Kind.FOOD, Policy.FULL),
        app("com.done.faasos", "EatSure", Kind.FOOD, Policy.FULL),
        app("com.grofers.customerapp", "Blinkit", Kind.GROCERY, Policy.FULL),
        app("com.zeptoconsumerapp", "Zepto", Kind.GROCERY, Policy.FULL),
        app("com.bigbasket.mobileapp", "BigBasket", Kind.GROCERY, Policy.FULL),
        app("in.amazon.mShop.android.shopping", "Amazon", Kind.SHOPPING, Policy.FULL),
        app("com.flipkart.android", "Flipkart", Kind.SHOPPING, Policy.FULL),
        app("com.myntra.android", "Myntra", Kind.SHOPPING, Policy.FULL),
        app("com.tatadigital.tcp", "Tata Neu", Kind.SHOPPING, Policy.FULL),
        app("com.ubercab", "Uber", Kind.RIDE, Policy.FULL),
        app("com.olacabs.customer", "Ola", Kind.RIDE, Policy.FULL),
        app("com.rapido.passenger", "Rapido", Kind.RIDE, Policy.FULL),
        app("com.snapwork.hdfc", "HDFC Bank", Kind.BANK, Policy.FULL),
        app("com.hdfcbank.android.now", "HDFC Bank", Kind.BANK, Policy.FULL),
        app("com.hdfc.retail.banking", "HDFC Bank", Kind.BANK, Policy.FULL),
        app("com.google.android.apps.nbu.paisa.user", "Google Pay", Kind.PAYMENT, Policy.FULL),
        app("com.phonepe.app", "PhonePe", Kind.PAYMENT, Policy.FULL),
        app("net.one97.paytm", "Paytm", Kind.PAYMENT, Policy.FULL),
        app("com.dreamplug.androidapp", "CRED", Kind.PAYMENT, Policy.FULL),
        app("com.google.android.gm", "Gmail", Kind.EMAIL, Policy.SUBJECT),
        app("com.microsoft.office.outlook", "Outlook", Kind.EMAIL, Policy.SUBJECT),
        app("com.whatsapp", "WhatsApp", Kind.CHAT, Policy.TITLE),
        app("com.whatsapp.w4b", "WhatsApp Business", Kind.CHAT, Policy.TITLE),
        app("org.telegram.messenger", "Telegram", Kind.CHAT, Policy.TITLE),
        app("com.instagram.android", "Instagram", Kind.CHAT, Policy.TITLE),
        app("com.Slack", "Slack", Kind.WORK_CHAT, Policy.COUNT),
        app("com.microsoft.teams", "Teams", Kind.WORK_CHAT, Policy.COUNT),
        app("com.google.android.calendar", "Google Calendar", Kind.CALENDAR, Policy.FULL),
        app("com.samsung.android.calendar", "Samsung Calendar", Kind.CALENDAR, Policy.FULL),
        app("com.makemytrip", "MakeMyTrip", Kind.TRAVEL, Policy.FULL),
        app("com.goibibo", "Goibibo", Kind.TRAVEL, Policy.FULL),
        app("com.cleartrip.android", "Cleartrip", Kind.TRAVEL, Policy.FULL),
        app("in.goindigo.android", "IndiGo", Kind.TRAVEL, Policy.FULL),
        app("cris.org.in.prs.ima", "IRCTC", Kind.TRAVEL, Policy.FULL),
        app("com.ixigo.train.ixitrain", "ixigo Trains", Kind.TRAVEL, Policy.FULL),
        app("com.ixigo", "ixigo", Kind.TRAVEL, Policy.FULL),
        // SMS is handled by the SMS collector; don't duplicate message text here.
        app("com.samsung.android.messaging", "Messages", Kind.SMS_APP, Policy.COUNT),
        app("com.google.android.apps.messaging", "Messages", Kind.SMS_APP, Policy.COUNT),
    )

    /** System chatter that is never useful. */
    private val ignored = setOf(
        "android", "com.android.systemui", "com.android.providers.downloads", "com.sec.android.app.launcher",
        "com.samsung.android.app.smartcapture", "com.android.vending", "com.samsung.android.lool",
        "com.samsung.android.dialer", "com.google.android.dialer", "com.android.server.telecom",
        "com.samsung.android.incallui", "com.android.bluetooth", "com.samsung.android.app.routines",
    )

    fun kindOf(pkg: String): Kind = known[pkg]?.kind ?: Kind.OTHER

    fun defaultPolicy(pkg: String): Policy = when {
        pkg in ignored -> Policy.OFF
        else -> known[pkg]?.defaultPolicy ?: Policy.TITLE
    }
}
