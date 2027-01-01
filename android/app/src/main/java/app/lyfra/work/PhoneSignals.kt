package app.lyfra.work

import android.Manifest
import android.app.AlarmManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.entity.DeviceEventEntity
import app.lyfra.core.data.entity.PhoneDailyEntity
import app.lyfra.core.model.LyfraTime
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cheap extra signals about the user's day: data used, photos taken, listening and earbud time,
 * the alarm that rang, and when bedtime / Do Not Disturb was switched on. Rolled up hourly.
 */
@Singleton
class PhoneSignals @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val db: LyfraDatabase,
    private val prefs: AppPrefs,
) {
    private val dao = db.signals()
    private val day = 24 * 3_600_000L

    suspend fun event(type: String, ts: Long = System.currentTimeMillis()) = dao.event(DeviceEventEntity(ts = ts, type = type))

    /** Remember the next alarm; once it has passed, it's "the alarm that rang" for that morning. */
    private suspend fun trackAlarm(now: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pending = prefs.raw.getLong("alarm_pending", 0)
        if (pending in 1..now) {
            val d = LyfraTime.localDate(pending)
            if (LyfraTime.hourOfDay(pending) in 3..12) dao.upsertDay((dao.day(d) ?: PhoneDailyEntity(d)).copy(alarmAt = pending))
            prefs.raw.edit().putLong("alarm_pending", 0).apply()
        }
        am?.nextAlarmClock?.triggerTime?.let { prefs.raw.edit().putLong("alarm_pending", it).apply() }
    }

    private fun mb(type: Int, from: Long, to: Long): Double? = try {
        val nsm = ctx.getSystemService(NetworkStatsManager::class.java)
        val b: NetworkStats.Bucket = nsm.querySummaryForDevice(type, null, from, to)
        (b.rxBytes + b.txBytes) / 1_048_576.0
    } catch (_: Exception) { null }

    private fun photos(from: Long, to: Long): Int? {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(ctx, perm) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.DATE_TAKEN} >= ? AND ${MediaStore.Images.Media.DATE_TAKEN} < ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf(from.toString(), to.toString(), "%DCIM%"), null,
            )?.use { it.count }
        } catch (_: Exception) { null }
    }

    /** Minutes covered by on/off events of one kind (e.g. headphones_on/off) inside a day. */
    private suspend fun minutesBetween(on: String, off: String, from: Long, to: Long): Int {
        val ev = dao.events(from - day, to)
        var start: Long? = null; var total = 0L
        for (e in ev) {
            if (e.type == on && start == null) start = e.ts
            if (e.type == off && start != null) { total += (minOf(e.ts, to) - maxOf(start, from)).coerceAtLeast(0); start = null }
        }
        start?.let { total += (minOf(System.currentTimeMillis(), to) - maxOf(it, from)).coerceAtLeast(0) }
        return (total / 60_000).toInt()
    }

    suspend fun rollUp(now: Long = System.currentTimeMillis()): Int {
        trackAlarm(now)
        var n = 0
        for (back in 0..1) {
            val ds = LyfraTime.dayStart(now) - back * day
            val de = ds + day
            val d = LyfraTime.localDate(ds)
            val media = dao.media(ds, de).sumOf { (minOf(it.end, de) - maxOf(it.start, ds)).coerceAtLeast(0) } / 60_000
            val bedtime = dao.events(ds - 3 * 3_600_000L, ds + 6 * 3_600_000L).firstOrNull { it.type == "dnd_on" }?.ts
            val cur = dao.day(d) ?: PhoneDailyEntity(d)
            dao.upsertDay(cur.copy(
                mobileMb = mb(ConnectivityManager.TYPE_MOBILE, ds, minOf(de, now))?.let { Math.round(it * 10) / 10.0 } ?: cur.mobileMb,
                wifiMb = mb(ConnectivityManager.TYPE_WIFI, ds, minOf(de, now))?.let { Math.round(it * 10) / 10.0 } ?: cur.wifiMb,
                photos = photos(ds, de) ?: cur.photos,
                mediaMin = media.toInt(),
                headphoneMin = minutesBetween("headphones_on", "headphones_off", ds, de),
                bedtimeModeAt = bedtime ?: cur.bedtimeModeAt,
            ))
            n++
        }
        return n
    }

    companion object {
        /** Earbuds / headphones by Bluetooth class. */
        fun isHeadphones(cls: Int?) = cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES ||
            cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
            cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER
    }
}
