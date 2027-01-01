package app.lyfra.core.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A posted notification, stored according to the app's privacy policy (FULL / SUBJECT / TITLE / COUNT). */
@Entity(tableName = "notification_event", indices = [Index("ts"), Index("package"), Index("local_date")])
data class NotificationEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "package") val pkg: String,
    @ColumnInfo(name = "app_label") val appLabel: String?,
    val title: String?,
    val text: String?,
    val category: String?,
    @ColumnInfo(name = "parsed_type") val parsedType: String?,
    @ColumnInfo(name = "parsed_json") val parsedJson: String?,
    val policy: String,
)

/** Parsed money movement. Table is "txn" because TRANSACTION is an SQL keyword. Money in paise. */
@Entity(
    tableName = "txn",
    indices = [Index("ts"), Index("local_date"), Index(value = ["source_ref"], unique = true), Index("merchant_norm")],
)
data class TxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    /** DEBIT or CREDIT */
    val direction: String,
    @ColumnInfo(name = "merchant_raw") val merchantRaw: String?,
    @ColumnInfo(name = "merchant_norm") val merchantNorm: String?,
    val vpa: String?,
    val category: String,
    @ColumnInfo(name = "account_last4") val accountLast4: String?,
    /** UPI / CARD / NEFT / IMPS / RTGS / ATM / OTHER */
    val channel: String,
    @ColumnInfo(name = "balance_paise") val balancePaise: Long?,
    @ColumnInfo(name = "ref_no") val refNo: String?,
    /** sms / notif */
    val source: String,
    /** Idempotency key: sms:<hash> or notif:<hash>. */
    @ColumnInfo(name = "source_ref") val sourceRef: String,
    /** SHA-1 of the raw text (the text itself is not stored). */
    @ColumnInfo(name = "raw_hash") val rawHash: String,
    /** Set when another source reported the same transaction (SMS + app notification). */
    @ColumnInfo(name = "duplicate_of") val duplicateOf: Long?,
    val bank: String?,
)

/** User recategorisation, applied to past and future transactions from that merchant. */
@Entity(tableName = "merchant_override")
data class MerchantOverrideEntity(
    @PrimaryKey @ColumnInfo(name = "merchant_norm") val merchantNorm: String,
    val category: String,
)

/** One calendar instance (recurring events expand to one row per occurrence). */
@Entity(tableName = "calendar_event", indices = [Index("start"), Index("local_date")])
data class CalendarEventEntity(
    /** "<eventId>:<begin>" */
    @PrimaryKey val id: String,
    @ColumnInfo(name = "event_id") val eventId: Long,
    val start: Long,
    val end: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val title: String?,
    @ColumnInfo(name = "all_day") val allDay: Boolean,
    @ColumnInfo(name = "attendee_count") val attendeeCount: Int,
    val location: String?,
    val busy: Boolean,
    @ColumnInfo(name = "calendar_name") val calendarName: String?,
    /** accepted / declined / tentative / none */
    @ColumnInfo(name = "self_status") val selfStatus: String?,
)

@Entity(tableName = "app_usage_hourly", primaryKeys = ["hour_start", "package"], indices = [Index("local_date")])
data class AppUsageHourlyEntity(
    @ColumnInfo(name = "hour_start") val hourStart: Long,
    @ColumnInfo(name = "package") val pkg: String,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "fg_seconds") val fgSeconds: Long,
    val launches: Int,
)

@Entity(tableName = "screen_session", indices = [Index("local_date")])
data class ScreenSessionEntity(
    @PrimaryKey val start: Long,
    val end: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val unlocks: Int,
)

@Entity(tableName = "health_daily")
data class HealthDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    val steps: Long?,
    @ColumnInfo(name = "active_min") val activeMin: Int?,
    val calories: Double?,
    @ColumnInfo(name = "resting_hr") val restingHr: Double?,
    /** True when Fitbit sent no resting HR and it was estimated from heart rate during sleep. */
    @ColumnInfo(name = "resting_hr_est", defaultValue = "0") val restingHrEstimated: Boolean = false,
    @ColumnInfo(name = "hr_min") val hrMin: Long?,
    @ColumnInfo(name = "hr_max") val hrMax: Long?,
    @ColumnInfo(name = "hrv_ms") val hrvMs: Double?,
    @ColumnInfo(name = "spo2_avg") val spo2Avg: Double?,
    @ColumnInfo(name = "weight_kg") val weightKg: Double?,
    val source: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "sleep_session", indices = [Index("local_date")])
data class SleepSessionEntity(
    @PrimaryKey val id: String,
    val start: Long,
    val end: Long,
    /** IST date of waking up. */
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "duration_min") val durationMin: Int,
    @ColumnInfo(name = "deep_min") val deepMin: Int,
    @ColumnInfo(name = "light_min") val lightMin: Int,
    @ColumnInfo(name = "rem_min") val remMin: Int,
    @ColumnInfo(name = "awake_min") val awakeMin: Int,
    /** asleep minutes ÷ time in bed, 0..1 */
    val efficiency: Double?,
    val source: String?,
)

@Entity(tableName = "heart_hourly", indices = [Index("local_date")])
data class HeartHourlyEntity(
    @PrimaryKey @ColumnInfo(name = "hour_start") val hourStart: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val min: Long,
    val avg: Long,
    val max: Long,
)

@Entity(tableName = "exercise_session", indices = [Index("local_date")])
data class ExerciseSessionEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String?,
    val start: Long,
    val end: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val calories: Double?,
    @ColumnInfo(name = "avg_hr") val avgHr: Long?,
    val source: String?,
)

/** Counts only; numbers are never stored. */
@Entity(tableName = "call_daily")
data class CallDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    val incoming: Int,
    val outgoing: Int,
    val missed: Int,
    @ColumnInfo(name = "total_min") val totalMin: Int,
    /** Declined by you (incl. Truecaller auto-reject) and blocked numbers, kept apart from missed. */
    @ColumnInfo(defaultValue = "0") val rejected: Int = 0,
    @ColumnInfo(defaultValue = "0") val blocked: Int = 0,
)

/** Restaurants / merchants seen in orders and payments (for "date idea" and get_places). */
@Entity(tableName = "place", indices = [Index(value = ["name_norm", "type"], unique = true)])
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "name_norm") val nameNorm: String,
    /** restaurant / merchant */
    val type: String,
    @ColumnInfo(name = "first_seen") val firstSeen: Long,
    @ColumnInfo(name = "last_seen") val lastSeen: Long,
    @ColumnInfo(name = "visit_count") val visitCount: Int,
    val source: String,
)

/** Per-collector bookkeeping for the permissions dashboard and get_data_status. */
@Entity(tableName = "collector_state")
data class CollectorStateEntity(
    @PrimaryKey val collector: String,
    @ColumnInfo(name = "last_run") val lastRun: Long?,
    @ColumnInfo(name = "last_success") val lastSuccess: Long?,
    @ColumnInfo(name = "last_error") val lastError: String?,
    @ColumnInfo(name = "rows_last_run") val rowsLastRun: Int,
    /** Collector-specific cursor (usage: last processed ts; health: changes token). */
    val cursor: String?,
    @ColumnInfo(name = "backfill_done") val backfillDone: Boolean,
)

/** Every nudge that fired, plus pattern insights (spec 6). Visible to Claude via MCP. */
@Entity(tableName = "insight", indices = [Index("ts"), Index("rule_id")])
data class InsightEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "rule_id") val ruleId: String,
    val title: String,
    val body: String,
    @ColumnInfo(name = "data_json") val dataJson: String?,
    /** null (no response yet) / tapped / dismissed / snoozed / never / silent (logged, not notified) */
    @ColumnInfo(name = "user_action") val userAction: String?,
)

@Entity(tableName = "rule_state")
data class RuleStateEntity(
    @PrimaryKey @ColumnInfo(name = "rule_id") val ruleId: String,
    val enabled: Boolean,
    @ColumnInfo(name = "last_fired") val lastFired: Long?,
    @ColumnInfo(name = "cooldown_until") val cooldownUntil: Long?,
    @ColumnInfo(name = "ignore_streak") val ignoreStreak: Int,
    /** Rule-specific setting, e.g. the big-transaction threshold in rupees. */
    val threshold: Double?,
    @ColumnInfo(name = "auto_muted") val autoMuted: Boolean,
)

/** Food & drink logged from Claude chats via the relay (photo estimates). Mirrors the relay's `intake` table. */
@Entity(tableName = "intake", indices = [Index("local_date"), Index("updated_at")])
data class IntakeEntity(
    @PrimaryKey val id: String,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    /** food / drink / water */
    val kind: String,
    val name: String,
    val kcal: Double?,
    @ColumnInfo(name = "water_ml") val waterMl: Double?,
    @ColumnInfo(name = "protein_g") val proteinG: Double?,
    @ColumnInfo(name = "carbs_g") val carbsG: Double?,
    @ColumnInfo(name = "fat_g") val fatG: Double?,
    @ColumnInfo(name = "sugar_g") val sugarG: Double?,
    @ColumnInfo(name = "caffeine_mg") val caffeineMg: Double?,
    @ColumnInfo(name = "alcohol_units") val alcoholUnits: Double?,
    val notes: String?,
    /** 0..1: how sure the estimate is (photo ≈ 0.5). */
    val confidence: Double?,
    /** Comma-separated: coconut, fried, sugar, … */
    val tags: String?,
    val deleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Written to (or removed from) Health Connect at this updated_at. */
    @ColumnInfo(name = "hc_synced_at", defaultValue = "0") val hcSyncedAt: Long = 0,
    @ColumnInfo(name = "fiber_g") val fiberG: Double? = null,
    @ColumnInfo(name = "sodium_mg") val sodiumMg: Double? = null,
    /** {"vitamin_c_mg": 12, "iron_mg": 2.1, …} for the portion. */
    @ColumnInfo(name = "micros_json") val microsJson: String? = null,
)

/** What the relay already has (table + key → content hash), so syncs send only changes. */
@Entity(tableName = "sync_sent", primaryKeys = ["tbl", "row_key"])
data class SyncSentEntity(
    val tbl: String,
    @ColumnInfo(name = "row_key") val rowKey: String,
    val hash: Int,
    /** JSON of the key columns, to send a delete later. */
    @ColumnInfo(name = "key_json") val keyJson: String,
    /** The row's date/time, so deletions are only detected inside the window that was read. */
    @ColumnInfo(name = "sort_value") val sortValue: String,
)

/** Raw location fix. Never uploaded: coordinates would identify the user. */
@Entity(tableName = "location_sample", indices = [Index("ts")])
data class LocationSampleEntity(
    @PrimaryKey val ts: Long,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "accuracy_m") val accuracyM: Float,
    @ColumnInfo(name = "speed_mps") val speedMps: Float?,
)

/** A drive: car Bluetooth connected → disconnected, or an Android Auto session. */
@Entity(tableName = "trip", indices = [Index("local_date")])
data class TripEntity(
    @PrimaryKey val start: Long,
    val end: Long?,
    @ColumnInfo(name = "local_date") val localDate: String,
    /** bluetooth / android_auto */
    val source: String,
    /** Generic label ("Car"), never the device's own name. */
    val label: String,
    val km: Double?,
)

/** Per-day split of where the user was (labels only, no coordinates): uploaded to the relay. */
@Entity(tableName = "location_daily")
data class LocationDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "home_min") val homeMin: Int,
    @ColumnInfo(name = "office_min") val officeMin: Int,
    @ColumnInfo(name = "elsewhere_min") val elsewhereMin: Int,
    @ColumnInfo(name = "unknown_min") val unknownMin: Int,
    val km: Double,
    @ColumnInfo(name = "places_visited") val placesVisited: Int,
    @ColumnInfo(name = "office_day") val officeDay: Boolean,
    @ColumnInfo(name = "gym_min") val gymMin: Int? = null,
)

/** Small daily phone signals. Uploaded as numbers only. */
@Entity(tableName = "phone_daily")
data class PhoneDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "mobile_mb") val mobileMb: Double? = null,
    @ColumnInfo(name = "wifi_mb") val wifiMb: Double? = null,
    val photos: Int? = null,
    @ColumnInfo(name = "media_min") val mediaMin: Int? = null,
    @ColumnInfo(name = "headphone_min") val headphoneMin: Int? = null,
    /** The alarm that rang that morning (epoch ms), if any. */
    @ColumnInfo(name = "alarm_at") val alarmAt: Long? = null,
    /** First Do Not Disturb / bedtime mode switch-on after 21:00 the evening before. */
    @ColumnInfo(name = "bedtime_mode_at") val bedtimeModeAt: Long? = null,
)

/** Something playing (music, podcast, video). Titles stay on the phone. */
@Entity(tableName = "media_session", indices = [Index("start")])
data class MediaSessionEntity(
    @PrimaryKey val start: Long,
    val end: Long,
    @ColumnInfo(name = "package") val pkg: String,
    val artist: String?,
    val title: String?,
)

/** Point events: dnd_on, dnd_off, headphones_on, headphones_off. */
@Entity(tableName = "device_event", indices = [Index("ts")])
data class DeviceEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val type: String,
)

/** End-of-day mood check-in, 1 (rough) to 5 (great). Entered by the user, never inferred. */
@Entity(tableName = "mood_daily")
data class MoodDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    val mood: Int,
    val ts: Long,
)

/** Daily weather for the user's area (Open-Meteo, queried with coordinates rounded to ~10 km). */
@Entity(tableName = "weather_daily")
data class WeatherDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "t_max") val tMax: Double?,
    @ColumnInfo(name = "t_min") val tMin: Double?,
    @ColumnInfo(name = "precip_mm") val precipMm: Double?,
    /** WMO weather code. */
    val code: Int?,
)

/** A goal or budget. Set on the phone or by Claude; the newest edit wins. Targets: minutes, steps, ml, rupees/month. */
@Entity(tableName = "goal")
data class GoalEntity(
    @PrimaryKey val id: String,
    val metric: String,
    val category: String?,
    val target: Double,
    val active: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val source: String?,
    /** "at_least" / "at_most"; null = the metric's default (fat, kcal, sugar, sodium, screen, spend, tags are limits). */
    val direction: String? = null,
)

/** Journal note written through Claude. */
@Entity(tableName = "note", indices = [Index("local_date")])
data class NoteEntity(
    @PrimaryKey val id: String,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val text: String,
    val tags: String?,
    val deleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** A recurring monthly payment detected from transactions. */
@Entity(tableName = "subscription")
data class SubscriptionEntity(
    @PrimaryKey val merchant: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val category: String?,
    @ColumnInfo(name = "last_paid") val lastPaid: String,
    @ColumnInfo(name = "next_due") val nextDue: String,
    val months: Int,
)

/** "Payments to Fresh Catch are fish": payee text to match and the category to show. */
@Entity(tableName = "spend_label")
data class SpendLabelEntity(
    @PrimaryKey val id: String,
    val match: String,
    val label: String,
    val active: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** A workout the user described to Claude. exercises_json: [{name, muscle, sets, reps, weight_kg, ...}]. */
@Entity(tableName = "workout_log", indices = [Index("local_date")])
data class WorkoutLogEntity(
    @PrimaryKey val id: String,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val title: String,
    @ColumnInfo(name = "exercises_json") val exercisesJson: String,
    val felt: Int?,
    @ColumnInfo(name = "felt_text") val feltText: String?,
    @ColumnInfo(name = "duration_min") val durationMin: Int?,
    val notes: String?,
    val deleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** A fix to one transaction from chat: new category, or left out of spending. */
@Entity(tableName = "txn_edit")
data class TxnEditEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val match: String?,
    val category: String?,
    val exclude: Boolean,
    val note: String?,
    val deleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Weight, body fat and tape measurements told to Claude. */
@Entity(tableName = "body_log", indices = [Index("local_date")])
data class BodyLogEntity(
    @PrimaryKey val id: String,
    val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "weight_kg") val weightKg: Double?,
    @ColumnInfo(name = "body_fat_pct") val bodyFatPct: Double?,
    @ColumnInfo(name = "waist_cm") val waistCm: Double?,
    @ColumnInfo(name = "chest_cm") val chestCm: Double?,
    @ColumnInfo(name = "arm_cm") val armCm: Double?,
    @ColumnInfo(name = "hip_cm") val hipCm: Double?,
    @ColumnInfo(name = "thigh_cm") val thighCm: Double?,
    val note: String?,
    val deleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    // Smart-scale body composition (v15).
    val bmi: Double? = null,
    @ColumnInfo(name = "visceral_fat") val visceralFat: Double? = null,
    @ColumnInfo(name = "muscle_kg") val muscleKg: Double? = null,
    @ColumnInfo(name = "water_pct") val waterPct: Double? = null,
    @ColumnInfo(name = "bone_kg") val boneKg: Double? = null,
    @ColumnInfo(name = "protein_pct") val proteinPct: Double? = null,
    @ColumnInfo(name = "bmr_kcal") val bmrKcal: Double? = null,
    @ColumnInfo(name = "body_age") val bodyAge: Double? = null,
    @ColumnInfo(name = "body_score") val bodyScore: Double? = null,
    @ColumnInfo(name = "ideal_weight_kg") val idealWeightKg: Double? = null,
)

/** Morning recovery (see insights.Recovery): parts vs your 30-day baseline, sleep debt, bedtime target. */
@Entity(tableName = "recovery_daily")
data class RecoveryDailyEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    val score: Int?,
    @ColumnInfo(name = "hrv_ms") val hrvMs: Double?,
    @ColumnInfo(name = "hrv_base") val hrvBase: Double?,
    @ColumnInfo(name = "resting_hr") val restingHr: Double?,
    @ColumnInfo(name = "rhr_base") val rhrBase: Double?,
    @ColumnInfo(name = "sleep_min") val sleepMin: Int?,
    @ColumnInfo(name = "need_min") val needMin: Int,
    @ColumnInfo(name = "debt_7d_min") val debt7dMin: Int,
    @ColumnInfo(name = "bedtime_target") val bedtimeTarget: String?,
)

/** A reminder the phone fires itself (set by Claude or the user). Times are IST "HH:MM". */
@Entity(tableName = "reminder")
data class ReminderEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String?,
    val time: String,
    @ColumnInfo(name = "every_min") val everyMin: Int?,
    @ColumnInfo(name = "end_time") val endTime: String?,
    /** daily / weekdays / weekends / "mon,wed,fri"; null when [date] is set. */
    val days: String?,
    val date: String?,
    /** water_logged / walked / ate */
    @ColumnInfo(name = "skip_if") val skipIf: String?,
    val active: Boolean,
    @ColumnInfo(name = "created_by") val createdBy: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Every mood the user picks, with its time, so a day's ups and downs can be seen (mood_daily keeps the day's average). */
@Entity(tableName = "mood_log", indices = [Index("local_date")])
data class MoodLogEntity(
    @PrimaryKey val ts: Long,
    @ColumnInfo(name = "local_date") val localDate: String,
    val mood: Int,
)

/** A note / to-do on the Notes tab. Written by the user in the app or by Claude over MCP; newest edit wins. */
@Entity(tableName = "todo")
data class TodoEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String?,
    /** todo / doing / done */
    val status: String,
    @ColumnInfo(name = "due_date") val dueDate: String?,
    /** 1 high · 2 medium · 3 low */
    val priority: Int?,
    /** "HH:MM": a phone reminder on the due date (or every day/week when it repeats). */
    @ColumnInfo(name = "remind_at") val remindAt: String?,
    /** Comma-separated, lowercase. */
    val tags: String?,
    /** daily / weekly; completing it moves the due date on. */
    val repeat: String?,
    /** [{"text":"…","done":false}] */
    @ColumnInfo(name = "checklist_json") val checklistJson: String?,
    /** spend / workout / meal + that row's id. */
    @ColumnInfo(name = "link_kind") val linkKind: String?,
    @ColumnInfo(name = "link_id") val linkId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "completed_at") val completedAt: Long?,
    val deleted: Boolean,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Nag until done (v18): re-notify every N minutes after the reminder until it's done, snoozed or moved. */
    @ColumnInfo(name = "nag_every_min") val nagEveryMin: Int? = null,
    @ColumnInfo(name = "max_snoozes") val maxSnoozes: Int? = null,
    @ColumnInfo(defaultValue = "0") val nags: Int = 0,
    @ColumnInfo(defaultValue = "0") val snoozes: Int = 0,
    @ColumnInfo(defaultValue = "0") val dismissals: Int = 0,
    /** Habit streaks (v19), for repeating tasks: done on consecutive days / weeks, the best run, and the last day it was done. */
    @ColumnInfo(defaultValue = "0") val streak: Int = 0,
    @ColumnInfo(name = "best_streak", defaultValue = "0") val bestStreak: Int = 0,
    @ColumnInfo(name = "last_done") val lastDone: String? = null,
)

/**
 * The Chat tab: things the user leaves for Claude (a meal photo, a gym note) and Claude's replies.
 * Stays on the phone; Claude reads pending items over the live link and marks them handled.
 */
@Entity(tableName = "inbox", indices = [androidx.room.Index("ts")])
data class InboxMessageEntity(
    @PrimaryKey val id: String,
    val ts: Long,
    /** me / claude */
    val author: String,
    val text: String?,
    /** File name of the encrypted photo in the app's private inbox folder. */
    val photo: String?,
    /** pending (waiting for Claude) / done. Claude's own messages are always done. */
    val status: String,
    /** Claude's note on what it did, e.g. "Logged lunch: 640 kcal, 38 g protein". */
    @ColumnInfo(name = "handled_note") val handledNote: String?,
    @ColumnInfo(name = "handled_at") val handledAt: Long?,
    /** For Claude's replies: the message ids it answers. */
    @ColumnInfo(name = "reply_to") val replyTo: String?,
)

/**
 * A rule Claude (or the user) writes and the phone runs by itself, instantly: a trigger (time, screen on,
 * app opened, arriving/leaving a place, battery, calendar event, steps by a time), optional conditions,
 * and an action (notification, widget text, do-not-disturb). JSON fields are parsed by app.lyfra.automation.
 */
@Entity(tableName = "automation")
data class AutomationEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "trigger_json") val triggerJson: String,
    @ColumnInfo(name = "conditions_json") val conditionsJson: String?,
    @ColumnInfo(name = "action_json") val actionJson: String,
    /** Minimum minutes between two firings. */
    @ColumnInfo(name = "cooldown_min") val cooldownMin: Int,
    val active: Boolean,
    /** claude / me */
    @ColumnInfo(name = "created_by") val createdBy: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "last_fired") val lastFired: Long?,
    @ColumnInfo(name = "fire_count") val fireCount: Int,
    /** Why it last didn't fire or what it did, e.g. "DND needs permission". */
    @ColumnInfo(name = "last_note") val lastNote: String?,
)

/** A health document the user keeps in the app (lab report, prescription, scan…), file encrypted on the phone. */
@Entity(tableName = "health_record", indices = [androidx.room.Index("date")])
data class HealthRecordEntity(
    @PrimaryKey val id: String,
    /** When it was added. */
    val ts: Long,
    /** The document's own date, YYYY-MM-DD. */
    val date: String,
    /** lab / prescription / scan / report / vaccination / other */
    val kind: String,
    val title: String,
    /** File names of the encrypted pages (JPEG, one per page; PDFs are rendered on the phone). */
    val pages: String?,
    val notes: String?,
    /** Values read from it, JSON [{name, value, unit, ref_low, ref_high, flag}]. */
    @ColumnInfo(name = "values_json") val valuesJson: String?,
    /** Whether Claude has read and summarised it. */
    val summary: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** The user's health profile as key → value (height, conditions, allergies, medications, diet…). */
@Entity(tableName = "health_profile")
data class HealthProfileEntity(
    @PrimaryKey val key: String,
    val value: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Someone the user wants to keep in touch with; last contact comes from the call log on the phone. */
@Entity(tableName = "keep_in_touch")
data class KeepInTouchEntity(
    /** Normalised phone number (last 10 digits). Never leaves the phone. */
    @PrimaryKey val number: String,
    val name: String,
    @ColumnInfo(name = "every_days") val everyDays: Int,
    @ColumnInfo(name = "snoozed_until") val snoozedUntil: Long?,
    @ColumnInfo(name = "last_nudged") val lastNudged: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
