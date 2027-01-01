package app.lyfra.collectors.location

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Places the user named ("I'm home, set it"). Kept only on the phone, encrypted with a Keystore key;
 * only the labels are ever shared with the assistant.
 */
object NamedPlaces {
    data class Place(val label: String, val lat: Double, val lon: Double, val accuracyM: Float, val setAt: Long) {
        /** A rough fix gets a wider circle so it still catches the place. */
        val radiusM: Double get() = maxOf(150.0, minOf(accuracyM.toDouble(), 600.0))
    }

    /** Kept in the Keystore-encrypted store (like the database key): these are coordinates. */
    private fun store(ctx: Context) = app.lyfra.core.data.DatabaseKeyStore(ctx)

    fun all(ctx: Context): List<Place> = runCatching {
        val a = JSONArray(store(ctx).getSecret("named_places") ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { Place(it.getString("label"), it.getDouble("lat"), it.getDouble("lon"), it.getDouble("acc").toFloat(), it.getLong("at")) }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, l: List<Place>) = store(ctx).setSecret("named_places", JSONArray().apply {
        l.forEach { put(JSONObject().put("label", it.label).put("lat", it.lat).put("lon", it.lon).put("acc", it.accuracyM.toDouble()).put("at", it.setAt)) }
    }.toString())

    /** Setting a label again moves it. */
    fun set(ctx: Context, p: Place) = save(ctx, all(ctx).filter { it.label != p.label } + p)
    fun remove(ctx: Context, label: String): Boolean { val l = all(ctx); save(ctx, l.filter { it.label != label }); return l.any { it.label == label } }

    /**
     * Off unless the user turns it on in Settings: lets their AI ask where they are right now and get the
     * coordinates and street or area name. Without it, the AI only ever sees place labels.
     */
    fun shareExactOnRequest(ctx: Context): Boolean = ctx.getSharedPreferences("lyfra_location_share", Context.MODE_PRIVATE).getBoolean("on", false)
    fun setShareExactOnRequest(ctx: Context, on: Boolean) = ctx.getSharedPreferences("lyfra_location_share", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
}
