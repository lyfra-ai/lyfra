package app.lyfra.util

import android.content.Context
import android.util.Log
import app.lyfra.collectors.health.HealthCollector
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.BodyLogEntity
import app.lyfra.core.model.LyfraTime
import org.json.JSONObject

/**
 * Smart-scale weigh-ins from Health Connect (Zepp Life / Mi Fitness / Google Fit / Fitbit…) become Body log
 * readings automatically, one per weigh-in, tagged with where they came from. A weigh-in already logged
 * through Claude (e.g. from a screenshot, with more detail) within 2 hours is left alone, and a reading the
 * user deleted stays deleted.
 */
object ScaleImport {
    private const val TAG = "Lyfra/Scale"
    private const val DAY = 86_400_000L
    @Volatile private var lastRun = 0L

    fun appName(ctx: Context, pkg: String): String = when (pkg) {
        "com.xiaomi.hm.health" -> "Zepp Life"
        "com.mi.health" -> "Mi Fitness"
        "com.huami.watch.hmwatchmanager" -> "Zepp"
        "com.google.android.apps.fitness" -> "Google Fit"
        "com.fitbit.FitbitMobile" -> "Fitbit"
        "com.sec.android.app.shealth" -> "Samsung Health"
        else -> runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg.substringAfterLast('.'))
    }

    /** @return rows added or changed (also written to the phone copy Claude reads). */
    suspend fun run(ctx: Context, db: LyfraDatabase, push: (List<JSONObject>) -> Unit, now: Long = System.currentTimeMillis(), days: Int = 30): Int {
        if (now - lastRun < 10 * 60_000L || !HealthCollector.isAvailable(ctx)) return 0
        lastRun = now
        val readings = runCatching { HealthCollector(ctx, db).scaleReadings(now - days * DAY, now + 60_000L) }
            .onFailure { Log.w(TAG, "read failed", it) }.getOrDefault(emptyList())
        if (readings.isEmpty()) return 0
        val existing = db.plans().bodyBetweenAll(now - days * DAY - 3 * 3_600_000L, now + DAY)
        val out = mutableListOf<BodyLogEntity>()
        for (r in readings) {
            val id = "hc-${r.ts / 60_000}"
            val mine = existing.firstOrNull { it.id == id }
            if (mine?.deleted == true) continue
            // Logged through Claude already (a screenshot or message about the same weigh-in): keep that one.
            if (existing.any { !it.id.startsWith("hc-") && !it.deleted && kotlin.math.abs(it.ts - r.ts) <= 2 * 3_600_000L }) continue
            val w = r.weightKg?.let { round(it, 2) }
            val row = BodyLogEntity(
                id = id, ts = r.ts, localDate = LyfraTime.localDate(r.ts), weightKg = w, bodyFatPct = r.bodyFatPct?.let { round(it, 1) },
                waistCm = null, chestCm = null, armCm = null, hipCm = null, thighCm = null,
                note = "Health Connect · ${appName(ctx, r.origin)}" + (r.leanKg?.let { " · lean mass ${round(it, 1)} kg" } ?: ""),
                deleted = false, updatedAt = mine?.updatedAt ?: now,
                bmi = if (w != null && r.heightM != null && r.heightM!! > 1.0) round(w / (r.heightM!! * r.heightM!!), 1) else null,
                boneKg = r.boneKg?.let { round(it, 2) },
                waterPct = if (r.waterKg != null && w != null && w > 0) round(r.waterKg!! / w * 100, 1) else null,
                bmrKcal = r.bmrKcal?.let { round(it, 0) },
            )
            if (mine == null || mine.copy(updatedAt = 0) != row.copy(updatedAt = 0)) out += row.copy(updatedAt = now)
        }
        if (out.isEmpty()) return 0
        db.plans().upsertBody(out)
        push(out.map(::toJson))
        Log.i(TAG, "Imported ${out.size} weigh-ins from Health Connect")
        return out.size
    }

    private fun round(v: Double, d: Int): Double { val f = Math.pow(10.0, d.toDouble()); return Math.round(v * f) / f }

    fun toJson(b: BodyLogEntity): JSONObject = JSONObject().apply {
        fun p(k: String, v: Any?) = put(k, v ?: JSONObject.NULL)
        p("id", b.id); p("ts", b.ts); p("local_date", b.localDate); p("weight_kg", b.weightKg); p("body_fat_pct", b.bodyFatPct)
        p("waist_cm", b.waistCm); p("chest_cm", b.chestCm); p("arm_cm", b.armCm); p("hip_cm", b.hipCm); p("thigh_cm", b.thighCm)
        p("note", b.note); p("deleted", if (b.deleted) 1 else 0); p("updated_at", b.updatedAt)
        p("bmi", b.bmi); p("visceral_fat", b.visceralFat); p("muscle_kg", b.muscleKg); p("water_pct", b.waterPct); p("bone_kg", b.boneKg)
        p("protein_pct", b.proteinPct); p("bmr_kcal", b.bmrKcal); p("body_age", b.bodyAge); p("body_score", b.bodyScore); p("ideal_weight_kg", b.idealWeightKg)
    }

    /** Health Connect read permissions Lyfra asks for but doesn't have (for get_data_status). */
    suspend fun missingPermissions(ctx: Context, db: LyfraDatabase): List<String> {
        if (!HealthCollector.isAvailable(ctx)) return listOf("Health Connect not available")
        val granted = runCatching { HealthCollector(ctx, db).grantedPermissions() }.getOrDefault(emptySet())
        return (HealthCollector.RECORD_TYPES + HealthCollector.SCALE_TYPES)
            .filter { androidx.health.connect.client.permission.HealthPermission.getReadPermission(it) !in granted }
            .map { it.simpleName.orEmpty().removeSuffix("Record") }
    }
}
