package app.lyfra.collectors.health

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.ExerciseSessionEntity
import app.lyfra.core.data.entity.HealthDailyEntity
import app.lyfra.core.data.entity.HeartHourlyEntity
import app.lyfra.core.data.entity.SleepSessionEntity
import app.lyfra.core.model.LyfraTime
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.Period
import kotlin.reflect.KClass

/**
 * Reads Fitbit (and any other app's) data from Health Connect on-device (spec 2 & 4, collector 1).
 * First run backfills 90 days; later runs use the Changes API to find which days changed and
 * recompute just those days' aggregates.
 */
class HealthCollector(private val context: Context, private val db: LyfraDatabase) {
    private val day = 24 * 3_600_000L
    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    data class Result(val token: String?, val rows: Int, val note: String)

    suspend fun grantedPermissions(): Set<String> =
        if (isAvailable(context)) client.permissionController.getGrantedPermissions() else emptySet()

    fun backgroundReadAvailable(): Boolean = try {
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    } catch (_: Throwable) { false }

    suspend fun sync(now: Long, token: String?): Result {
        val granted = grantedPermissions()
        val types = RECORD_TYPES.filter { HealthPermission.getReadPermission(it) in granted }.toSet()
        if (types.isEmpty()) return Result(token, 0, "no Health Connect permissions")

        var from = LyfraTime.dayStart(now) - 2 * day
        var newToken = token
        var note: String
        if (token == null) {
            from = LyfraTime.dayStart(now) - BACKFILL_DAYS * day
            note = "backfill $BACKFILL_DAYS days"
        } else {
            var t: String = token
            var earliest = Long.MAX_VALUE
            var count = 0
            var expired = false
            do {
                val resp = client.getChanges(t)
                if (resp.changesTokenExpired) { expired = true; break }
                for (c in resp.changes) if (c is UpsertionChange) {
                    count++
                    earliest = minOf(earliest, recordStart(c.record))
                }
                t = resp.nextChangesToken
            } while (resp.hasMore)
            newToken = if (expired) null else t
            if (expired) from = LyfraTime.dayStart(now) - 30 * day
            else if (earliest < from) from = maxOf(LyfraTime.dayStart(earliest), LyfraTime.dayStart(now) - BACKFILL_DAYS * day)
            note = if (expired) "token expired, re-read 30 days" else "$count changes"
        }
        if (newToken == null) newToken = client.getChangesToken(ChangesTokenRequest(types))

        val rows = recompute(from, now, types)
        return Result(newToken, rows, note)
    }

    private fun recordStart(r: Record): Long = when (r) {
        is StepsRecord -> r.startTime.toEpochMilli()
        is HeartRateRecord -> r.startTime.toEpochMilli()
        is SleepSessionRecord -> r.startTime.toEpochMilli()
        is ExerciseSessionRecord -> r.startTime.toEpochMilli()
        is TotalCaloriesBurnedRecord -> r.startTime.toEpochMilli()
        is RestingHeartRateRecord -> r.time.toEpochMilli()
        is OxygenSaturationRecord -> r.time.toEpochMilli()
        is HeartRateVariabilityRmssdRecord -> r.time.toEpochMilli()
        is WeightRecord -> r.time.toEpochMilli()
        else -> System.currentTimeMillis()
    }

    private suspend fun recompute(from: Long, to: Long, types: Set<KClass<out Record>>): Int {
        var rows = 0
        val dailyMetrics = buildSet<AggregateMetric<*>> {
            if (StepsRecord::class in types) add(StepsRecord.COUNT_TOTAL)
            if (TotalCaloriesBurnedRecord::class in types) add(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
            if (HeartRateRecord::class in types) { add(HeartRateRecord.BPM_MIN); add(HeartRateRecord.BPM_MAX) }
            if (RestingHeartRateRecord::class in types) add(RestingHeartRateRecord.BPM_AVG)
            if (WeightRecord::class in types) add(WeightRecord.WEIGHT_AVG)
            if (ExerciseSessionRecord::class in types) add(ExerciseSessionRecord.EXERCISE_DURATION_TOTAL)
        }
        val days = linkedMapOf<String, HealthDailyEntity>()
        val nowMs = System.currentTimeMillis()
        fun blank(d: String) = HealthDailyEntity(
            localDate = d, steps = null, activeMin = null, calories = null, restingHr = null, hrMin = null, hrMax = null,
            hrvMs = null, spo2Avg = null, weightKg = null, source = null, updatedAt = nowMs,
        )

        if (dailyMetrics.isNotEmpty()) {
            val range = TimeRangeFilter.between(local(from), local(to))
            val groups = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(dailyMetrics, range, Period.ofDays(1)))
            /*
             * Steps/calories: several apps write them (Fitbit, Google Fit, the phone's pedometer) and
             * Health Connect's merged total matches none of them. The wearable is the truth, so use
             * Fitbit's own numbers whenever it has data for that day.
             */
            val fitbitMetrics = dailyMetrics.filter { it == StepsRecord.COUNT_TOTAL || it == TotalCaloriesBurnedRecord.ENERGY_TOTAL }.toSet()
            val fitbit = if (fitbitMetrics.isEmpty()) emptyMap() else client.aggregateGroupByPeriod(
                AggregateGroupByPeriodRequest(fitbitMetrics, range, Period.ofDays(1), dataOriginFilter = setOf(DataOrigin(FITBIT))),
            ).associateBy { it.startTime.toLocalDate().toString() }
            for (g in groups) {
                val d = g.startTime.toLocalDate().toString()
                val r = g.result
                val fb = fitbit[d]?.result
                val fbSteps = fb?.get(StepsRecord.COUNT_TOTAL)?.takeIf { it > 0 }
                val fbCal = fb?.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL)?.inKilocalories?.takeIf { it > 0 }
                days[d] = blank(d).copy(
                    steps = fbSteps ?: r[StepsRecord.COUNT_TOTAL],
                    calories = fbCal ?: r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
                    hrMin = r[HeartRateRecord.BPM_MIN],
                    hrMax = r[HeartRateRecord.BPM_MAX],
                    restingHr = r[RestingHeartRateRecord.BPM_AVG]?.toDouble(),
                    weightKg = r[WeightRecord.WEIGHT_AVG]?.inKilograms,
                    activeMin = r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMinutes()?.toInt(),
                    source = if (fbSteps != null) "fitbit" else r.dataOrigins.joinToString(",") { shortOrigin(it.packageName) }.ifEmpty { null },
                )
            }
        }

        if (HeartRateVariabilityRmssdRecord::class in types) {
            readAll(HeartRateVariabilityRmssdRecord::class, from, to)
                .groupBy { LyfraTime.localDate(it.time.toEpochMilli()) }
                .forEach { (d, list) ->
                    days[d] = (days[d] ?: blank(d)).copy(hrvMs = list.map { it.heartRateVariabilityMillis }.average())
                }
        }
        if (OxygenSaturationRecord::class in types) {
            readAll(OxygenSaturationRecord::class, from, to).also { l ->
                Log.i("Lyfra/Health", "SpO2 records: ${l.size} in range, by app: " + l.groupBy { shortOrigin(it.metadata.dataOrigin.packageName) }.mapValues { it.value.size })
            }
                .groupBy { LyfraTime.localDate(it.time.toEpochMilli()) }
                .forEach { (d, list) -> days[d] = (days[d] ?: blank(d)).copy(spo2Avg = list.map { it.percentage.value }.average()) }
        }
        // Resting HR comes only from real RestingHeartRate records (Google Fit writes them; Fitbit doesn't).
        // Days without one stay blank: no estimates. Logged for diagnosis.
        if (RestingHeartRateRecord::class in types) {
            val rhr = readAll(RestingHeartRateRecord::class, from, to)
            Log.i("Lyfra/Health", "RHR records by day: " + rhr.groupBy { LyfraTime.localDate(it.time.toEpochMilli()) }
                .toSortedMap().entries.toList().takeLast(21).joinToString { (d, l) -> "$d=${l.joinToString("/") { "${it.beatsPerMinute}@${shortOrigin(it.metadata.dataOrigin.packageName)}" }}" })
        }
        val dailyRows = days.values.filter {
            it.steps != null || it.calories != null || it.restingHr != null || it.hrMin != null ||
                it.hrvMs != null || it.spo2Avg != null || it.weightKg != null
        }
        db.health().upsertDaily(dailyRows)
        rows += dailyRows.size

        if (HeartRateRecord::class in types) {
            val hrFrom = maxOf(from, to - 30 * day)
            val hourly = client.aggregateGroupByDuration(
                AggregateGroupByDurationRequest(
                    metrics = setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MAX),
                    timeRangeFilter = TimeRangeFilter.between(Instant.ofEpochMilli(LyfraTime.hourStart(hrFrom)), Instant.ofEpochMilli(to)),
                    timeRangeSlicer = Duration.ofHours(1),
                ),
            ).mapNotNull { g ->
                val avg = g.result[HeartRateRecord.BPM_AVG] ?: return@mapNotNull null
                val start = g.startTime.toEpochMilli()
                HeartHourlyEntity(start, LyfraTime.localDate(start), g.result[HeartRateRecord.BPM_MIN] ?: avg, avg, g.result[HeartRateRecord.BPM_MAX] ?: avg)
            }
            db.health().upsertHeart(hourly)
            rows += hourly.size
        }

        if (SleepSessionRecord::class in types) {
            val sessions = readAll(SleepSessionRecord::class, from - day, to).map { s -> sleepEntity(s) }
            db.health().deleteSleepBetween(from, to)
            db.health().upsertSleep(sessions)
            rows += sessions.size
        }

        if (ExerciseSessionRecord::class in types) {
            val ex = readAll(ExerciseSessionRecord::class, from, to).map { e ->
                val start = e.startTime.toEpochMilli()
                ExerciseSessionEntity(
                    id = e.metadata.id, type = exerciseName(e.exerciseType), title = e.title,
                    start = start, end = e.endTime.toEpochMilli(), localDate = LyfraTime.localDate(start),
                    calories = null, avgHr = null, source = shortOrigin(e.metadata.dataOrigin.packageName),
                )
            }
            // Fitbit and Google Fit often log the same walk. Keep the Fitbit one; drop another app's
            // session if it overlaps a Fitbit session by more than half of its length.
            val fitbit = ex.filter { it.source == "fitbit" }
            val deduped = ex.filter { e ->
                e.source == "fitbit" || fitbit.none { f ->
                    val ov = minOf(e.end, f.end) - maxOf(e.start, f.start)
                    ov >= minOf(e.end - e.start, f.end - f.start) / 2 // half of the shorter one
                }
            }
            db.health().deleteExerciseBetween(from, to)
            db.health().upsertExercise(deduped)
            rows += deduped.size
        }
        return rows
    }

    /**
     * Writes food/drink entries as NutritionRecord and fluids as HydrationRecord. The entry id is the
     * clientRecordId, so re-writing updates instead of duplicating; deleted entries are removed.
     * @return ids handled, or empty if write permission is missing.
     */
    suspend fun writeIntake(rows: List<app.lyfra.core.data.entity.IntakeEntity>): List<String> {
        if (!isAvailable(context)) return emptyList()
        val granted = client.permissionController.getGrantedPermissions()
        val canFood = HealthPermission.getWritePermission(androidx.health.connect.client.records.NutritionRecord::class) in granted
        val canWater = HealthPermission.getWritePermission(androidx.health.connect.client.records.HydrationRecord::class) in granted
        if (!canFood && !canWater) return emptyList()
        val zone = java.time.ZoneId.systemDefault().rules
        val records = mutableListOf<Record>()
        val deleteFood = mutableListOf<String>(); val deleteWater = mutableListOf<String>()
        for (r in rows) {
            val start = Instant.ofEpochMilli(r.ts); val end = start.plusSeconds(60)
            val off = zone.getOffset(start)
            if (r.deleted) { deleteFood += "n-${r.id}"; deleteWater += "h-${r.id}"; continue }
            if (canFood && r.kind != "water" && (r.kcal ?: 0.0) > 0) records += androidx.health.connect.client.records.NutritionRecord(
                startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off, name = r.name.take(100),
                energy = r.kcal?.let { androidx.health.connect.client.units.Energy.kilocalories(it) },
                protein = r.proteinG?.let { androidx.health.connect.client.units.Mass.grams(it) },
                totalCarbohydrate = r.carbsG?.let { androidx.health.connect.client.units.Mass.grams(it) },
                totalFat = r.fatG?.let { androidx.health.connect.client.units.Mass.grams(it) },
                sugar = r.sugarG?.let { androidx.health.connect.client.units.Mass.grams(it) },
                caffeine = r.caffeineMg?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                dietaryFiber = r.fiberG?.let { androidx.health.connect.client.units.Mass.grams(it) },
                sodium = r.sodiumMg?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                vitaminA = micro(r, "vitamin_a_mcg")?.let { androidx.health.connect.client.units.Mass.micrograms(it) },
                vitaminC = micro(r, "vitamin_c_mg")?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                vitaminD = micro(r, "vitamin_d_mcg")?.let { androidx.health.connect.client.units.Mass.micrograms(it) },
                vitaminB12 = micro(r, "vitamin_b12_mcg")?.let { androidx.health.connect.client.units.Mass.micrograms(it) },
                iron = micro(r, "iron_mg")?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                calcium = micro(r, "calcium_mg")?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                potassium = micro(r, "potassium_mg")?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                magnesium = micro(r, "magnesium_mg")?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                zinc = micro(r, "zinc_mg")?.let { androidx.health.connect.client.units.Mass.milligrams(it) },
                metadata = androidx.health.connect.client.records.metadata.Metadata.manualEntry(clientRecordId = "n-${r.id}", clientRecordVersion = r.updatedAt),
            )
            if (canWater && (r.waterMl ?: 0.0) > 0) records += androidx.health.connect.client.records.HydrationRecord(
                startTime = start, startZoneOffset = off, endTime = end, endZoneOffset = off,
                volume = androidx.health.connect.client.units.Volume.milliliters(r.waterMl!!),
                metadata = androidx.health.connect.client.records.metadata.Metadata.manualEntry(clientRecordId = "h-${r.id}", clientRecordVersion = r.updatedAt),
            )
        }
        if (records.isNotEmpty()) client.insertRecords(records) // same clientRecordId + newer version = update
        if (canFood && deleteFood.isNotEmpty()) client.deleteRecords(androidx.health.connect.client.records.NutritionRecord::class, emptyList(), deleteFood)
        if (canWater && deleteWater.isNotEmpty()) client.deleteRecords(androidx.health.connect.client.records.HydrationRecord::class, emptyList(), deleteWater)
        return rows.map { it.id }
    }

    private fun sleepEntity(s: SleepSessionRecord): SleepSessionEntity {
        var deep = 0L; var light = 0L; var rem = 0L; var awake = 0L; var asleep = 0L
        for (st in s.stages) {
            val ms = st.endTime.toEpochMilli() - st.startTime.toEpochMilli()
            when (st.stage) {
                SleepSessionRecord.STAGE_TYPE_DEEP -> deep += ms
                SleepSessionRecord.STAGE_TYPE_LIGHT -> light += ms
                SleepSessionRecord.STAGE_TYPE_REM -> rem += ms
                SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> awake += ms
                SleepSessionRecord.STAGE_TYPE_SLEEPING -> asleep += ms
            }
        }
        val start = s.startTime.toEpochMilli()
        val end = s.endTime.toEpochMilli()
        val inBed = end - start
        val sleptMs = if (s.stages.isEmpty()) inBed else deep + light + rem + asleep
        return SleepSessionEntity(
            id = s.metadata.id, start = start, end = end, localDate = LyfraTime.localDate(end),
            durationMin = (sleptMs / 60_000).toInt(),
            deepMin = (deep / 60_000).toInt(), lightMin = (light / 60_000).toInt(),
            remMin = (rem / 60_000).toInt(), awakeMin = (awake / 60_000).toInt(),
            efficiency = if (inBed > 0 && s.stages.isNotEmpty()) sleptMs.toDouble() / inBed else null,
            source = shortOrigin(s.metadata.dataOrigin.packageName),
        )
    }

    private suspend fun <T : Record> readAll(type: KClass<T>, from: Long, to: Long): List<T> {
        val out = mutableListOf<T>()
        var page: String? = null
        do {
            val resp = client.readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(Instant.ofEpochMilli(from), Instant.ofEpochMilli(to)),
                    pageSize = 2000,
                    pageToken = page,
                ),
            )
            out += resp.records
            page = resp.pageToken
        } while (page != null && out.size < 50_000)
        return out
    }

    /** One weigh-in: everything a scale app wrote at (about) the same minute. */
    data class ScaleReading(
        val ts: Long, val weightKg: Double?, val bodyFatPct: Double?, val boneKg: Double?, val waterKg: Double?, val bmrKcal: Double?,
        val leanKg: Double?, val heightM: Double?, val origin: String,
    )

    /** Smart-scale records from Health Connect (weight, body fat, bone, water, BMR, lean mass), grouped per weigh-in. */
    suspend fun scaleReadings(from: Long, to: Long): List<ScaleReading> {
        val granted = grantedPermissions()
        fun ok(t: KClass<out Record>) = HealthPermission.getReadPermission(t) in granted
        data class P(val ts: Long, val origin: String, val kind: String, val v: Double)
        val pts = mutableListOf<P>()
        suspend fun <T : Record> grab(t: KClass<T>, f: (T) -> P?) { if (ok(t)) runCatching { readAll(t, from, to) }.getOrDefault(emptyList()).mapNotNullTo(pts, f) }
        grab(WeightRecord::class) { P(it.time.toEpochMilli(), it.metadata.dataOrigin.packageName, "w", it.weight.inKilograms) }
        grab(androidx.health.connect.client.records.BodyFatRecord::class) { P(it.time.toEpochMilli(), it.metadata.dataOrigin.packageName, "f", it.percentage.value) }
        grab(androidx.health.connect.client.records.BoneMassRecord::class) { P(it.time.toEpochMilli(), it.metadata.dataOrigin.packageName, "b", it.mass.inKilograms) }
        grab(androidx.health.connect.client.records.BodyWaterMassRecord::class) { P(it.time.toEpochMilli(), it.metadata.dataOrigin.packageName, "h2o", it.mass.inKilograms) }
        grab(androidx.health.connect.client.records.BasalMetabolicRateRecord::class) { P(it.time.toEpochMilli(), it.metadata.dataOrigin.packageName, "bmr", it.basalMetabolicRate.inKilocaloriesPerDay) }
        grab(androidx.health.connect.client.records.LeanBodyMassRecord::class) { P(it.time.toEpochMilli(), it.metadata.dataOrigin.packageName, "lean", it.mass.inKilograms) }
        val heights = if (ok(androidx.health.connect.client.records.HeightRecord::class))
            runCatching { readAll(androidx.health.connect.client.records.HeightRecord::class, from - 3650L * day, to) }.getOrDefault(emptyList()).sortedBy { it.time } else emptyList()
        // A weigh-in = records within 2 minutes of each other from the same app.
        val groups = mutableListOf<MutableList<P>>()
        pts.sortedBy { it.ts }.forEach { p ->
            val g = groups.lastOrNull { g -> g[0].origin == p.origin && p.ts - g[0].ts <= 120_000L }
            if (g != null && g.none { it.kind == p.kind }) g += p else groups += mutableListOf(p)
        }
        return groups.filter { g -> g.any { it.kind == "w" || it.kind == "f" } }.map { g ->
            fun v(k: String) = g.firstOrNull { it.kind == k }?.v
            val t = g[0].ts
            ScaleReading(t, v("w"), v("f"), v("b"), v("h2o"), v("bmr"), v("lean"),
                heights.lastOrNull { it.time.toEpochMilli() <= t + day }?.height?.inMeters, g[0].origin)
        }
    }

    private fun local(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), LyfraTime.ZONE)

    private fun shortOrigin(pkg: String): String = when (pkg) {
        "com.fitbit.FitbitMobile" -> "fitbit"
        "com.google.android.apps.fitness" -> "google_fit"
        "com.sec.android.app.shealth" -> "samsung_health"
        "com.google.android.apps.healthdata" -> "health_connect"
        else -> pkg.substringAfterLast('.')
    }

    private fun exerciseName(t: Int): String = when (t) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Walk"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Run"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Cycling"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Hike"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "Strength"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim"
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"
        ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON -> "Badminton"
        ExerciseSessionRecord.EXERCISE_TYPE_CRICKET -> "Cricket"
        ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "Football"
        else -> "Workout"
    }

    companion object {
        const val BACKFILL_DAYS = 90L
        const val FITBIT = "com.fitbit.FitbitMobile"
        val RECORD_TYPES: Set<KClass<out Record>> = setOf(
            StepsRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class, SleepSessionRecord::class,
            ExerciseSessionRecord::class, OxygenSaturationRecord::class, HeartRateVariabilityRmssdRecord::class,
            WeightRecord::class, TotalCaloriesBurnedRecord::class,
        )
        /** Smart-scale body composition (imported into the Body log). */
        val SCALE_TYPES: Set<KClass<out Record>> = setOf(
            androidx.health.connect.client.records.BodyFatRecord::class, androidx.health.connect.client.records.BoneMassRecord::class,
            androidx.health.connect.client.records.BodyWaterMassRecord::class, androidx.health.connect.client.records.BasalMetabolicRateRecord::class,
            androidx.health.connect.client.records.LeanBodyMassRecord::class, androidx.health.connect.client.records.HeightRecord::class,
        )
        /** Food & water logged via Claude are written to Health Connect, so Fitbit/Google Health see them too. */
        val WRITE_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getWritePermission(androidx.health.connect.client.records.NutritionRecord::class),
            HealthPermission.getWritePermission(androidx.health.connect.client.records.HydrationRecord::class),
        )
        val PERMISSIONS: Set<String> = (RECORD_TYPES + SCALE_TYPES).map { HealthPermission.getReadPermission(it) }.toSet() + WRITE_PERMISSIONS +
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND +
            HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

        fun isAvailable(context: Context): Boolean =
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

        fun log(msg: String, e: Throwable? = null) = Log.w("Lyfra/Health", msg, e)
    }

    private fun micro(r: app.lyfra.core.data.entity.IntakeEntity, key: String): Double? =
        r.microsJson?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }?.let { if (it.has(key)) it.optDouble(key) else null }
}
