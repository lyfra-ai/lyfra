package app.lyfra.service

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.lyfra.collectors.battery.selfcost.SelfCostTracker
import app.lyfra.collectors.notifications.NotificationRecorder
import app.lyfra.core.data.AppPrefs
import app.lyfra.work.CollectorRunner
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Collector 2: event-driven, no polling. Ongoing, progress, media and group-summary notifications are skipped. */
@AndroidEntryPoint
class LyfraNotificationListener : NotificationListenerService() {
    @Inject lateinit var recorder: NotificationRecorder
    @Inject lateinit var prefs: AppPrefs
    @Inject lateinit var selfCost: SelfCostTracker

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val labels = HashMap<String, String?>()

    @Inject lateinit var db: app.lyfra.core.data.LyfraDatabase
    @Inject lateinit var sync: app.lyfra.sync.RelaySync

    /** What's playing: one open interval per media app; closed on pause/stop/track change. */
    private val playing = HashMap<String, Triple<Long, String?, String?>>()
    private val callbacks = HashMap<String, android.media.session.MediaController.Callback>()
    private val sessionsListener = android.media.session.MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list.orEmpty()) }

    private fun watch(controllers: List<android.media.session.MediaController>) {
        for (c in controllers) {
            val pkg = c.packageName
            if (callbacks.containsKey(pkg)) continue
            val cb = object : android.media.session.MediaController.Callback() {
                override fun onPlaybackStateChanged(state: android.media.session.PlaybackState?) = update(pkg, c)
                override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = update(pkg, c)
                override fun onSessionDestroyed() { close(pkg); callbacks.remove(pkg) }
            }
            c.registerCallback(cb); callbacks[pkg] = cb
            update(pkg, c)
        }
    }

    private fun update(pkg: String, c: android.media.session.MediaController) {
        val isPlaying = c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
        val artist = c.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
        val title = c.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
        val cur = playing[pkg]
        if (cur != null && (!isPlaying || cur.third != title)) close(pkg)
        if (isPlaying && playing[pkg] == null) playing[pkg] = Triple(System.currentTimeMillis(), artist, title)
    }

    private fun close(pkg: String) {
        val (start, artist, title) = playing.remove(pkg) ?: return
        val end = System.currentTimeMillis()
        if (end - start < 30_000L) return
        scope.launch { runCatching { db.signals().upsertMedia(app.lyfra.core.data.entity.MediaSessionEntity(start, end, pkg, artist?.take(80), title?.take(120))) } }
    }

    override fun onListenerConnected() {
        _connected.value = true
        runCatching {
            val msm = getSystemService(android.media.session.MediaSessionManager::class.java)
            val me = android.content.ComponentName(this, LyfraNotificationListener::class.java)
            msm.addOnActiveSessionsChangedListener(sessionsListener, me)
            watch(msm.getActiveSessions(me))
        }
    }
    override fun onListenerDisconnected() {
        _connected.value = false
        playing.keys.toList().forEach { close(it) }
        runCatching { getSystemService(android.media.session.MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessionsListener) }
    }

    override fun onDestroy() {
        _connected.value = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (prefs.collectionPaused || !prefs.collectorEnabled(CollectorRunner.NOTIFICATIONS)) return
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return
        if (n.category in SKIP_CATEGORIES) return
        val ex = n.extras ?: return
        if (ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return
        selfCost.countEvent()
        val pkg = sbn.packageName
        val label = labelFor(pkg)
        val ts = sbn.postTime
        scope.launch {
            try {
                if (recorder.onPosted(pkg, label, title, text, n.category, ts, sbn.key)) selfCost.countRow()
            } catch (e: Exception) {
                Log.w("Lyfra/Notif", "Failed to store notification from $pkg", e)
            }
            // Bills → tasks, food → "what did you eat?", deliveries/trips → widget, keep-in-touch messages (#ideas 1, 2, 5, 6).
            if (recorder.policyFor(pkg) != app.lyfra.collectors.notifications.Policy.OFF)
                runCatching { app.lyfra.notes.NotifActions.onPosted(this@LyfraNotificationListener, db, sync, pkg, label, title, text, ts, sbn.key) }
                    .onFailure { Log.w("Lyfra/Notif", "Notification actions failed for $pkg", it) }
            // Automations may look for words only where the AI may read them anyway: app set to "Title + text" and the text switch on.
            val textOk = recorder.policyFor(pkg) == app.lyfra.collectors.notifications.Policy.FULL && sync.uploadNotificationText
            app.lyfra.automation.Automations.post(this@LyfraNotificationListener,
                app.lyfra.automation.Automations.Event.Notif(pkg, label, title.takeIf { textOk }, text.takeIf { textOk }, textOk))
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        runCatching { app.lyfra.notes.NotifActions.onRemoved(this, sbn.key, reason == REASON_CLICK) }
    }

    private fun labelFor(pkg: String): String? = labels.getOrPut(pkg) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) { null }
    }

    companion object {
        private val SKIP_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM, Notification.CATEGORY_CALL, Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_STOPWATCH,
        )
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected
    }
}
