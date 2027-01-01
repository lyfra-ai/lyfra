package app.lyfra.ui.battery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lyfra.collectors.battery.BatteryHealthInfo
import app.lyfra.collectors.battery.BatteryHealthReader
import app.lyfra.collectors.battery.BatteryReader
import app.lyfra.collectors.battery.forecast.BatteryForecaster
import app.lyfra.collectors.battery.forecast.DrainModel
import app.lyfra.collectors.battery.forecast.ForecastEngine
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.SelfCostRepository
import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.model.BatteryForecast
import app.lyfra.core.model.ChargeEstimate
import app.lyfra.core.model.PlugType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ChartRange(val label: String, val ms: Long) {
    DAY("24h", 24 * 3_600_000L), WEEK("7d", 7 * 24 * 3_600_000L)
}

data class BatteryUiState(
    val latest: BatterySampleEntity? = null,
    val forecast: BatteryForecast? = null,
    val charge: ChargeEstimate? = null,
    val model: DrainModel? = null,
    val range: ChartRange = ChartRange.DAY,
    val chartSamples: List<BatterySampleEntity> = emptyList(),
    val chartFrom: Long = 0,
    val chartTo: Long = 0,
    val health: BatteryHealthInfo? = null,
    val selfCost: List<AppSelfCostEntity> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BatteryViewModel @Inject constructor(
    private val repo: BatteryRepository,
    private val engine: ForecastEngine,
    private val reader: BatteryReader,
    private val healthReader: BatteryHealthReader,
    selfCostRepo: SelfCostRepository,
) : ViewModel() {
    private val range = MutableStateFlow(ChartRange.DAY)
    private val health = MutableStateFlow<BatteryHealthInfo?>(null)

    private data class Derived(val latest: BatterySampleEntity?, val f: BatteryForecast?, val c: ChargeEstimate?, val m: DrainModel?)

    private val derived = repo.observeLatest().map { latest ->
        if (latest == null) return@map Derived(null, null, null, null)
        val model = engine.model()
        val now = System.currentTimeMillis()
        if (latest.plugged != PlugType.NONE.name) {
            val sys = reader.chargeTimeRemainingMs()
            val ce = if (sys != null) ChargeEstimate(now + sys, "system")
            else ChargeEstimate(BatteryForecaster.learnedFullAt(model, now, latest.level), "learned")
            Derived(latest, null, ce, model)
        } else {
            Derived(latest, BatteryForecaster.forecast(model, now, latest.level), null, model)
        }
    }

    private val chart = range.flatMapLatest { r ->
        val from = System.currentTimeMillis() - r.ms
        repo.observeSince(from).map { Triple(r, from, it) }
    }

    val state: StateFlow<BatteryUiState> = combine(derived, chart, health, selfCostRepo.observeRecent(7)) { d, c, h, sc ->
        BatteryUiState(
            latest = d.latest, forecast = d.f, charge = d.c, model = d.m,
            range = c.first, chartSamples = c.third, chartFrom = c.second, chartTo = System.currentTimeMillis(),
            health = h, selfCost = sc,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BatteryUiState())

    init { refreshHealth() }

    fun setRange(r: ChartRange) { range.value = r }

    fun refreshHealth() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { health.value = healthReader.read() }
    }
}
