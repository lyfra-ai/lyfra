package app.lyfra.collectors.battery.forecast

import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.entity.BatteryForecastEntity
import app.lyfra.core.model.BatteryForecast
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Caches the drain model (rebuilt at most hourly) so per-sample forecasts are cheap. */
class ForecastEngine(
    private val repo: BatteryRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    @Volatile private var cached: DrainModel? = null

    suspend fun model(forceRebuild: Boolean = false): DrainModel = lock.withLock {
        val now = clock()
        val c = cached
        if (!forceRebuild && c != null && now - c.builtAt < 60 * 60_000L) return c
        val points = repo.pointsSince(now - BatteryForecaster.WINDOW_MS)
        BatteryForecaster.buildModel(points, now).also { cached = it }
    }

    suspend fun forecast(level: Int): BatteryForecast = BatteryForecaster.forecast(model(), clock(), level)

    /** Called by the hourly worker while unplugged and above 15%. */
    suspend fun logForecast(level: Int): BatteryForecast {
        val f = BatteryForecaster.forecast(model(forceRebuild = true), clock(), level)
        repo.logForecast(
            BatteryForecastEntity(
                ts = f.computedAt,
                level = level,
                predictedEmptyAt = f.emptyAt,
                predicted15At = f.at15,
                idleEmptyAt = f.idleEmptyAt,
                actual15At = null,
                errorMin = null,
                outcome = "pending",
            ),
        )
        return f
    }
}
