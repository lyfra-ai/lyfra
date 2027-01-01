package app.lyfra.core.data

import app.lyfra.core.data.entity.BatteryForecastEntity
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.model.BatteryPoint
import app.lyfra.core.model.PlugType
import kotlinx.coroutines.flow.Flow

class BatteryRepository(private val db: LyfraDatabase) {
    private val samples = db.batterySamples()
    private val forecasts = db.batteryForecasts()

    suspend fun insertSample(sample: BatterySampleEntity): Long = samples.insert(sample)
    suspend fun latestSample(): BatterySampleEntity? = samples.latest()
    fun observeLatest(): Flow<BatterySampleEntity?> = samples.observeLatest()
    fun observeSince(since: Long): Flow<List<BatterySampleEntity>> = samples.observeSince(since)
    fun observeRecent(limit: Int): Flow<List<BatterySampleEntity>> = samples.observeRecent(limit)
    fun observeSampleCount(): Flow<Int> = samples.observeCount()
    suspend fun samplesSince(since: Long): List<BatterySampleEntity> = samples.since(since)
    suspend fun pointsSince(since: Long): List<BatteryPoint> = samples.since(since).map { it.toPoint() }
    suspend fun recentDischargeRawCurrents(limit: Int = 200): List<Long> = samples.recentDischargeRawCurrents(limit)
    suspend fun pruneSamples(before: Long): Int = samples.deleteBefore(before)

    suspend fun logForecast(f: BatteryForecastEntity): Long = forecasts.insert(f)
    fun observeResolvedForecasts(limit: Int = 50): Flow<List<BatteryForecastEntity>> = forecasts.observeResolved(limit)
    fun observeForecastCount(): Flow<Int> = forecasts.observeCount()

    /** Level just crossed 15% while unplugged: score every pending forecast. */
    suspend fun resolveForecastsAt15(actualTs: Long) {
        for (f in forecasts.pending()) {
            val err = f.predicted15At?.let { ((it - actualTs) / 60_000L).toInt() }
            forecasts.resolve(f.id, actualTs, err)
        }
    }

    /** Charger connected before 15%: pending forecasts can no longer be scored. */
    suspend fun markForecastsPlugged() = forecasts.markPendingPlugged()
}

fun BatterySampleEntity.toPoint() = BatteryPoint(
    ts = ts,
    level = level,
    plugged = plugged != PlugType.NONE.name,
    screenOn = screenOn,
)
