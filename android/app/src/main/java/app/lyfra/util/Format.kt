package app.lyfra.util

import android.content.Context
import android.content.pm.PackageManager
import java.text.NumberFormat
import java.util.Locale

/** ₹ with Indian digit grouping (₹1,23,456). */
object Money {
    private val fmt = NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN")).apply { maximumFractionDigits = 0 }
    fun rupees(paise: Long): String = "₹" + fmt.format(paise / 100.0)
    fun short(paise: Long): String {
        val r = paise / 100.0
        return when {
            r >= 1_00_000 -> "₹%.1fL".format(r / 1_00_000)
            r >= 1_000 -> "₹%.1fk".format(r / 1_000)
            else -> "₹%.0f".format(r)
        }
    }
}

/** Cached package → app name. */
class AppLabels(private val context: Context) {
    private val cache = HashMap<String, String>()
    fun label(pkg: String): String = cache.getOrPut(pkg) {
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    companion object {
        /** Launchers and system UI aren't "screen time" in any useful sense. */
        val HIDDEN: Set<String> get() = setOf(
            "com.sec.android.app.launcher", "com.google.android.apps.nexuslauncher", "com.android.launcher3",
            "com.android.systemui", "com.samsung.android.app.aodservice", "com.android.settings",
            "com.samsung.android.honeyboard", "com.google.android.inputmethod.latin",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            // Calls and Android Auto (car display) aren't time spent using the phone.
            "com.samsung.android.incallui", "com.android.incallui", "com.google.android.dialer.incallui", "com.google.android.projection.gearhead",
        ) + app.lyfra.core.model.OwnApp.ids
    }
}
