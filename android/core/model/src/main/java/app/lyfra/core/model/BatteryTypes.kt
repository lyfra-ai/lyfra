package app.lyfra.core.model

/** How the phone is plugged in, from BatteryManager.EXTRA_PLUGGED. */
enum class PlugType {
    NONE, AC, USB, WIRELESS, DOCK, UNKNOWN;

    val isPlugged: Boolean get() = this != NONE
}

enum class NetType { NONE, WIFI, CELLULAR, ETHERNET, OTHER }

/** Minimal view of a battery sample used by the forecaster (pure, easy to test). */
data class BatteryPoint(
    val ts: Long,
    val level: Int,
    val plugged: Boolean,
    val screenOn: Boolean,
)

/** Result of a time-to-empty forecast. All times are epoch millis UTC. */
data class BatteryForecast(
    val computedAt: Long,
    val level: Int,
    /** Expected moment the level reaches 0%, at the user's usual pace. */
    val emptyAt: Long?,
    /** Expected moment the level reaches 15% (null if already at or below 15%). */
    val at15: Long?,
    /** Empty time if the screen stays off from now on. */
    val idleEmptyAt: Long?,
    /** p25–p75 band for [emptyAt]: soonest and latest plausible times. */
    val rangeSoonestEmptyAt: Long?,
    val rangeLatestEmptyAt: Long?,
    /** Hours of usable history behind the model; low values mean a rough guess. */
    val hoursOfHistory: Double,
)

data class ChargeEstimate(
    val fullAt: Long?,
    /** "system" (BatteryManager.computeChargeTimeRemaining) or "learned". */
    val source: String,
)
