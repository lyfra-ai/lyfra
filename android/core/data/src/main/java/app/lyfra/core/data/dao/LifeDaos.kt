package app.lyfra.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import app.lyfra.core.data.entity.AppUsageHourlyEntity
import app.lyfra.core.data.entity.CalendarEventEntity
import app.lyfra.core.data.entity.CallDailyEntity
import app.lyfra.core.data.entity.CollectorStateEntity
import app.lyfra.core.data.entity.ExerciseSessionEntity
import app.lyfra.core.data.entity.HealthDailyEntity
import app.lyfra.core.data.entity.InsightEntity
import app.lyfra.core.data.entity.IntakeEntity
import app.lyfra.core.data.entity.SyncSentEntity
import app.lyfra.core.data.entity.LocationSampleEntity
import app.lyfra.core.data.entity.TripEntity
import app.lyfra.core.data.entity.LocationDailyEntity
import app.lyfra.core.data.entity.PhoneDailyEntity
import app.lyfra.core.data.entity.MediaSessionEntity
import app.lyfra.core.data.entity.DeviceEventEntity
import app.lyfra.core.data.entity.RuleStateEntity
import app.lyfra.core.data.entity.HeartHourlyEntity
import app.lyfra.core.data.entity.MerchantOverrideEntity
import app.lyfra.core.data.entity.NotificationEventEntity
import app.lyfra.core.data.entity.PlaceEntity
import app.lyfra.core.data.entity.ScreenSessionEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import app.lyfra.core.data.entity.TxnEntity
import kotlinx.coroutines.flow.Flow

data class AppCount(val pkg: String, val label: String?, val count: Int)
data class CategoryTotal(val category: String, val totalPaise: Long, val count: Int)
data class MerchantTotal(val merchant: String, val category: String, val totalPaise: Long, val count: Int, val lastTs: Long)
data class PackageTotal(val pkg: String, val seconds: Long, val launches: Int)
data class DayTotal(val localDate: String, val value: Long)
data class HourTotal(val hourStart: Long, val value: Long)

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notification_event WHERE ts >= :from AND ts < :to ORDER BY ts")
    suspend fun between(from: Long, to: Long): List<NotificationEventEntity>

    @Insert
    suspend fun insert(e: NotificationEventEntity): Long

    @Query("SELECT * FROM notification_event ORDER BY ts DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<NotificationEventEntity>>

    @Query("SELECT * FROM notification_event WHERE parsed_type IS NOT NULL ORDER BY ts DESC LIMIT :limit")
    fun observeRecentParsed(limit: Int): Flow<List<NotificationEventEntity>>

    /** One day's notifications, newest first (the Today card's day view). */
    @Query("SELECT * FROM notification_event WHERE local_date = :date ORDER BY ts DESC LIMIT :limit")
    fun observeOnDate(date: String, limit: Int): Flow<List<NotificationEventEntity>>

    @Query("SELECT package AS pkg, MAX(app_label) AS label, COUNT(*) AS count FROM notification_event WHERE local_date = :date GROUP BY package ORDER BY count DESC")
    fun observeCountsForDate(date: String): Flow<List<AppCount>>

    @Query("SELECT package AS pkg, MAX(app_label) AS label, COUNT(*) AS count FROM notification_event WHERE ts >= :since GROUP BY package ORDER BY count DESC")
    fun observeCountsSince(since: Long): Flow<List<AppCount>>

    @Query("SELECT COUNT(*) FROM notification_event")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM notification_event WHERE ts >= :since")
    fun observeCountFrom(since: Long): Flow<Int>

    @Query("SELECT MAX(ts) FROM notification_event")
    fun observeLatestTs(): Flow<Long?>

    @Query("DELETE FROM notification_event WHERE ts < :before")
    suspend fun deleteBefore(before: Long): Int
}

@Dao
interface TxnDao {
    /** Move a stored transaction to the day it happened (a late SMS). */
    @Query("UPDATE txn SET ts = :ts, local_date = :localDate WHERE source_ref = :sourceRef AND local_date != :localDate")
    suspend fun redate(sourceRef: String, ts: Long, localDate: String): Int
    @Query("UPDATE txn SET ts = :ts, local_date = :localDate WHERE source = 'sms' AND raw_hash = :rawHash AND ts BETWEEN :from AND :to")
    suspend fun redateByHash(rawHash: String, from: Long, to: Long, ts: Long, localDate: String): Int
    /** A saved payment whose payee couldn't be read before gets its name once the parser can read it. The category is left as it is. */
    @Query("UPDATE txn SET merchant_raw = :raw, merchant_norm = :norm, vpa = COALESCE(vpa, :vpa) WHERE source = 'sms' AND raw_hash = :rawHash AND merchant_norm = 'Unknown'")
    suspend fun nameUnknownByHash(rawHash: String, raw: String, norm: String, vpa: String?): Int
    /** Apply a spend label: payee text match (case-insensitive) on merchant, raw merchant or UPI handle. */
    // A labelled payment to a person (XFER) is a purchase ("Fresh Catch" = fish), so it becomes a DEBIT.
    @Query("UPDATE txn SET category = :label, direction = CASE WHEN direction = 'XFER' THEN 'DEBIT' ELSE direction END WHERE direction IN ('DEBIT', 'REFUND', 'XFER') AND merchant_norm != 'Own account' AND (lower(merchant_norm) LIKE '%' || :match || '%' OR lower(merchant_raw) LIKE '%' || :match || '%' OR lower(vpa) LIKE '%' || :match || '%')")
    suspend fun applyLabel(match: String, label: String): Int
    @Query("SELECT * FROM txn WHERE category = :label") suspend fun withCategory(label: String): List<TxnEntity>
    @Query("SELECT * FROM txn WHERE local_date = :date AND amount_paise BETWEEN :paise - 100 AND :paise + 100") suspend fun onDateWithAmount(date: String, paise: Long): List<TxnEntity>
    @Query("DELETE FROM txn WHERE source_ref = :ref") suspend fun deleteByRef(ref: String)
    @Query("SELECT * FROM txn WHERE source_ref = :ref LIMIT 1") suspend fun byRef(ref: String): TxnEntity?
    @Query("UPDATE txn SET category = :category, direction = :direction WHERE id = :id") suspend fun setCategory(id: Long, category: String, direction: String)
    @Query("SELECT * FROM txn WHERE source = 'notif'") suspend fun fromNotifications(): List<TxnEntity>
    @Query("DELETE FROM txn WHERE id = :id") suspend fun deleteById(id: Long)

    @Query("SELECT * FROM txn WHERE duplicate_of IS NULL AND ts >= :from AND ts < :to ORDER BY ts")
    suspend fun between(from: Long, to: Long): List<TxnEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(t: TxnEntity): Long

    @Query("SELECT * FROM txn WHERE amount_paise = :amount AND direction = :direction AND ts BETWEEN :from AND :to AND duplicate_of IS NULL")
    suspend fun candidatesForDedupe(amount: Long, direction: String, from: Long, to: Long): List<TxnEntity>

    @Query("SELECT * FROM txn WHERE duplicate_of IS NULL AND ts >= :since ORDER BY ts DESC")
    fun observeSince(since: Long): Flow<List<TxnEntity>>

    @Query("SELECT * FROM txn WHERE duplicate_of IS NULL ORDER BY ts DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TxnEntity>>

    @Query("SELECT category, SUM(CASE WHEN direction = 'REFUND' THEN -amount_paise ELSE amount_paise END) AS totalPaise, COUNT(*) AS count FROM txn WHERE duplicate_of IS NULL AND direction IN ('DEBIT','REFUND') AND ts >= :from AND ts < :to GROUP BY category HAVING totalPaise > 0 ORDER BY totalPaise DESC")
    fun observeSpendByCategory(from: Long, to: Long): Flow<List<CategoryTotal>>

    @Query("SELECT COALESCE(merchant_norm, vpa, 'Unknown') AS merchant, MAX(category) AS category, SUM(CASE WHEN direction = 'REFUND' THEN -amount_paise ELSE amount_paise END) AS totalPaise, COUNT(*) AS count, MAX(ts) AS lastTs FROM txn WHERE duplicate_of IS NULL AND direction IN ('DEBIT','REFUND') AND ts >= :from AND ts < :to GROUP BY merchant HAVING totalPaise > 0 ORDER BY totalPaise DESC LIMIT :limit")
    fun observeSpendByMerchant(from: Long, to: Long, limit: Int): Flow<List<MerchantTotal>>

    @Query("SELECT COALESCE(SUM(amount_paise), 0) FROM txn WHERE duplicate_of IS NULL AND direction = :direction AND ts >= :from AND ts < :to")
    fun observeTotal(direction: String, from: Long, to: Long): Flow<Long>

    /** Net spend: purchases minus refunds. Excludes transfers, investments and card-bill payments. */
    @Query("SELECT COALESCE(SUM(CASE WHEN direction = 'REFUND' THEN -amount_paise ELSE amount_paise END), 0) FROM txn WHERE duplicate_of IS NULL AND direction IN ('DEBIT','REFUND') AND ts >= :from AND ts < :to")
    fun observeSpent(from: Long, to: Long): Flow<Long>

    @Query("SELECT COALESCE(SUM(CASE WHEN direction = 'REFUND' THEN -amount_paise ELSE amount_paise END), 0) FROM txn WHERE duplicate_of IS NULL AND direction IN ('DEBIT','REFUND') AND ts >= :from AND ts < :to")
    suspend fun spentNow(from: Long, to: Long): Long

    @Query("UPDATE txn SET category = :category, direction = CASE WHEN direction IN ('DEBIT','XFER','INVEST') THEN (CASE :category WHEN 'Transfers' THEN 'XFER' WHEN 'Investments' THEN 'INVEST' ELSE 'DEBIT' END) ELSE direction END WHERE merchant_norm = :merchant AND direction != 'SELF'")
    suspend fun recategorise(merchant: String, category: String): Int

    @Query("UPDATE txn SET category = :category, direction = CASE WHEN direction IN ('DEBIT','XFER','INVEST') THEN (CASE :category WHEN 'Transfers' THEN 'XFER' WHEN 'Investments' THEN 'INVEST' ELSE 'DEBIT' END) ELSE direction END WHERE id = :id")
    suspend fun recategoriseOne(id: Long, category: String)

    @Upsert
    suspend fun upsertOverride(o: MerchantOverrideEntity)

    @Query("SELECT category FROM merchant_override WHERE merchant_norm = :merchant")
    suspend fun overrideFor(merchant: String): String?

    @Query("UPDATE txn SET duplicate_of = :keepId WHERE id = :dupId")
    suspend fun markDuplicate(dupId: Long, keepId: Long)

    @Query("SELECT COUNT(*) FROM txn WHERE source = 'sms' AND raw_hash = :rawHash AND ts BETWEEN :from AND :to")
    suspend fun smsSameTextNear(rawHash: String, from: Long, to: Long): Int

    @Query("SELECT * FROM txn WHERE amount_paise BETWEEN :min AND :max AND ts BETWEEN :from AND :to")
    suspend fun amountRangeBetween(min: Long, max: Long, from: Long, to: Long): List<TxnEntity>

    @Query("SELECT * FROM txn WHERE id = :id")
    suspend fun byId(id: Long): TxnEntity?

    @Query("SELECT DISTINCT merchant_norm FROM txn WHERE merchant_norm IS NOT NULL AND direction IN ('DEBIT','REFUND')")
    suspend fun merchantNames(): List<String>

    /** Rename a merchant variant; if [category] is given, apply it to rows not recategorised by hand. */
    @Query("UPDATE txn SET merchant_norm = :to, category = COALESCE(:category, category) WHERE merchant_norm = :from AND direction IN ('DEBIT','REFUND')")
    suspend fun renameMerchant(from: String, to: String, category: String?)

    @Query("SELECT * FROM txn WHERE amount_paise = :amount AND ts BETWEEN :from AND :to AND duplicate_of IS NULL")
    suspend fun sameAmountBetween(amount: Long, from: Long, to: Long): List<TxnEntity>

    @Query("UPDATE txn SET direction = 'SELF', category = 'Card bill payment' WHERE id = :id")
    suspend fun markSelf(id: Long)

    @Query("UPDATE txn SET duplicate_of = NULL WHERE source != 'sms'")
    suspend fun clearNonSmsDuplicateLinks()

    @Query("DELETE FROM txn WHERE source = 'sms'")
    suspend fun deleteSmsRows(): Int

    @Query("DELETE FROM place WHERE source = 'sms'")
    suspend fun deleteSmsPlaces()

    /** Parser improved: drop SMS-derived rows so the inbox is re-read with the new rules. */
    @Transaction
    suspend fun resetSmsForReparse() { clearNonSmsDuplicateLinks(); deleteSmsRows(); deleteSmsPlaces() }

    @Query("SELECT COUNT(*) FROM txn WHERE duplicate_of IS NULL")
    fun observeCount(): Flow<Int>
}

@Dao
interface CalendarDao {
    @Query("SELECT * FROM calendar_event WHERE `end` > :from AND start < :to ORDER BY start")
    suspend fun between(from: Long, to: Long): List<CalendarEventEntity>

    @Query("DELETE FROM calendar_event WHERE start >= :from AND start < :to")
    suspend fun deleteRange(from: Long, to: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<CalendarEventEntity>)

    @Transaction
    suspend fun replaceRange(from: Long, to: Long, rows: List<CalendarEventEntity>) {
        deleteRange(from, to); insertAll(rows)
    }

    @Query("SELECT * FROM calendar_event WHERE `end` > :from AND start < :to ORDER BY start ASC")
    fun observeBetween(from: Long, to: Long): Flow<List<CalendarEventEntity>>

    @Query("SELECT COUNT(*) FROM calendar_event")
    fun observeCount(): Flow<Int>
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM app_usage_hourly WHERE hour_start >= :from AND hour_start < :to")
    suspend fun hourlyBetween(from: Long, to: Long): List<AppUsageHourlyEntity>

    @Query("SELECT * FROM screen_session WHERE start >= :from AND start < :to ORDER BY start")
    suspend fun sessionsBetween(from: Long, to: Long): List<ScreenSessionEntity>

    @Query("DELETE FROM app_usage_hourly WHERE hour_start >= :from")
    suspend fun deleteHoursFrom(from: Long)

    @Query("DELETE FROM screen_session WHERE start >= :from")
    suspend fun deleteSessionsFrom(from: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHours(rows: List<AppUsageHourlyEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSessions(rows: List<ScreenSessionEntity>)

    @Transaction
    suspend fun replaceFrom(from: Long, hours: List<AppUsageHourlyEntity>, sessions: List<ScreenSessionEntity>) {
        deleteHoursFrom(from); deleteSessionsFrom(from); insertHours(hours); insertSessions(sessions)
    }

    @Query("SELECT package AS pkg, SUM(fg_seconds) AS seconds, SUM(launches) AS launches FROM app_usage_hourly WHERE hour_start >= :from AND hour_start < :to GROUP BY package ORDER BY seconds DESC LIMIT :limit")
    fun observeTopApps(from: Long, to: Long, limit: Int): Flow<List<PackageTotal>>

    @Query("SELECT local_date AS localDate, SUM(fg_seconds) AS value FROM app_usage_hourly WHERE hour_start >= :from GROUP BY local_date ORDER BY local_date")
    fun observeDailyTotals(from: Long): Flow<List<DayTotal>>

    @Query("SELECT hour_start AS hourStart, SUM(fg_seconds) AS value FROM app_usage_hourly WHERE hour_start >= :from AND hour_start < :to GROUP BY hour_start")
    fun observeHourly(from: Long, to: Long): Flow<List<HourTotal>>

    @Query("SELECT * FROM screen_session WHERE start >= :from ORDER BY start")
    fun observeSessionsFrom(from: Long): Flow<List<ScreenSessionEntity>>

    @Query("SELECT COALESCE(SUM(unlocks), 0) FROM screen_session WHERE start >= :from AND start < :to")
    fun observeUnlocks(from: Long, to: Long): Flow<Int>

    @Query("SELECT COALESCE(SUM(fg_seconds), 0) FROM app_usage_hourly WHERE hour_start >= :from AND hour_start < :to")
    fun observeTotalSeconds(from: Long, to: Long): Flow<Long>

    @Query("SELECT COALESCE(SUM(fg_seconds), 0) FROM app_usage_hourly WHERE hour_start >= :from AND hour_start < :to AND package NOT IN ('com.sec.android.app.launcher','com.android.systemui','com.samsung.android.honeyboard','app.lyfra','com.samsung.android.incallui','com.google.android.projection.gearhead')")
    suspend fun totalSecondsNow(from: Long, to: Long): Long

    /** Last hour an app was in the foreground (null if never in what's kept). */
    @Query("SELECT MAX(hour_start) FROM app_usage_hourly WHERE package = :pkg AND fg_seconds > 0")
    suspend fun lastUsed(pkg: String): Long?

    @Query("SELECT MIN(hour_start) FROM app_usage_hourly")
    suspend fun firstHour(): Long?

    @Query("SELECT COUNT(*) FROM app_usage_hourly")
    fun observeCount(): Flow<Int>
}

@Dao
interface HealthDao {
    @Query("SELECT * FROM heart_hourly WHERE hour_start >= :from ORDER BY hour_start")
    suspend fun observeHeartFromOnce(from: Long): List<HeartHourlyEntity>

    @Query("SELECT * FROM health_daily WHERE local_date >= :fromDate ORDER BY local_date")
    suspend fun dailyFrom(fromDate: String): List<HealthDailyEntity>

    @Query("SELECT * FROM sleep_session WHERE local_date >= :fromDate ORDER BY start")
    suspend fun sleepFrom(fromDate: String): List<SleepSessionEntity>

    @Query("SELECT * FROM exercise_session WHERE local_date >= :fromDate ORDER BY start")
    suspend fun exerciseFrom(fromDate: String): List<ExerciseSessionEntity>

    @Upsert suspend fun upsertDaily(rows: List<HealthDailyEntity>)
    @Upsert suspend fun upsertSleep(rows: List<SleepSessionEntity>)
    @Upsert suspend fun upsertHeart(rows: List<HeartHourlyEntity>)
    @Upsert suspend fun upsertExercise(rows: List<ExerciseSessionEntity>)

    @Query("DELETE FROM sleep_session WHERE `end` >= :from AND start < :to")
    suspend fun deleteSleepBetween(from: Long, to: Long)

    @Query("DELETE FROM exercise_session WHERE start >= :from AND start < :to")
    suspend fun deleteExerciseBetween(from: Long, to: Long)

    @Query("SELECT * FROM sleep_session WHERE `end` >= :since ORDER BY duration_min DESC LIMIT 1")
    suspend fun lastSleepEndingAfter(since: Long): SleepSessionEntity?

    @Query("SELECT * FROM health_daily WHERE local_date = :date")
    suspend fun dailyFor(date: String): HealthDailyEntity?

    @Query("SELECT * FROM health_daily WHERE local_date >= :fromDate ORDER BY local_date ASC")
    fun observeDailyFrom(fromDate: String): Flow<List<HealthDailyEntity>>

    @Query("SELECT * FROM sleep_session WHERE local_date >= :fromDate ORDER BY start ASC")
    fun observeSleepFrom(fromDate: String): Flow<List<SleepSessionEntity>>

    @Query("SELECT * FROM exercise_session WHERE local_date >= :fromDate ORDER BY start DESC")
    fun observeExerciseFrom(fromDate: String): Flow<List<ExerciseSessionEntity>>

    @Query("SELECT * FROM heart_hourly WHERE hour_start >= :from ORDER BY hour_start ASC")
    fun observeHeartFrom(from: Long): Flow<List<HeartHourlyEntity>>

    @Query("SELECT COUNT(*) FROM health_daily")
    fun observeDailyCount(): Flow<Int>
}

@Dao
interface MiscDao {
    @Query("SELECT * FROM collector_state")
    suspend fun statesOnce(): List<CollectorStateEntity>

    @Query("SELECT * FROM place ORDER BY last_seen DESC")
    suspend fun allPlaces(): List<PlaceEntity>

    @Query("SELECT * FROM call_daily WHERE local_date >= :fromDate ORDER BY local_date")
    suspend fun callsFrom(fromDate: String): List<CallDailyEntity>

    @Upsert suspend fun upsertCalls(rows: List<CallDailyEntity>)

    @Query("SELECT * FROM call_daily WHERE local_date >= :fromDate ORDER BY local_date ASC")
    fun observeCallsFrom(fromDate: String): Flow<List<CallDailyEntity>>

    @Query("SELECT * FROM place WHERE name_norm = :name AND type = :type")
    suspend fun place(name: String, type: String): PlaceEntity?

    @Upsert suspend fun upsertPlace(p: PlaceEntity)

    @Query("SELECT * FROM place ORDER BY last_seen DESC LIMIT :limit")
    fun observePlaces(limit: Int): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM collector_state WHERE collector = :c")
    suspend fun state(c: String): CollectorStateEntity?

    @Upsert suspend fun upsertState(s: CollectorStateEntity)

    @Query("SELECT * FROM collector_state")
    fun observeStates(): Flow<List<CollectorStateEntity>>
}

@Dao
interface InsightDao {
    @Query("SELECT * FROM insight WHERE ts >= :from AND ts < :to ORDER BY ts")
    suspend fun betweenOnce(from: Long, to: Long): List<InsightEntity>

    @Query("DELETE FROM insight WHERE rule_id LIKE 'pattern:%'")
    suspend fun deleteAllPatterns()

    @Query("DELETE FROM insight WHERE rule_id = :ruleId")
    suspend fun deleteRule(ruleId: String)

    @Query("SELECT * FROM insight WHERE rule_id LIKE 'pattern:%' ORDER BY ts DESC")
    fun observePatterns(): Flow<List<InsightEntity>>

    @Query("SELECT * FROM insight WHERE rule_id NOT LIKE 'pattern:%' ORDER BY ts DESC LIMIT :limit")
    fun observeNudges(limit: Int): Flow<List<InsightEntity>>

    @Insert suspend fun insert(i: InsightEntity): Long

    @Query("UPDATE insight SET user_action = :action WHERE id = :id")
    suspend fun setAction(id: Long, action: String)

    @Query("SELECT * FROM insight WHERE id = :id")
    suspend fun get(id: Long): InsightEntity?

    @Query("SELECT COUNT(*) FROM insight WHERE local_date = :date AND (user_action IS NULL OR user_action != 'silent') AND rule_id NOT LIKE 'pattern:%'")
    suspend fun notifiedOn(date: String): Int

    @Query("SELECT COUNT(*) FROM insight WHERE rule_id = :ruleId AND local_date = :date")
    suspend fun firedOn(ruleId: String, date: String): Int

    @Query("SELECT * FROM insight ORDER BY ts DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<InsightEntity>>

    @Query("SELECT * FROM rule_state")
    fun observeStates(): Flow<List<RuleStateEntity>>

    @Query("SELECT * FROM rule_state WHERE rule_id = :id")
    suspend fun state(id: String): RuleStateEntity?

    @Upsert suspend fun upsertState(s: RuleStateEntity)
}

@Dao
interface IntakeDao {
    @Upsert suspend fun upsertAll(rows: List<IntakeEntity>)

    @Query("SELECT * FROM intake WHERE local_date = :date AND deleted = 0 ORDER BY ts")
    fun observeDay(date: String): Flow<List<IntakeEntity>>

    @Query("SELECT * FROM intake WHERE local_date >= :fromDate AND deleted = 0 ORDER BY ts")
    fun observeFrom(fromDate: String): Flow<List<IntakeEntity>>

    /** Rows whose latest version hasn't been written to Health Connect yet. */
    @Query("SELECT * FROM intake WHERE hc_synced_at < updated_at")
    suspend fun pendingHealthConnect(): List<IntakeEntity>

    @Query("SELECT * FROM intake WHERE local_date >= :fromDate AND deleted = 0 ORDER BY ts")
    suspend fun fromDate(fromDate: String): List<IntakeEntity>

    @Query("UPDATE intake SET hc_synced_at = :at WHERE id = :id")
    suspend fun markHealthConnect(id: String, at: Long)
}

@Dao
interface SyncSentDao {
    @Query("SELECT * FROM sync_sent WHERE tbl = :tbl")
    suspend fun forTable(tbl: String): List<SyncSentEntity>

    @Upsert suspend fun upsertAll(rows: List<SyncSentEntity>)

    @Query("DELETE FROM sync_sent WHERE tbl = :tbl AND row_key = :key")
    suspend fun delete(tbl: String, key: String)

    @Query("DELETE FROM sync_sent")
    suspend fun clear()

    @androidx.room.Transaction
    suspend fun apply(upserts: List<SyncSentEntity>, deletes: List<Pair<String, String>>) {
        upsertAll(upserts); deletes.forEach { (t, k) -> delete(t, k) }
    }
}

@Dao
interface LocationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertSamples(rows: List<LocationSampleEntity>)

    @Query("SELECT * FROM location_sample WHERE ts >= :from AND ts < :to ORDER BY ts")
    suspend fun samples(from: Long, to: Long): List<LocationSampleEntity>

    @Query("DELETE FROM location_sample WHERE ts < :before")
    suspend fun deleteSamplesBefore(before: Long): Int

    @Upsert suspend fun upsertTrip(t: TripEntity)

    @Query("SELECT * FROM trip WHERE `end` IS NULL AND source = :source ORDER BY start DESC LIMIT 1")
    suspend fun openTrip(source: String): TripEntity?

    @Query("SELECT * FROM trip WHERE start >= :from ORDER BY start")
    suspend fun tripsFrom(from: Long): List<TripEntity>

    @Query("SELECT * FROM trip WHERE start >= :from ORDER BY start")
    fun observeTripsFrom(from: Long): Flow<List<TripEntity>>

    @Upsert suspend fun upsertDaily(rows: List<LocationDailyEntity>)

    @Query("SELECT * FROM location_daily WHERE local_date >= :fromDate ORDER BY local_date")
    fun observeDailyFrom(fromDate: String): Flow<List<LocationDailyEntity>>

    @Query("SELECT * FROM location_daily WHERE local_date >= :fromDate ORDER BY local_date")
    suspend fun dailyFrom(fromDate: String): List<LocationDailyEntity>
}

@Dao
interface SignalsDao {
    @Query("SELECT * FROM phone_daily WHERE local_date = :d") suspend fun day(d: String): PhoneDailyEntity?
    @Upsert suspend fun upsertDay(r: PhoneDailyEntity)
    @Query("SELECT * FROM phone_daily WHERE local_date >= :fromDate ORDER BY local_date") suspend fun daysFrom(fromDate: String): List<PhoneDailyEntity>
    @Query("SELECT * FROM phone_daily WHERE local_date >= :fromDate ORDER BY local_date") fun observeDaysFrom(fromDate: String): Flow<List<PhoneDailyEntity>>

    @Upsert suspend fun upsertMedia(m: MediaSessionEntity)
    @Query("SELECT * FROM media_session WHERE `end` > :from AND start < :to ORDER BY start") suspend fun media(from: Long, to: Long): List<MediaSessionEntity>

    @Upsert suspend fun upsertMood(m: app.lyfra.core.data.entity.MoodDailyEntity)
    @Upsert suspend fun insertMoodLog(m: app.lyfra.core.data.entity.MoodLogEntity)
    @Query("SELECT * FROM mood_log WHERE local_date = :date ORDER BY ts") suspend fun moodLogOn(date: String): List<app.lyfra.core.data.entity.MoodLogEntity>
    @Query("SELECT * FROM mood_log WHERE local_date = :date ORDER BY ts") fun observeMoodLogOn(date: String): Flow<List<app.lyfra.core.data.entity.MoodLogEntity>>
    @Query("SELECT * FROM mood_log WHERE local_date >= :fromDate ORDER BY ts") suspend fun moodLogFrom(fromDate: String): List<app.lyfra.core.data.entity.MoodLogEntity>
    @Query("SELECT * FROM mood_daily WHERE local_date >= :fromDate ORDER BY local_date") suspend fun moodFrom(fromDate: String): List<app.lyfra.core.data.entity.MoodDailyEntity>
    @Query("SELECT * FROM mood_daily WHERE local_date >= :fromDate ORDER BY local_date") fun observeMoodFrom(fromDate: String): Flow<List<app.lyfra.core.data.entity.MoodDailyEntity>>
    @Upsert suspend fun upsertWeather(rows: List<app.lyfra.core.data.entity.WeatherDailyEntity>)
    @Query("SELECT * FROM weather_daily WHERE local_date >= :fromDate ORDER BY local_date") suspend fun weatherFrom(fromDate: String): List<app.lyfra.core.data.entity.WeatherDailyEntity>
    @Query("SELECT * FROM weather_daily WHERE local_date >= :fromDate ORDER BY local_date") fun observeWeatherFrom(fromDate: String): Flow<List<app.lyfra.core.data.entity.WeatherDailyEntity>>

    @Insert suspend fun event(e: DeviceEventEntity)
    @Query("SELECT * FROM device_event WHERE ts >= :from AND ts < :to ORDER BY ts") suspend fun events(from: Long, to: Long): List<DeviceEventEntity>
}

@Dao
interface PlanDao {
    // Chat tab (inbox for Claude)
    @Query("SELECT * FROM inbox ORDER BY ts") fun observeInbox(): Flow<List<app.lyfra.core.data.entity.InboxMessageEntity>>
    @Query("SELECT * FROM inbox WHERE author = 'me' AND status = 'pending' ORDER BY ts") suspend fun inboxPending(): List<app.lyfra.core.data.entity.InboxMessageEntity>
    @Query("SELECT * FROM inbox WHERE ts >= :from ORDER BY ts") suspend fun inboxSince(from: Long): List<app.lyfra.core.data.entity.InboxMessageEntity>
    @Query("SELECT * FROM inbox WHERE id = :id") suspend fun inboxMessage(id: String): app.lyfra.core.data.entity.InboxMessageEntity?
    @Upsert suspend fun upsertInbox(m: app.lyfra.core.data.entity.InboxMessageEntity)
    @Query("UPDATE inbox SET status = 'done', handled_note = :note, handled_at = :at WHERE id IN (:ids) AND author = 'me'") suspend fun inboxMarkDone(ids: List<String>, note: String?, at: Long): Int
    @Query("SELECT * FROM inbox WHERE ts < :before") suspend fun inboxBefore(before: Long): List<app.lyfra.core.data.entity.InboxMessageEntity>
    @Query("DELETE FROM inbox WHERE ts < :before") suspend fun inboxDeleteBefore(before: Long): Int
    @Query("DELETE FROM inbox WHERE id = :id") suspend fun inboxDelete(id: String)

    // Automations: rules Claude writes, the phone runs.
    @Upsert suspend fun upsertAutomation(a: app.lyfra.core.data.entity.AutomationEntity)
    @Query("SELECT * FROM automation WHERE id = :id") suspend fun automation(id: String): app.lyfra.core.data.entity.AutomationEntity?
    @Query("SELECT * FROM automation ORDER BY created_at") suspend fun automations(): List<app.lyfra.core.data.entity.AutomationEntity>
    @Query("SELECT * FROM automation WHERE active = 1") suspend fun activeAutomations(): List<app.lyfra.core.data.entity.AutomationEntity>
    @Query("SELECT * FROM automation ORDER BY created_at") fun observeAutomations(): Flow<List<app.lyfra.core.data.entity.AutomationEntity>>
    @Query("UPDATE automation SET last_fired = :at, fire_count = fire_count + 1, last_note = :note WHERE id = :id") suspend fun automationFired(id: String, at: Long, note: String?)
    @Query("UPDATE automation SET last_note = :note WHERE id = :id") suspend fun automationNote(id: String, note: String?)
    @Query("DELETE FROM automation WHERE id = :id") suspend fun deleteAutomation(id: String): Int

    // Health records and profile.
    @Upsert suspend fun upsertHealthRecord(r: app.lyfra.core.data.entity.HealthRecordEntity)
    @Query("SELECT * FROM health_record WHERE id = :id") suspend fun healthRecord(id: String): app.lyfra.core.data.entity.HealthRecordEntity?
    @Query("SELECT * FROM health_record ORDER BY date DESC, ts DESC") suspend fun healthRecords(): List<app.lyfra.core.data.entity.HealthRecordEntity>
    @Query("SELECT * FROM health_record ORDER BY date DESC, ts DESC") fun observeHealthRecords(): Flow<List<app.lyfra.core.data.entity.HealthRecordEntity>>
    @Query("DELETE FROM health_record WHERE id = :id") suspend fun deleteHealthRecord(id: String): Int
    @Upsert suspend fun upsertProfile(p: app.lyfra.core.data.entity.HealthProfileEntity)
    @Query("SELECT * FROM health_profile") suspend fun profile(): List<app.lyfra.core.data.entity.HealthProfileEntity>
    @Query("SELECT * FROM health_profile") fun observeProfile(): Flow<List<app.lyfra.core.data.entity.HealthProfileEntity>>
    @Query("DELETE FROM health_profile WHERE `key` = :key") suspend fun deleteProfile(key: String)

    // Keep in touch.
    @Upsert suspend fun upsertKeepInTouch(k: app.lyfra.core.data.entity.KeepInTouchEntity)
    @Query("SELECT * FROM keep_in_touch ORDER BY name") suspend fun keepInTouch(): List<app.lyfra.core.data.entity.KeepInTouchEntity>
    @Query("SELECT * FROM keep_in_touch ORDER BY name") fun observeKeepInTouch(): Flow<List<app.lyfra.core.data.entity.KeepInTouchEntity>>
    @Query("DELETE FROM keep_in_touch WHERE number = :number") suspend fun deleteKeepInTouch(number: String): Int

    @Upsert suspend fun upsertGoals(g: List<app.lyfra.core.data.entity.GoalEntity>)
    @Query("SELECT * FROM goal WHERE id = :id") suspend fun goal(id: String): app.lyfra.core.data.entity.GoalEntity?
    @Query("SELECT * FROM goal WHERE active = 1 ORDER BY metric, category") suspend fun activeGoals(): List<app.lyfra.core.data.entity.GoalEntity>
    @Query("SELECT * FROM goal WHERE active = 1 ORDER BY metric, category") fun observeGoals(): Flow<List<app.lyfra.core.data.entity.GoalEntity>>
    @Query("SELECT * FROM goal") suspend fun allGoals(): List<app.lyfra.core.data.entity.GoalEntity>

    @Upsert suspend fun upsertNotes(n: List<app.lyfra.core.data.entity.NoteEntity>)
    @Query("SELECT * FROM note WHERE deleted = 0 AND local_date >= :fromDate ORDER BY ts") fun observeNotesFrom(fromDate: String): Flow<List<app.lyfra.core.data.entity.NoteEntity>>
    @Query("SELECT * FROM note WHERE local_date >= :fromDate ORDER BY ts") suspend fun notesFrom(fromDate: String): List<app.lyfra.core.data.entity.NoteEntity>

    @Query("DELETE FROM subscription") suspend fun clearSubscriptions()
    @Upsert suspend fun upsertSubscriptions(s: List<app.lyfra.core.data.entity.SubscriptionEntity>)
    @Query("SELECT * FROM subscription ORDER BY next_due") suspend fun subscriptions(): List<app.lyfra.core.data.entity.SubscriptionEntity>
    @Query("SELECT * FROM subscription ORDER BY next_due") fun observeSubscriptions(): Flow<List<app.lyfra.core.data.entity.SubscriptionEntity>>

    @Upsert suspend fun upsertLabels(l: List<app.lyfra.core.data.entity.SpendLabelEntity>)
    @Query("SELECT * FROM spend_label WHERE active = 1") suspend fun activeLabels(): List<app.lyfra.core.data.entity.SpendLabelEntity>
    @Query("SELECT * FROM spend_label") suspend fun allLabels(): List<app.lyfra.core.data.entity.SpendLabelEntity>
    @Query("SELECT * FROM spend_label WHERE active = 1") fun observeLabels(): Flow<List<app.lyfra.core.data.entity.SpendLabelEntity>>

    @Upsert suspend fun upsertTxnEdits(e: List<app.lyfra.core.data.entity.TxnEditEntity>)
    @Query("SELECT * FROM txn_edit") suspend fun txnEdits(): List<app.lyfra.core.data.entity.TxnEditEntity>
    @Upsert suspend fun upsertBody(b: List<app.lyfra.core.data.entity.BodyLogEntity>)
    @Query("SELECT * FROM body_log WHERE ts BETWEEN :from AND :to") suspend fun bodyBetweenAll(from: Long, to: Long): List<app.lyfra.core.data.entity.BodyLogEntity>
    @Query("SELECT * FROM body_log WHERE deleted = 0 AND local_date >= :fromDate ORDER BY ts") suspend fun bodyFrom(fromDate: String): List<app.lyfra.core.data.entity.BodyLogEntity>
    @Query("SELECT * FROM body_log WHERE deleted = 0 ORDER BY ts") fun observeBody(): Flow<List<app.lyfra.core.data.entity.BodyLogEntity>>

    @Upsert suspend fun upsertRecovery(r: List<app.lyfra.core.data.entity.RecoveryDailyEntity>)
    @Query("SELECT * FROM recovery_daily WHERE local_date >= :fromDate ORDER BY local_date") suspend fun recoveryFrom(fromDate: String): List<app.lyfra.core.data.entity.RecoveryDailyEntity>
    @Query("SELECT * FROM recovery_daily WHERE local_date >= :fromDate ORDER BY local_date") fun observeRecoveryFrom(fromDate: String): Flow<List<app.lyfra.core.data.entity.RecoveryDailyEntity>>

    @Upsert suspend fun upsertTodos(t: List<app.lyfra.core.data.entity.TodoEntity>)
    @Query("SELECT * FROM todo WHERE id = :id") suspend fun todo(id: String): app.lyfra.core.data.entity.TodoEntity?
    @Query("SELECT * FROM todo") suspend fun allTodos(): List<app.lyfra.core.data.entity.TodoEntity>
    @Query("SELECT * FROM todo WHERE deleted = 0 ORDER BY status = 'done', due_date IS NULL, due_date, priority IS NULL, priority, created_at DESC")
    fun observeTodos(): Flow<List<app.lyfra.core.data.entity.TodoEntity>>
    @Upsert suspend fun upsertReminder(r: app.lyfra.core.data.entity.ReminderEntity)
    @Query("SELECT * FROM reminder WHERE id = :id") suspend fun reminder(id: String): app.lyfra.core.data.entity.ReminderEntity?
    @Query("SELECT * FROM reminder WHERE active = 1 ORDER BY time") suspend fun activeReminders(): List<app.lyfra.core.data.entity.ReminderEntity>
    @Query("SELECT * FROM reminder ORDER BY time") suspend fun allReminders(): List<app.lyfra.core.data.entity.ReminderEntity>
    @Query("SELECT * FROM reminder WHERE active = 1 ORDER BY time") fun observeReminders(): Flow<List<app.lyfra.core.data.entity.ReminderEntity>>

    @Upsert suspend fun upsertWorkouts(w: List<app.lyfra.core.data.entity.WorkoutLogEntity>)
    @Query("SELECT * FROM workout_log WHERE deleted = 0 AND local_date >= :fromDate ORDER BY ts") fun observeWorkoutsFrom(fromDate: String): Flow<List<app.lyfra.core.data.entity.WorkoutLogEntity>>
    @Query("SELECT * FROM workout_log WHERE deleted = 0 AND local_date >= :fromDate ORDER BY ts") suspend fun workoutsFrom(fromDate: String): List<app.lyfra.core.data.entity.WorkoutLogEntity>
}
