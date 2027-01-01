package app.lyfra.collectors.location

import app.lyfra.core.data.entity.LocationDailyEntity
import app.lyfra.core.data.entity.LocationSampleEntity
import app.lyfra.core.model.LyfraTime
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Learns the user's places from raw fixes, entirely on the phone: home = where they are most at
 * night, office = weekday-daytime place other than home. Everything else is "elsewhere". Output is
 * labels and minutes only; no coordinates leave the phone.
 */
object PlaceLearner {
    private const val RADIUS_M = 200.0
    private const val MAX_GAP_MS = 2 * 3_600_000L
    private const val GYM_MAX_FROM_HOME_M = 25_000.0

    data class Cluster(val lat: Double, val lon: Double, var n: Int, var night: Int, var workday: Int, var workout: Int = 0, val workoutDays: MutableSet<java.time.LocalDate> = HashSet())
    data class Places(val home: Cluster?, val office: Cluster?, val clusters: List<Cluster>, val gym: Cluster? = null, val named: List<NamedPlaces.Place> = emptyList())

    fun distanceM(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(bLat - aLat); val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }

    /** Greedy clustering of accurate fixes into ~200 m places. */
    /** [workouts]: (start, end) of workouts (Fitbit sessions, gym log); the place they happen most becomes "gym". */
    fun learn(samples: List<LocationSampleEntity>, workouts: List<Pair<Long, Long>> = emptyList(), named: List<NamedPlaces.Place> = emptyList()): Places {
        val clusters = mutableListOf<Cluster>()
        val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        var last: Cluster? = null
        for (s in samples.filter { it.accuracyM <= 300 }) {
            // Consecutive fixes are usually at the same spot: try the last cluster before scanning them all.
            val c = last?.takeIf { distanceM(it.lat, it.lon, s.lat, s.lon) <= RADIUS_M }
                ?: run {
                    var best: Cluster? = null; var bestD = Double.MAX_VALUE
                    for (k in clusters) { val d = distanceM(k.lat, k.lon, s.lat, s.lon); if (d < bestD) { bestD = d; best = k } }
                    best?.takeIf { bestD <= RADIUS_M }
                }
                ?: Cluster(s.lat, s.lon, 0, 0, 0).also { clusters += it }
            last = c
            c.n++
            val t = java.time.Instant.ofEpochMilli(s.ts).atZone(LyfraTime.ZONE)
            val h = t.hour
            // Evening and night (21:00–08:00): where the phone spends them is home. Doze leaves few fixes
            // in the small hours, so 23–06 alone was too narrow to ever learn it.
            if (h >= 21 || h < 8) c.night++
            if (t.dayOfWeek !in weekend && h in 10..17) c.workday++
            if (workouts.any { (a, b) -> s.ts in (a - 10 * 60_000L)..(b + 10 * 60_000L) }) { c.workout++; c.workoutDays += t.toLocalDate() }
        }
        val home = clusters.filter { it.night >= 3 }.maxByOrNull { it.night }
        val office = clusters.filter { it !== home && it.workday >= 6 }.maxByOrNull { it.workday }
        // The gym is somewhere you train on more than one day, and near enough to home to be a regular place:
        // one workout on a trip 40 km away must not become the gym.
        val gym = clusters.filter { c ->
            c !== home && c !== office && c.workout >= 2 && c.workoutDays.size >= 2 &&
                (home == null || distanceM(home.lat, home.lon, c.lat, c.lon) <= GYM_MAX_FROM_HOME_M)
        }.maxByOrNull { it.workoutDays.size * 1000 + it.workout }
        return Places(home, office, clusters, gym, named)
    }

    /** A drive labelled by where it started and ended (from the nearest good fixes around each end). */
    data class Leg(val start: Long, val end: Long, val from: String, val to: String)

    fun legs(p: Places, samples: List<LocationSampleEntity>, trips: List<app.lyfra.core.data.entity.TripEntity>): List<Leg> {
        val good = samples.filter { it.accuracyM <= 300 }
        fun near(t: Long, before: Long, after: Long) = good.filter { it.ts in (t - before)..(t + after) }.minByOrNull { kotlin.math.abs(it.ts - t) }
        return trips.mapNotNull { t ->
            val end = t.end ?: return@mapNotNull null
            if (end - t.start !in 5 * 60_000L..3 * 3_600_000L) return@mapNotNull null
            val a = near(t.start, 30 * 60_000L, 5 * 60_000L) ?: return@mapNotNull null
            val b = near(end, 5 * 60_000L, 30 * 60_000L) ?: return@mapNotNull null
            Leg(t.start, end, labelOf(p, a.lat, a.lon), labelOf(p, b.lat, b.lon))
        }
    }

    /** A place the user named wins over a learned one. */
    fun labelOf(p: Places, lat: Double, lon: Double): String {
        p.named.filter { distanceM(it.lat, it.lon, lat, lon) <= it.radiusM }.minByOrNull { distanceM(it.lat, it.lon, lat, lon) }?.let { return it.label }
        return learnedLabel(p, lat, lon)
    }

    /**
     * A coarse "where" for a fix that isn't a known place: distance and compass direction from home
     * ("about 12 km NE of home"), never coordinates or an address. Null when home isn't learned yet.
     */
    fun area(p: Places, lat: Double, lon: Double): String? {
        val h = p.home ?: return null
        val m = distanceM(h.lat, h.lon, lat, lon)
        if (m < 1_000) return "within 1 km of home"
        val km = (m / 1000).let { if (it < 10) Math.round(it).toInt() else (Math.round(it / 5) * 5).toInt() }
        val y = sin(Math.toRadians(lon - h.lon)) * cos(Math.toRadians(lat))
        val x = cos(Math.toRadians(h.lat)) * sin(Math.toRadians(lat)) - sin(Math.toRadians(h.lat)) * cos(Math.toRadians(lat)) * cos(Math.toRadians(lon - h.lon))
        val bearing = (Math.toDegrees(kotlin.math.atan2(y, x)) + 360) % 360
        val dir = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((bearing + 22.5) / 45).toInt() % 8]
        return "about $km km $dir of home"
    }

    /** Where a fix was: a place label, plus a coarse area (see [area]) when it's "elsewhere". */
    data class Spot(val label: String, val area: String?)
    fun spot(p: Places, lat: Double, lon: Double): Spot = labelOf(p, lat, lon).let { Spot(it, if (it == "elsewhere") area(p, lat, lon) else null) }

    /** A run of consecutive good fixes at the same spot (start = first fix, end = last fix). */
    data class Stay(val start: Long, val end: Long, val spot: Spot)
    fun stays(p: Places, samples: List<LocationSampleEntity>): List<Stay> {
        val out = mutableListOf<Stay>()
        for (s in samples.filter { it.accuracyM <= 300 }.sortedBy { it.ts }) {
            val sp = spot(p, s.lat, s.lon)
            val last = out.lastOrNull()
            if (last != null && last.spot == sp && s.ts - last.end <= MAX_GAP_MS) out[out.lastIndex] = last.copy(end = s.ts)
            else out += Stay(s.ts, s.ts, sp)
        }
        return out
    }

    /** A learned label the user has also named is theirs: the learned spot no longer gets it (so a swapped office/gym stays swapped). */
    private fun learnedLabel(p: Places, lat: Double, lon: Double): String {
        val named = p.named.mapTo(HashSet()) { it.label }
        return when {
            "home" !in named && p.home != null && distanceM(p.home.lat, p.home.lon, lat, lon) <= RADIUS_M -> "home"
            "office" !in named && p.office != null && distanceM(p.office.lat, p.office.lon, lat, lon) <= RADIUS_M -> "office"
            "gym" !in named && p.gym != null && distanceM(p.gym.lat, p.gym.lon, lat, lon) <= RADIUS_M -> "gym"
            else -> "elsewhere"
        }
    }

    /** Where a label currently points: the user's named spot, else the learned cluster. */
    fun spotOf(p: Places, label: String): Pair<Double, Double>? =
        p.named.firstOrNull { it.label == label }?.let { it.lat to it.lon }
            ?: when (label) { "home" -> p.home; "office" -> p.office; "gym" -> p.gym; else -> null }?.let { it.lat to it.lon }

    /**
     * Where the phone was around [at] (±30 min): the median of the good fixes, and how spread out they were.
     * Null when there are no usable fixes then.
     */
    fun spotAt(samples: List<LocationSampleEntity>, at: Long): Triple<Double, Double, Float>? {
        val near = samples.filter { kotlin.math.abs(it.ts - at) <= 30 * 60_000L }
        val good = near.filter { it.accuracyM <= 100 }.ifEmpty { near.filter { it.accuracyM <= 300 } }
        if (good.isEmpty()) return null
        val lat = good.map { it.lat }.sorted()[good.size / 2]
        val lon = good.map { it.lon }.sorted()[good.size / 2]
        val spread = good.map { distanceM(lat, lon, it.lat, it.lon) }.sorted()[good.size / 2]
        return Triple(lat, lon, maxOf(spread.toFloat(), good.minOf { it.accuracyM }))
    }

    /** Minutes at home/office/elsewhere per day (a fix's label holds until the next fix, max 2 h), and km travelled. */
    /**
     * [trips]: drives (start, end). Between two fixes at the same place with no drive in between, the phone
     * was there the whole time: Android only stops giving fixes while the phone lies still (Doze), so a quiet
     * night at home counts as home instead of "no fix".
     */
    fun daily(p: Places, samples: List<LocationSampleEntity>, dates: List<String>, now: Long, trips: List<Pair<Long, Long>> = emptyList()): List<LocationDailyEntity> {
        val good = samples.filter { it.accuracyM <= 300 }.sortedBy { it.ts }
        val labels = good.map { labelOf(p, it.lat, it.lon) }
        return dates.map { d ->
            val ds = LyfraTime.dayStartOf(d); val de = minOf(ds + 86_400_000L, now)
            var home = 0L; var office = 0L; var gym = 0L; var elsewhere = 0L; var km = 0.0
            val visited = HashSet<Int>()
            for (i in good.indices) {
                val a = good[i]
                val next = good.getOrNull(i + 1)?.ts ?: now
                val stayed = i + 1 < good.size && labels[i] != "elsewhere" && labels[i] == labels[i + 1] &&
                    next - a.ts <= 16 * 3_600_000L && trips.none { (t0, t1) -> t1 > a.ts && t0 < next }
                val s = maxOf(a.ts, ds); val e = minOf(next, if (stayed) next else a.ts + MAX_GAP_MS, de)
                if (e > s) when (labels[i]) { "home" -> home += e - s; "office" -> office += e - s; "gym" -> gym += e - s; else -> elsewhere += e - s }
                if (a.ts in ds until de) {
                    good.getOrNull(i + 1)?.let { b -> if (b.ts < de) km += distanceM(a.lat, a.lon, b.lat, b.lon) / 1000 }
                    p.clusters.indexOfFirst { distanceM(it.lat, it.lon, a.lat, a.lon) <= RADIUS_M }.takeIf { it >= 0 }?.let { visited += it }
                }
            }
            val known = (home + office + gym + elsewhere) / 60_000
            val span = (de - ds).coerceAtLeast(0) / 60_000
            LocationDailyEntity(
                localDate = d, homeMin = (home / 60_000).toInt(), officeMin = (office / 60_000).toInt(),
                elsewhereMin = (elsewhere / 60_000).toInt(), unknownMin = (span - known).coerceAtLeast(0).toInt(),
                km = Math.round(km * 10) / 10.0, placesVisited = visited.size, officeDay = office >= 2 * 3_600_000L,
                gymMin = (gym / 60_000).toInt(),
            )
        }
    }
}
