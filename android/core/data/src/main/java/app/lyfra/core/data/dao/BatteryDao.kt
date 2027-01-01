package app.lyfra.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.data.entity.BatteryForecastEntity
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.data.entity.JobRunEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BatterySampleDao {
    @Insert
    suspend fun insert(sample: BatterySampleEntity): Long

    @Query("SELECT * FROM battery_sample WHERE ts >= :since ORDER BY ts ASC")
    suspend fun since(since: Long): List<BatterySampleEntity>

    @Query("SELECT * FROM battery_sample WHERE ts >= :since ORDER BY ts ASC")
    fun observeSince(since: Long): Flow<List<BatterySampleEntity>>

    @Query("SELECT * FROM battery_sample ORDER BY ts DESC LIMIT 1")
    fun observeLatest(): Flow<BatterySampleEntity?>

    @Query("SELECT * FROM battery_sample ORDER BY ts DESC LIMIT 1")
    suspend fun latest(): BatterySampleEntity?

    @Query("SELECT * FROM battery_sample ORDER BY ts DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<BatterySampleEntity>>

    @Query("SELECT current_raw FROM battery_sample WHERE current_raw IS NOT NULL AND current_raw != 0 AND plugged = 'NONE' ORDER BY ts DESC LIMIT :limit")
    suspend fun recentDischargeRawCurrents(limit: Int): List<Long>

    @Query("SELECT COUNT(*) FROM battery_sample")
    fun observeCount(): Flow<Int>

    @Query("DELETE FROM battery_sample WHERE ts < :before")
    suspend fun deleteBefore(before: Long): Int
}

@Dao
interface BatteryForecastDao {
    @Insert
    suspend fun insert(forecast: BatteryForecastEntity): Long

    @Query("SELECT * FROM battery_forecast WHERE outcome = 'pending' ORDER BY ts ASC")
    suspend fun pending(): List<BatteryForecastEntity>

    @Query("UPDATE battery_forecast SET actual_15_at = :actual, error_min = :errorMin, outcome = 'hit' WHERE id = :id")
    suspend fun resolve(id: Long, actual: Long, errorMin: Int?)

    @Query("UPDATE battery_forecast SET outcome = 'plugged' WHERE outcome = 'pending'")
    suspend fun markPendingPlugged(): Int

    @Query("SELECT * FROM battery_forecast WHERE outcome = 'hit' AND error_min IS NOT NULL ORDER BY ts DESC LIMIT :limit")
    fun observeResolved(limit: Int): Flow<List<BatteryForecastEntity>>

    @Query("SELECT COUNT(*) FROM battery_forecast")
    fun observeCount(): Flow<Int>
}

@Dao
interface SelfCostDao {
    @Upsert
    suspend fun upsert(row: AppSelfCostEntity)

    @Query("SELECT * FROM app_self_cost WHERE date = :date")
    suspend fun forDate(date: String): AppSelfCostEntity?

    @Query("SELECT * FROM app_self_cost ORDER BY date DESC LIMIT :days")
    fun observeRecent(days: Int): Flow<List<AppSelfCostEntity>>

    @Query("SELECT * FROM app_self_cost ORDER BY date DESC LIMIT :days")
    suspend fun recentOnce(days: Int): List<AppSelfCostEntity>

    @Insert
    suspend fun insertJobRun(run: JobRunEntity): Long

    @Query("SELECT * FROM job_run WHERE start_ts >= :since ORDER BY start_ts DESC")
    fun observeJobRunsSince(since: Long): Flow<List<JobRunEntity>>

    @Query("DELETE FROM job_run WHERE start_ts < :before")
    suspend fun deleteJobRunsBefore(before: Long): Int
}
