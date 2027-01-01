package app.lyfra.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.lyfra.R
import app.lyfra.ui.MainActivity

object Notifications {
    const val CHANNEL_STATUS = "status"
    const val CHANNEL_ALERTS = "alerts"
    const val ID_STATUS = 1

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Collector status", NotificationManager.IMPORTANCE_MIN).apply {
                description = "The always-on Lyfra notification. Required so Android keeps the collectors alive."
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "In-app alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Lyfra warnings, e.g. when it uses more battery than its budget."
            },
        )
    }

    fun status(context: Context, text: String) = NotificationCompat.Builder(context, CHANNEL_STATUS)
        .setSmallIcon(R.drawable.ic_stat_lens)
        .setContentTitle("Your day so far")
        .setContentText(text)
        .setOngoing(true)
        // Its own group: Android then bundles nudges/reminders/Claude's messages among themselves, never under
        // this always-on notification. (Giving each of those its own group too makes Android 16 aggregate everything.)
        .setGroup("lyfra.status")
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(
            PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .build()
}
