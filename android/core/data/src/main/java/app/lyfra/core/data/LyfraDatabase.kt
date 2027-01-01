package app.lyfra.core.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import app.lyfra.core.data.dao.BatteryForecastDao
import app.lyfra.core.data.dao.BatterySampleDao
import app.lyfra.core.data.dao.SelfCostDao
import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.data.entity.BatteryForecastEntity
import app.lyfra.core.data.entity.BatterySampleEntity
import app.lyfra.core.data.entity.JobRunEntity
import app.lyfra.core.data.dao.CalendarDao
import app.lyfra.core.data.dao.HealthDao
import app.lyfra.core.data.dao.MiscDao
import app.lyfra.core.data.dao.NotificationDao
import app.lyfra.core.data.dao.TxnDao
import app.lyfra.core.data.dao.UsageDao
import app.lyfra.core.data.entity.*
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        BatterySampleEntity::class,
        BatteryForecastEntity::class,
        AppSelfCostEntity::class,
        JobRunEntity::class,
        NotificationEventEntity::class,
        TxnEntity::class,
        MerchantOverrideEntity::class,
        CalendarEventEntity::class,
        AppUsageHourlyEntity::class,
        ScreenSessionEntity::class,
        HealthDailyEntity::class,
        SleepSessionEntity::class,
        HeartHourlyEntity::class,
        ExerciseSessionEntity::class,
        CallDailyEntity::class,
        PlaceEntity::class,
        CollectorStateEntity::class,
        InsightEntity::class,
        RuleStateEntity::class,
        IntakeEntity::class,
        SyncSentEntity::class,
        LocationSampleEntity::class,
        TripEntity::class,
        LocationDailyEntity::class,
        PhoneDailyEntity::class,
        MediaSessionEntity::class,
        DeviceEventEntity::class,
        app.lyfra.core.data.entity.MoodDailyEntity::class,
        app.lyfra.core.data.entity.WeatherDailyEntity::class,
        app.lyfra.core.data.entity.GoalEntity::class,
        app.lyfra.core.data.entity.NoteEntity::class,
        app.lyfra.core.data.entity.SubscriptionEntity::class,
        app.lyfra.core.data.entity.SpendLabelEntity::class,
        app.lyfra.core.data.entity.WorkoutLogEntity::class,
        app.lyfra.core.data.entity.TxnEditEntity::class,
        app.lyfra.core.data.entity.BodyLogEntity::class,
        app.lyfra.core.data.entity.RecoveryDailyEntity::class,
        app.lyfra.core.data.entity.ReminderEntity::class,
        app.lyfra.core.data.entity.MoodLogEntity::class,
        app.lyfra.core.data.entity.TodoEntity::class,
        app.lyfra.core.data.entity.InboxMessageEntity::class,
        app.lyfra.core.data.entity.AutomationEntity::class,
        app.lyfra.core.data.entity.HealthRecordEntity::class,
        app.lyfra.core.data.entity.HealthProfileEntity::class,
        app.lyfra.core.data.entity.KeepInTouchEntity::class,
    ],
    version = 19,
    exportSchema = true,
    // v2 only adds tables, so Room generates the migration; M1 battery data is kept.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13), AutoMigration(from = 13, to = 14), AutoMigration(from = 14, to = 15), AutoMigration(from = 15, to = 16), AutoMigration(from = 16, to = 17), AutoMigration(from = 17, to = 18), AutoMigration(from = 18, to = 19)],
)
abstract class LyfraDatabase : RoomDatabase() {
    abstract fun batterySamples(): BatterySampleDao
    abstract fun batteryForecasts(): BatteryForecastDao
    abstract fun selfCost(): SelfCostDao
    abstract fun notifications(): NotificationDao
    abstract fun txns(): TxnDao
    abstract fun calendar(): CalendarDao
    abstract fun usage(): UsageDao
    abstract fun health(): HealthDao
    abstract fun misc(): MiscDao
    abstract fun insights(): app.lyfra.core.data.dao.InsightDao
    abstract fun intake(): app.lyfra.core.data.dao.IntakeDao
    abstract fun syncSent(): app.lyfra.core.data.dao.SyncSentDao
    abstract fun location(): app.lyfra.core.data.dao.LocationDao
    abstract fun signals(): app.lyfra.core.data.dao.SignalsDao
    abstract fun plans(): app.lyfra.core.data.dao.PlanDao

    companion object {
        const val NAME = "lyfra.db"

        /** Opens the SQLCipher-encrypted database. The key lives in Keystore-backed prefs. */
        /** A backup staged by Settings → Restore; swapped in before Room opens the database. */
        const val RESTORE_FILE = "restore-pending.db"

        fun open(context: Context): LyfraDatabase {
            System.loadLibrary("sqlcipher")
            val key = DatabaseKeyStore(context).getOrCreateKey()
            runCatching { finishRestore(context, key) }.onFailure { android.util.Log.w("Lyfra/Backup", "Restore failed", it) }
            return Room.databaseBuilder(context.applicationContext, LyfraDatabase::class.java, NAME)
                .openHelperFactory(SupportOpenHelperFactory(key))
                .build()
        }

        private fun finishRestore(context: Context, key: ByteArray) {
            val pending = context.getDatabasePath(RESTORE_FILE)
            if (!pending.exists()) return
            val store = DatabaseKeyStore(context)
            val pass = store.getSecret("restore_pass")
            val prefs = context.getSharedPreferences("lyfra_restore", Context.MODE_PRIVATE)
            try {
                // Opening with the backup passphrase proves it's right; then re-key to this phone's key.
                val db = net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
                    pending.path, pass ?: error("no passphrase"), null, net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READWRITE, null, null,
                )
                db.rawQuery("SELECT count(*) FROM sqlite_master", arrayOf<String>()).use { it.moveToFirst() }
                val extras = runCatching { BackupExtras.restore(context, db) }.getOrDefault(0)
                val files = runCatching { BackupExtras.restoreFiles(context, db) }.getOrDefault(0)
                // The AI's copy on this phone (mirror.db) still holds what this install had before the restore, and is marked as
                // already filled. Start it again from the restored data: the copy is deleted when it is next opened, and its
                // "filled" marks and bookmarks go, so food, tasks, goals… from the backup reach the AI again.
                context.getSharedPreferences("lyfra_prefs", Context.MODE_PRIVATE).let { p ->
                    val ed = p.edit().putBoolean(BackupExtras.MIRROR_RESET, true)
                    p.all.keys.filter { it.startsWith("mirror_cursor_") || it.startsWith("mirror_claude_seeded") }.forEach { ed.remove(it) }
                    ed.commit()
                }
                // What was just restored is already in a backup file. Without this the weekly backup ran within the hour and left a
                // file with today's date holding the same (possibly old) data, which then looked like the newest backup to restore.
                context.getSharedPreferences("lyfra_prefs", Context.MODE_PRIVATE).edit().putLong("backup_last", System.currentTimeMillis()).commit()
                // The restored phone is the one the person means to use: it takes the AI connection over.
                context.getSharedPreferences("lyfra_install", Context.MODE_PRIVATE).edit().putBoolean("claim", true).putBoolean("taken", false).commit()
                db.changePassword(key)
                db.close()
                for (suffix in listOf("", "-wal", "-shm")) context.getDatabasePath(NAME + suffix).delete()
                check(pending.renameTo(context.getDatabasePath(NAME))) { "rename failed" }
                val at = java.time.LocalDateTime.now().withSecond(0).withNano(0).toString().replace('T', ' ')
                prefs.edit().putString("result", "Restored from backup at $at" + (if (extras > 0) " (data and settings" else " (data only: this backup has no settings") +
                    (if (files > 0) ", $files photo${if (files == 1) "" else "s"})" else ")")).commit()
            } catch (e: Exception) {
                pending.delete()
                prefs.edit().putString("result", "Restore failed: " + (if (pass == null) "the passphrase wasn't saved, please try again" else "wrong passphrase or not a Lyfra backup")).commit()
                throw e
            } finally {
                store.setSecret("restore_pass", null)
            }
        }
    }
}
