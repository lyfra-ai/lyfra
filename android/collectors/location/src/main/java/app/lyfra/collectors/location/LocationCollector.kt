package app.lyfra.collectors.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.LocationSampleEntity
import app.lyfra.core.data.entity.TripEntity
import app.lyfra.core.model.LyfraTime
import java.time.LocalDate

/**
 * Location every ~30 min with balanced power (Wi-Fi/cell), batched by the fused provider so the
 * phone isn't woken for each fix. Fixes arrive at [receiverClass] via a PendingIntent.
 */
class LocationCollector(private val context: Context, private val db: LyfraDatabase) {

    /** Approximate-only location (~2 km) can't tell home from office; place learning needs precise. */
    fun hasPrecise() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasForeground() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    fun hasBackground() = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(receiverClass: Class<*>): Boolean {
        if (!hasForeground() || !hasBackground()) return false
        val req = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, INTERVAL_MS)
            .setMinUpdateIntervalMillis(15 * 60_000L)
            .setMaxUpdateDelayMillis(60 * 60_000L) // batch: deliver up to an hour of fixes at once
            .build()
        return try {
            LocationServices.getFusedLocationProviderClient(context).requestLocationUpdates(req, pendingIntent(receiverClass))
            true
        } catch (e: Exception) { Log.w(TAG, "Location updates failed", e); false }
    }

    fun stop(receiverClass: Class<*>) {
        LocationServices.getFusedLocationProviderClient(context).removeLocationUpdates(pendingIntent(receiverClass))
    }

    private fun pendingIntent(receiverClass: Class<*>) = PendingIntent.getBroadcast(
        context, 42, Intent(context, receiverClass).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE, // mutable: the provider adds the fixes
    )

    suspend fun onResult(intent: Intent): Int {
        val result = LocationResult.extractResult(intent) ?: return 0
        val rows = result.locations.map {
            LocationSampleEntity(it.time, it.latitude, it.longitude, it.accuracy, if (it.hasSpeed()) it.speed else null)
        }
        db.location().insertSamples(rows)
        return rows.size
    }

    /** Recompute learned places and the last [days] days' summaries; prune raw fixes after 90 days. */
    suspend fun summarise(now: Long, days: Int = 3): Int {
        val samples = db.location().samples(now - 30L * 86_400_000, now + 1)
        if (samples.isEmpty()) return 0
        val from = LocalDate.now(LyfraTime.ZONE).minusDays(31).toString()
        // Where workouts happen becomes "gym": Fitbit sessions plus the gym log (default 1 h).
        val workouts = gymWorkouts(from)
        val places = PlaceLearner.learn(samples, workouts, NamedPlaces.all(context))
        val today = LocalDate.now(LyfraTime.ZONE)
        val dates = (days - 1 downTo 0).map { today.minusDays(it.toLong()).toString() }
        val drives = db.location().tripsFrom(now - (days + 1) * 86_400_000L).map { it.start to (it.end ?: now) }
        val rows = PlaceLearner.daily(places, samples, dates, now, drives)
        db.location().upsertDaily(rows)
        // Distances for trips that have ended.
        db.location().tripsFrom(now - days * 86_400_000L).filter { it.end != null && it.km == null }.forEach { t ->
            val s = samples.filter { it.ts in t.start..t.end!! + 10 * 60_000L }
            val km = s.zipWithNext().sumOf { (a, b) -> PlaceLearner.distanceM(a.lat, a.lon, b.lat, b.lon) } / 1000
            if (s.size >= 2) db.location().upsertTrip(t.copy(km = Math.round(km * 10) / 10.0))
        }
        db.location().deleteSamplesBefore(now - 90L * 86_400_000)
        return rows.size
    }

    /** One fresh fix right now (for "I'm home, set it"), stored like any other sample. */
    @SuppressLint("MissingPermission")
    suspend fun currentFix(): android.location.Location? {
        if (!hasForeground()) return null
        val cts = com.google.android.gms.tasks.CancellationTokenSource()
        val loc = kotlinx.coroutines.withTimeoutOrNull(30_000) {
            kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { k ->
                LocationServices.getFusedLocationProviderClient(context)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { k.resume(it) { } }.addOnFailureListener { k.resume(null) { } }
                k.invokeOnCancellation { cts.cancel() }
            }
        }
        loc?.let { db.location().insertSamples(listOf(LocationSampleEntity(it.time, it.latitude, it.longitude, it.accuracy, if (it.hasSpeed()) it.speed else null))) }
        return loc
    }

    /** Learned places (home/office/gym from 30 days of fixes and workouts) plus the ones the user named. */
    suspend fun places(now: Long = System.currentTimeMillis()): PlaceLearner.Places {
        val samples = db.location().samples(now - 30L * 86_400_000, now + 1)
        val from = LocalDate.now(LyfraTime.ZONE).minusDays(31).toString()
        val workouts = gymWorkouts(from)
        return PlaceLearner.learn(samples, workouts, NamedPlaces.all(context))
    }

    /** Learned places (labels only) plus named ones, for the assistant. */
    suspend fun placeList(now: Long = System.currentTimeMillis()): List<Pair<String, String>> {
        val samples = db.location().samples(now - 30L * 86_400_000, now + 1)
        val from = LocalDate.now(LyfraTime.ZONE).minusDays(31).toString()
        val workouts = gymWorkouts(from)
        val p = PlaceLearner.learn(samples, workouts, emptyList())
        val named = NamedPlaces.all(context)
        return named.map { it.label to "you set it" } +
            listOfNotNull(p.home?.let { "home" }, p.office?.let { "office" }, p.gym?.let { "gym" }).filter { l -> named.none { it.label == l } }.map { it to "learned" }
    }

    data class Relabel(val label: String, val swappedWith: String?, val accuracyM: Float, val source: String)

    /**
     * Give a place a label without being there: take the spot another label points at ([from], learned or named),
     * or where the phone was at a past moment ([at]). With [swap], [from] gets [label]'s old spot (office ⇄ gym).
     */
    suspend fun relabel(label: String, from: String?, at: Long?, swap: Boolean, now: Long = System.currentTimeMillis()): Relabel {
        val p = places(now)
        val named = NamedPlaces.all(context)
        fun accOf(l: String) = named.firstOrNull { it.label == l }?.accuracyM ?: 100f
        val (lat, lon, acc, source) = when {
            at != null -> {
                val (a, b, c) = PlaceLearner.spotAt(db.location().samples(at - 3_600_000L, at + 3_600_000L), at)
                    ?: error("no location fixes within 30 minutes of that time")
                Quad(a, b, c, "where you were then")
            }
            from != null -> {
                val (a, b) = PlaceLearner.spotOf(p, from) ?: error("no place called \"$from\" (learned or saved)")
                Quad(a, b, accOf(from), "the spot labelled $from")
            }
            else -> error("say which place: from (a label) or at (a time)")
        }
        val old = PlaceLearner.spotOf(p, label)
        val ts = System.currentTimeMillis()
        NamedPlaces.set(context, NamedPlaces.Place(label, lat, lon, acc, ts))
        var swapped: String? = null
        if (swap && from != null && from != label && old != null) {
            NamedPlaces.set(context, NamedPlaces.Place(from, old.first, old.second, accOf(label), ts))
            swapped = from
        }
        summarise(now, days = 30)
        return Relabel(label, swapped, acc, source)
    }
    private data class Quad(val a: Double, val b: Double, val c: Float, val d: String)

    /** Car Bluetooth (car audio / hands-free) connected or disconnected → start or end a trip. */
    @SuppressLint("MissingPermission")
    suspend fun onBluetooth(device: BluetoothDevice?, connected: Boolean, now: Long = System.currentTimeMillis()) {
        if (!isCar(device)) return
        val open = db.location().openTrip("bluetooth")
        if (connected && open == null) {
            db.location().upsertTrip(TripEntity(now, null, LyfraTime.localDate(now), "bluetooth", "Car", null))
            Log.i(TAG, "Drive started (car Bluetooth)")
        } else if (!connected && open != null) {
            // A blip under 2 min isn't a drive.
            if (now - open.start < 2 * 60_000L) db.location().upsertTrip(open.copy(end = open.start)) else db.location().upsertTrip(open.copy(end = now))
            Log.i(TAG, "Drive ended after ${(now - open.start) / 60_000} min")
        }
    }

    @SuppressLint("MissingPermission")
    private fun isCar(d: BluetoothDevice?): Boolean {
        d ?: return false
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) return false
        val cls = try { d.bluetoothClass?.deviceClass } catch (_: SecurityException) { null }
        if (cls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO || cls == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE) return true
        val name = try { d.name } catch (_: SecurityException) { null } ?: return false
        return Regex("car|auto|maruti|suzuki|hyundai|tata|mahindra|honda|toyota|kia|skoda|volkswagen|vw|renault|nissan|mg |jeep|carplay|sync", RegexOption.IGNORE_CASE)
            .containsMatchIn(name)
    }

    companion object {
        const val TAG = "Lyfra/Location"
        const val ACTION = "app.lyfra.LOCATION"
        const val INTERVAL_MS = 30 * 60_000L
    }

    /**
     * Workouts that can teach "gym": the gym log plus Health Connect sessions, leaving out walks, runs, hikes
     * and rides (they happen anywhere, so a walk on a trip mustn't turn that town into the gym).
     */
    private suspend fun gymWorkouts(from: String): List<Pair<Long, Long>> =
        db.health().exerciseFrom(from).filterNot { OUTDOOR.containsMatchIn(it.type + " " + (it.title ?: "")) }.map { it.start to it.end } +
            db.plans().workoutsFrom(from).map { it.ts to it.ts + (it.durationMin ?: 60) * 60_000L }

    private val OUTDOOR = Regex("walk|run|jog|hik|cycl|bik|ride", RegexOption.IGNORE_CASE)
}
