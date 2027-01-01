package app.lyfra.util

import android.util.Log
import app.lyfra.collectors.location.PlaceLearner
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.WeatherDailyEntity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * Daily weather from Open-Meteo (free, no key, no account). Only a ~10 km area leaves the phone:
 * the home spot (or latest fix) rounded to one decimal place.
 */
object Weather {
    fun icon(code: Int?): String = when (code) {
        0 -> "☀️"; 1, 2 -> "🌤"; 3 -> "☁️"; 45, 48 -> "🌫"; in 51..67 -> "🌧"; in 71..77 -> "🌨"; in 80..82 -> "🌦"; in 95..99 -> "⛈"; else -> "🌡"
    }

    /** Fetches the last 92 days and today; returns the number of days stored. */
    suspend fun refresh(db: LyfraDatabase, now: Long = System.currentTimeMillis()): Int {
        val samples = db.location().samples(now - 60 * 86_400_000L, now + 1)
        if (samples.isEmpty()) return 0
        val home = PlaceLearner.learn(samples).home
        val lat = ((home?.lat ?: samples.last().lat) * 10).roundToInt() / 10.0
        val lon = ((home?.lon ?: samples.last().lon) * 10).roundToInt() / 10.0
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum,weather_code&timezone=auto&past_days=92&forecast_days=1"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15_000; readTimeout = 20_000 }
        val body = try {
            if (conn.responseCode !in 200..299) { Log.w("Lyfra/Weather", "HTTP ${conn.responseCode}"); return 0 }
            conn.inputStream.bufferedReader().readText()
        } finally { conn.disconnect() }
        val d = JSONObject(body).getJSONObject("daily")
        val time = d.getJSONArray("time")
        fun num(k: String, i: Int) = d.optJSONArray(k)?.let { if (it.isNull(i)) null else it.optDouble(i) }
        val rows = (0 until time.length()).map { i ->
            WeatherDailyEntity(time.getString(i), num("temperature_2m_max", i), num("temperature_2m_min", i), num("precipitation_sum", i), num("weather_code", i)?.toInt())
        }
        db.signals().upsertWeather(rows)
        return rows.size
    }
}
