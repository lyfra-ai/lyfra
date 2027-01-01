package app.lyfra.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One battery sample. Written only when the level moves by 1%, the plug state changes,
 * or a device event (screen, power-save, doze) happens — roughly 100–300 rows a day.
 */
@Entity(
    tableName = "battery_sample",
    indices = [Index("ts"), Index("local_date")],
)
data class BatterySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val level: Int,
    /** PlugType name: NONE/AC/USB/WIRELESS/DOCK/UNKNOWN. */
    val plugged: String,
    /** charging / discharging / full / not_charging / unknown. */
    val status: String,
    @ColumnInfo(name = "temp_c") val tempC: Float?,
    @ColumnInfo(name = "voltage_mv") val voltageMv: Int?,
    /** Normalised: µA, negative = discharging. Null when the phone reports nothing useful. */
    @ColumnInfo(name = "current_ua") val currentUa: Long?,
    /** As reported by BATTERY_PROPERTY_CURRENT_NOW, kept for debugging OEM quirks. */
    @ColumnInfo(name = "current_raw") val currentRaw: Long?,
    @ColumnInfo(name = "charge_counter_uah") val chargeCounterUah: Long?,
    @ColumnInfo(name = "screen_on") val screenOn: Boolean,
    @ColumnInfo(name = "power_save") val powerSave: Boolean,
    @ColumnInfo(name = "device_idle") val deviceIdle: Boolean,
    /** NetType name. */
    val network: String,
    /** 0–255 (or OEM range), null if unreadable. */
    val brightness: Int?,
    @ColumnInfo(name = "brightness_auto") val brightnessAuto: Boolean?,
    @ColumnInfo(name = "fg_package") val fgPackage: String?,
    /** Why the sample was taken: level, plug, screen_on, screen_off, power_save, idle, start. */
    val reason: String,
)

/** Every forecast we show is logged so we can measure accuracy later (spec 5.2). */
@Entity(tableName = "battery_forecast", indices = [Index("ts")])
data class BatteryForecastEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val level: Int,
    @ColumnInfo(name = "predicted_empty_at") val predictedEmptyAt: Long?,
    @ColumnInfo(name = "predicted_15_at") val predicted15At: Long?,
    @ColumnInfo(name = "idle_empty_at") val idleEmptyAt: Long?,
    @ColumnInfo(name = "actual_15_at") val actual15At: Long?,
    /** predicted − actual, minutes. Positive = we said later than it happened (too optimistic). */
    @ColumnInfo(name = "error_min") val errorMin: Int?,
    /** pending → hit (reached 15%) or plugged (charged before reaching 15%). */
    val outcome: String,
)

/** Daily totals of Lyfra's own work, for the self-cost card (spec 5.5). */
@Entity(tableName = "app_self_cost")
data class AppSelfCostEntity(
    @PrimaryKey val date: String,
    @ColumnInfo(name = "cpu_ms") val cpuMs: Long,
    val wakeups: Int,
    /** Broadcasts/callbacks handled while already awake (cheap, counted for transparency). */
    val events: Int,
    @ColumnInfo(name = "net_bytes") val netBytes: Long,
    @ColumnInfo(name = "rows_written") val rowsWritten: Int,
    @ColumnInfo(name = "est_mj") val estMilliJoules: Double,
    @ColumnInfo(name = "est_battery_pct") val estBatteryPct: Double,
)

/** One row per background job run, feeding the Debug screen's 24h budget table. */
@Entity(tableName = "job_run", indices = [Index("start_ts")])
data class JobRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val job: String,
    @ColumnInfo(name = "start_ts") val startTs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "cpu_ms") val cpuMs: Long,
    @ColumnInfo(name = "net_bytes") val netBytes: Long,
    val ok: Boolean,
    val note: String?,
)
