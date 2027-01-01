package app.lyfra.collectors.battery.forecast

import app.lyfra.core.model.BatteryForecast
import app.lyfra.core.model.LyfraTime

/** Plain-English wording for forecasts (spec 5.2). */
object ForecastText {
    fun headline(f: BatteryForecast): String {
        val empty = f.emptyAt ?: return "Not enough data to estimate yet."
        val left = LyfraTime.duration(empty - f.computedAt)
        val sb = StringBuilder("At your usual pace, ~$left left (empty around ${LyfraTime.clockRelative(empty, f.computedAt)}).")
        f.at15?.let { sb.append(" Hits 15% around ${LyfraTime.clockRelative(it, f.computedAt)}.") }
        return sb.toString()
    }

    fun short(f: BatteryForecast): String {
        val empty = f.emptyAt ?: return "learning…"
        return "~${LyfraTime.duration(empty - f.computedAt)} left"
    }

    fun range(f: BatteryForecast): String? {
        val lo = f.rangeSoonestEmptyAt ?: return null
        val hi = f.rangeLatestEmptyAt ?: return null
        return "Likely range: ${LyfraTime.duration(lo - f.computedAt)} – ${LyfraTime.duration(hi - f.computedAt)} (p25–p75 of your past days)."
    }

    fun idle(f: BatteryForecast): String? {
        val idle = f.idleEmptyAt ?: return null
        return "If you stop using it now: ~${LyfraTime.duration(idle - f.computedAt)} (around ${LyfraTime.clockRelative(idle, f.computedAt)})."
    }

    fun confidence(f: BatteryForecast): String? = when {
        f.hoursOfHistory < 6 -> "Still learning your pattern (${"%.1f".format(f.hoursOfHistory)} h unplugged data). Treat this as a rough guess."
        f.hoursOfHistory < 48 -> "Based on ${f.hoursOfHistory.toInt()} h of history; gets sharper over the first week."
        else -> null
    }
}
