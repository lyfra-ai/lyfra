package app.lyfra.util

import app.lyfra.collectors.location.PlaceLearner
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.TxnEntity
import app.lyfra.insights.Commute

/** Labels (home / office / elsewhere) derived on the phone from location fixes. Coordinates never leave here. */
object Whereabouts {
    private const val DAY = 24 * 3_600_000L

    private suspend fun places(db: LyfraDatabase, now: Long) =
        PlaceLearner.learn(db.location().samples(now - 60 * DAY, now + 1))

    suspend fun commutes(db: LyfraDatabase, now: Long = System.currentTimeMillis()): List<Commute> {
        val samples = db.location().samples(now - 60 * DAY, now + 1)
        val p = PlaceLearner.learn(samples)
        if (p.home == null || p.office == null) return emptyList()
        return PlaceLearner.legs(p, samples, db.location().tripsFrom(now - 60 * DAY))
            .filter { setOf(it.from, it.to) == setOf("home", "office") }
            .map { Commute(it.start, it.end, toOffice = it.to == "office") }
    }

    suspend fun now(db: LyfraDatabase, now: Long = System.currentTimeMillis()): String? {
        val last = db.location().samples(now - 45 * 60_000L, now + 1).lastOrNull { it.accuracyM <= 300 } ?: return null
        return PlaceLearner.labelOf(places(db, now), last.lat, last.lon)
    }

    /** Where each purchase happened: the nearest good fix within 20 min of the payment, labelled. */
    suspend fun spendPlaces(db: LyfraDatabase, txns: List<TxnEntity>, now: Long = System.currentTimeMillis()): Map<TxnEntity, String> {
        if (txns.isEmpty()) return emptyMap()
        val samples = db.location().samples(now - 60 * DAY, now + 1).filter { it.accuracyM <= 300 }
        if (samples.isEmpty()) return emptyMap()
        val p = PlaceLearner.learn(samples)
        return txns.mapNotNull { t ->
            val s = samples.filter { kotlin.math.abs(it.ts - t.ts) <= 20 * 60_000L }.minByOrNull { kotlin.math.abs(it.ts - t.ts) } ?: return@mapNotNull null
            t to PlaceLearner.labelOf(p, s.lat, s.lon)
        }.toMap()
    }

    /** Where the user was around each payment: the nearest good fix within 30 min, as a label and coarse area. */
    data class SpendSpot(val spot: PlaceLearner.Spot, val minutesOff: Int)
    fun spendSpots(p: PlaceLearner.Places, samples: List<app.lyfra.core.data.entity.LocationSampleEntity>, txns: List<TxnEntity>): Map<String, SpendSpot> {
        val good = samples.filter { it.accuracyM <= 300 }.sortedBy { it.ts }
        if (good.isEmpty()) return emptyMap()
        val times = good.map { it.ts }
        return txns.mapNotNull { t ->
            val i = times.binarySearch(t.ts).let { if (it >= 0) it else -it - 1 }
            val s = listOfNotNull(good.getOrNull(i - 1), good.getOrNull(i)).minByOrNull { kotlin.math.abs(it.ts - t.ts) } ?: return@mapNotNull null
            val off = kotlin.math.abs(s.ts - t.ts)
            if (off > 30 * 60_000L) null else t.sourceRef to SpendSpot(PlaceLearner.spot(p, s.lat, s.lon), (off / 60_000).toInt())
        }.toMap()
    }
}
