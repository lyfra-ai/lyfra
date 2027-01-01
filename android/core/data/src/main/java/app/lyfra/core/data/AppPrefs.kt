package app.lyfra.core.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** Non-secret app settings and small bookkeeping values. */
class AppPrefs(context: Context) {
    val raw: SharedPreferences =
        context.applicationContext.getSharedPreferences("lyfra_prefs", Context.MODE_PRIVATE)

    var onboardingDone: Boolean
        get() = raw.getBoolean("onboarding_done", false)
        set(v) = raw.edit { putBoolean("onboarding_done", v) }

    /** Bumped when onboarding gains new permission pages, so it re-opens once after an update. */
    var onboardingVersion: Int
        get() = raw.getInt("onboarding_version", if (onboardingDone) 1 else 0)
        set(v) = raw.edit { putInt("onboarding_version", v) }

    /** Your own name, to recognise transfers to your own accounts (e.g. "Asha Desai"). */
    var ownerName: String?
        get() = raw.getString("owner_name", null)
        set(v) = raw.edit { putString("owner_name", v?.trim()?.ifEmpty { null }) }

    /** Global "Pause collection" switch. */
    var collectionPaused: Boolean
        get() = raw.getBoolean("collection_paused", false)
        set(v) = raw.edit { putBoolean("collection_paused", v) }

    var batteryCollectorEnabled: Boolean
        get() = raw.getBoolean("collector_battery", true)
        set(v) = raw.edit { putBoolean("collector_battery", v) }

    /** Learned battery capacity (mAh) from CHARGE_COUNTER / level; 0 if unknown. */
    var capacityMahEstimate: Int
        get() = raw.getInt("capacity_mah", 0)
        set(v) = raw.edit { putInt("capacity_mah", v) }

    /** Per-collector switch: usage, calendar, calls, health, sms, notifications. */
    fun collectorEnabled(name: String): Boolean = raw.getBoolean("collector_$name", true)
    fun setCollectorEnabled(name: String, on: Boolean) = raw.edit { putBoolean("collector_$name", on) }

    var lastServiceStart: Long
        get() = raw.getLong("last_service_start", 0L)
        set(v) = raw.edit { putLong("last_service_start", v) }
}
