package app.lyfra.di

import android.content.Context
import app.lyfra.collectors.battery.BatteryHealthReader
import app.lyfra.collectors.battery.BatteryReader
import app.lyfra.collectors.battery.DeviceStateReader
import app.lyfra.collectors.battery.forecast.ForecastEngine
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.core.data.AppPrefs
import app.lyfra.core.data.BatteryRepository
import app.lyfra.core.data.LyfraDatabase
import app.lyfra.core.data.SelfCostRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Library modules stay DI-free; everything is wired here. */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun database(@ApplicationContext c: Context): LyfraDatabase = LyfraDatabase.open(c)

    @Provides @Singleton
    fun prefs(@ApplicationContext c: Context) = AppPrefs(c)

    @Provides @Singleton
    fun batteryRepository(db: LyfraDatabase) = BatteryRepository(db)

    @Provides @Singleton
    fun selfCostRepository(db: LyfraDatabase) = SelfCostRepository(db)

    @Provides @Singleton
    fun batteryReader(@ApplicationContext c: Context) = BatteryReader(c)

    @Provides @Singleton
    fun deviceStateReader(@ApplicationContext c: Context) = DeviceStateReader(c)

    @Provides @Singleton
    fun batteryHealthReader(@ApplicationContext c: Context, r: BatteryReader) = BatteryHealthReader(c, r)

    @Provides @Singleton
    fun selfCostTracker(@ApplicationContext c: Context, repo: SelfCostRepository, prefs: AppPrefs) =
        SelfCostTracker(c, repo, prefs)

    @Provides @Singleton
    fun forecastEngine(repo: BatteryRepository) = ForecastEngine(repo)

    @Provides @Singleton
    fun txnRecorder(
        db: LyfraDatabase, engine: dagger.Lazy<app.lyfra.rules.RulesEngine>, prefs: AppPrefs,
        relay: dagger.Lazy<app.lyfra.sync.RelaySync>, @ApplicationContext c: Context,
    ) =
        app.lyfra.collectors.sms.TxnRecorder(db).apply {
            ownerName = { prefs.ownerName }
            // New live transactions trigger the money rules (big transaction, spend pace).
            onLiveTxn = { t ->
                engine.get().run(app.lyfra.rules.Trigger.TXN, t)
                runCatching { app.lyfra.nudge.DoubleCharge.check(c, db, t) }
                relay.get().requestMirrorRefresh() // so Claude sees a new spend within a minute
            }
        }

    @Provides @Singleton
    fun locationCollector(@ApplicationContext c: Context, db: LyfraDatabase) =
        app.lyfra.collectors.location.LocationCollector(c, db)

    @Provides @Singleton
    fun lifeData(
        db: LyfraDatabase, @ApplicationContext c: Context, device: DeviceStateReader,
    ): app.lyfra.insights.LifeData = app.lyfra.insights.DbLifeData(
        db,
        steps = { from, to -> app.lyfra.util.HealthReads.steps(c, from, to) },
        fg = { device.foregroundPackage() },
        commutesFn = { app.lyfra.util.Whereabouts.commutes(db) },
        whereNowFn = { app.lyfra.util.Whereabouts.now(db) },
    )

    @Provides @Singleton
    fun rulesEngine(db: LyfraDatabase, data: app.lyfra.insights.LifeData, @ApplicationContext c: Context, prefs: AppPrefs) =
        app.lyfra.rules.RulesEngine(db, data, app.lyfra.nudge.NudgeNotifier(c), prefs.raw)

    @Provides @Singleton
    fun smsCollector(@ApplicationContext c: Context, r: app.lyfra.collectors.sms.TxnRecorder) =
        app.lyfra.collectors.sms.SmsCollector(c, r)

    @Provides @Singleton
    fun notificationRecorder(db: LyfraDatabase, r: app.lyfra.collectors.sms.TxnRecorder, prefs: AppPrefs) =
        app.lyfra.collectors.notifications.NotificationRecorder(db, r, prefs.raw)

    @Provides @Singleton
    fun usageCollector(@ApplicationContext c: Context, db: LyfraDatabase) =
        app.lyfra.collectors.usage.UsageCollector(c, db)

    @Provides @Singleton
    fun calendarCollector(@ApplicationContext c: Context, db: LyfraDatabase) =
        app.lyfra.collectors.calendar.CalendarCollector(c, db)

    @Provides @Singleton
    fun callLogCollector(@ApplicationContext c: Context, db: LyfraDatabase) =
        app.lyfra.collectors.calendar.CallLogCollector(c, db)

    @Provides @Singleton
    fun healthCollector(@ApplicationContext c: Context, db: LyfraDatabase) =
        app.lyfra.collectors.health.HealthCollector(c, db)
}
