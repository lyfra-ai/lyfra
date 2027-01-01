package app.lyfra.util

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import app.lyfra.collectors.health.HealthCollector
import app.lyfra.work.WorkScheduler

/** Returns a function that opens the Health Connect permission sheet, then syncs on grant. */
@Composable
fun rememberHealthConnectRequest(onResult: (Set<String>) -> Unit = {}): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.isNotEmpty()) WorkScheduler.syncNow(ctx)
        onResult(granted)
    }
    return {
        if (HealthCollector.isAvailable(ctx)) launcher.launch(HealthCollector.PERMISSIONS) else openHealthConnect(ctx)
    }
}

/** Opens Health Connect settings (where Fitbit sync is turned on) or its Play Store page. */
fun openHealthConnect(ctx: Context) {
    val i = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
    if (!Permissions.launch(ctx, i)) {
        Permissions.launch(ctx, Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=com.google.android.apps.healthdata")))
    }
}

/** Live Health Connect reads used by rules (e.g. steps in the last 2 hours). */
object HealthReads {
    suspend fun steps(ctx: Context, from: Long, to: Long): Long? = try {
        if (!HealthCollector.isAvailable(ctx)) null
        else HealthConnectClient.getOrCreate(ctx).aggregate(
            androidx.health.connect.client.request.AggregateRequest(
                setOf(androidx.health.connect.client.records.StepsRecord.COUNT_TOTAL),
                androidx.health.connect.client.time.TimeRangeFilter.between(java.time.Instant.ofEpochMilli(from), java.time.Instant.ofEpochMilli(to)),
            ),
        )[androidx.health.connect.client.records.StepsRecord.COUNT_TOTAL]
    } catch (e: Exception) { null }
}
