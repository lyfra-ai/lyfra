package app.lyfra.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import app.lyfra.R
import app.lyfra.sync.RelaySync
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Self-update: from your relay (builds from your own machine) and, in public builds, from the Lyfra GitHub
 * Releases. Downloads the newest build, checks its SHA-256, installs it with Android's PackageInstaller.
 * Android itself refuses any APK not signed with the same key as this app. After the first self-install, Android 12+ usually
 * updates without asking; otherwise you get a one-tap notification.
 */
object Updater {
    private const val TAG = "Lyfra/Update"
    private const val CHANNEL = "updates"
    private val lock = Mutex()

    /** Last install outcome, shown in Settings → App version. */
    fun lastStatus(ctx: Context): String? = ctx.getSharedPreferences("lyfra_update", Context.MODE_PRIVATE).getString("status", null)
    fun setStatus(ctx: Context, s: String) {
        ctx.getSharedPreferences("lyfra_update", Context.MODE_PRIVATE).edit().putString("status", s).apply()
        refreshBanner(ctx)
    }

    /** Home-page banner: a newer build is waiting, or its install failed. Stays until it installs. */
    data class Banner(val versionName: String, val failed: String?, val waitingForTap: Boolean, val busy: Boolean = false)
    val banner = MutableStateFlow<Banner?>(null)
    /** Android's "confirm install" screen from the last session, so the banner can open it directly. */
    @Volatile var confirm: Intent? = null

    fun refreshBanner(ctx: Context) {
        val prefs = ctx.getSharedPreferences("lyfra_update", Context.MODE_PRIVATE)
        val v = prefs.getLong("latest_v", 0)
        if (v <= installedVersion(ctx)) { banner.value = null; confirm = null; return }
        val st = prefs.getString("status", null).orEmpty()
        val mine = st.startsWith("Build $v:")
        banner.value = Banner(
            versionName = prefs.getString("latest_name", null).orEmpty().ifEmpty { "build $v" },
            failed = st.substringAfter("Failed: ", "").takeIf { mine && it.isNotEmpty() },
            waitingForTap = mine && st.contains("Waiting for your tap") && confirm != null,
        )
    }

    fun installedVersion(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    /** The newest build on offer: where to download it and the SHA-256 it must have. */
    private class Latest(val versionCode: Long, val versionName: String, val sha256: String, val download: (File) -> String)

    /** Your own relay's update slot (builds from your machine). */
    private fun fromRelay(base: String, token: String): Latest {
        val j = JSONObject(get("$base/update/latest", token).toString(Charsets.UTF_8))
        return Latest(j.optLong("versionCode", 0), j.optString("versionName"), j.optString("sha256")) { download("$base/update/apk", token, it) }
    }

    /**
     * Public builds: the newest (non-pre-) release of the Lyfra repository on GitHub. Only reads public release
     * files; sends nothing about you. The APK's SHA-256 must match the release's SHA256SUMS.txt, and Android
     * itself refuses it unless it's signed with the same key as this install.
     */
    private fun fromGitHub(repo: String): Latest? {
        val rel = JSONObject(get("https://api.github.com/repos/$repo/releases/latest", null).toString(Charsets.UTF_8))
        val tag = rel.optString("tag_name").removePrefix("v")
        val m = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)$").find(tag) ?: return null
        val (ma, mi, pa) = m.destructured
        val code = ma.toLong() * 1_000_000 + mi.toLong() * 1_000 + pa.toLong() // same rule as the release workflow
        val assets = rel.optJSONArray("assets") ?: return null
        fun asset(name: String) = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == name }
            ?.optString("browser_download_url")?.takeIf { it.startsWith("https://github.com/$repo/releases/download/") }
        val apkName = "lyfra-$tag.apk"
        val apkUrl = asset(apkName) ?: return null
        val sumsUrl = asset("SHA256SUMS.txt") ?: return null
        val sha = get(sumsUrl, null).toString(Charsets.UTF_8).lines()
            .map { it.trim().split(Regex("\\s+\\*?")) }.firstOrNull { it.size == 2 && it[1] == apkName }?.get(0)?.lowercase() ?: return null
        return Latest(code, tag, sha) { download(apkUrl, null, it) }
    }

    /** @return a short status for the UI. */
    suspend fun check(ctx: Context, sync: RelaySync, manual: Boolean = false): String = lock.withLock {
        val base = sync.relayUrl; val token = sync.deviceToken
        val repo = app.lyfra.BuildConfig.UPDATE_REPO
        val candidates = buildList {
            if (base != null && token != null) runCatching { fromRelay(base, token) }.onSuccess { if (it.versionCode > 0) add(it) }
                .onFailure { if (repo.isEmpty()) throw it }
            if (repo.isNotEmpty()) runCatching { fromGitHub(repo) }.onSuccess { if (it != null) add(it) }
                .onFailure { Log.w(TAG, "GitHub release check failed", it); if (isEmpty() && (base == null || token == null)) throw it }
        }
        if (candidates.isEmpty()) return if (repo.isEmpty() && (base == null || token == null)) "Relay not set up" else "No releases found"
        val latest = candidates.maxBy { it.versionCode }
        val v = latest.versionCode
        val mine = installedVersion(ctx)
        ctx.getSharedPreferences("lyfra_update", Context.MODE_PRIVATE).edit()
            .putLong("latest_v", v).putString("latest_name", latest.versionName).apply()
        refreshBanner(ctx)
        if (v <= mine) return "Up to date (${latest.versionName.ifEmpty { "build $mine" }})".also { Log.i(TAG, it) }
        val prefs = ctx.getSharedPreferences("lyfra_update", Context.MODE_PRIVATE)
        val canInstall = ctx.packageManager.canRequestPackageInstalls()
        // Held back only because installs weren't allowed, and now they are: go right away.
        val unblocked = canInstall && prefs.getBoolean("blocked_$v", false)
        // Otherwise don't hammer a build that keeps failing: one try per version per hour unless asked.
        if (!manual && !unblocked && prefs.getLong("tried_$v", 0) > System.currentTimeMillis() - 3_600_000L) return "Update $v pending"
        prefs.edit().putLong("tried_$v", System.currentTimeMillis()).putBoolean("blocked_$v", !canInstall).apply()
        if (!canInstall) {
            // Asked for by hand: open the setting itself (the notification may be switched off). Otherwise a notification.
            val opened = manual && runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (!opened) askToAllowInstalls(ctx)
            return "Allow \"Install unknown apps\" for Lyfra, then check again"
        }
        val apk = File(ctx.cacheDir, "update.apk")
        // Straight to the file, never whole in memory, and never more than MAX_APK.
        val sha = try { latest.download(apk) } catch (e: TooBig) { apk.delete(); setStatus(ctx, "Build $v: Failed: the download is larger than ${MAX_APK / 1_000_000} MB"); return "Download too large; not installed".also { Log.w(TAG, it) } }
            catch (e: Exception) { apk.delete(); throw e }
        if (sha != latest.sha256) { apk.delete(); setStatus(ctx, "Build $v: Failed: download damaged"); return "Download damaged; will retry".also { Log.w(TAG, it) } }
        // Look inside before Android's installer does: it must be this app, and newer than what is installed.
        val info = runCatching { ctx.packageManager.getPackageArchiveInfo(apk.path, 0) }.getOrNull()
        archiveProblem(info?.packageName, info?.longVersionCode ?: 0, ctx.packageName, mine)?.let { why ->
            apk.delete(); setStatus(ctx, "Build $v: Failed: $why"); return "Update not installed: $why".also { Log.w(TAG, it) }
        }
        install(ctx, apk, v)
        "Installing update ${latest.versionName}…".also { Log.i(TAG, it) }
    }

    /** No Lyfra build is anywhere near this; a "download" that keeps going is stopped here. */
    const val MAX_APK = 100_000_000L
    /** Release details and checksum lists are a few kB. */
    private const val MAX_TEXT = 2_000_000L
    class TooBig : java.io.IOException("download too large")

    /** Copies [input] to [out], at most [max] bytes ([TooBig] beyond that). @return the SHA-256 of what was copied, in hex. */
    fun copyCapped(input: java.io.InputStream, out: java.io.OutputStream, max: Long): String {
        val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(64 * 1024); var total = 0L
        while (true) {
            val n = input.read(buf); if (n < 0) break
            total += n; if (total > max) throw TooBig()
            out.write(buf, 0, n); md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** @return null when a downloaded file is this app and newer than the installed build, else why it won't be installed. */
    fun archiveProblem(pkg: String?, versionCode: Long, ownPkg: String, installed: Long): String? = when {
        pkg == null -> "the download is not an app file"
        pkg != ownPkg -> "the download is a different app"
        versionCode <= installed -> "the download is not newer than this version"
        else -> null
    }

    private fun <T> open(url: String, token: String?, use: (java.io.InputStream) -> T): T {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 60_000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            else setRequestProperty("Accept", if (url.contains("api.github.com")) "application/vnd.github+json" else "application/octet-stream")
        }
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.use(use)
        } finally { c.disconnect() }
    }

    private fun get(url: String, token: String?): ByteArray = open(url, token) { input -> java.io.ByteArrayOutputStream().also { copyCapped(input, it, MAX_TEXT) }.toByteArray() }

    /** Streams [url] into [to]. @return its SHA-256. */
    private fun download(url: String, token: String?, to: File): String = open(url, token) { input -> to.outputStream().use { copyCapped(input, it, MAX_APK) } }

    private fun install(ctx: Context, apk: File, version: Long) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            // Android 14+: become this app's update owner, so later updates can install without a tap.
            if (Build.VERSION.SDK_INT >= 34) setRequestUpdateOwnership(true)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("lyfra.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val status = PendingIntent.getBroadcast(
                ctx, 9100, Intent(ctx, UpdateStatusReceiver::class.java).putExtra("version", version),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            s.commit(status.intentSender)
        }
    }

    private fun channel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "New Lyfra versions from your own build machine" },
    )

    fun notify(ctx: Context, title: String, text: String, intent: Intent?) {
        channel(ctx)
        val pi = intent?.let { PendingIntent.getActivity(ctx, 9101, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        ctx.getSystemService(NotificationManager::class.java).notify(9102, NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lens).setContentTitle(title).setContentText(text)
            .setGroup("lyfra.updates").setAutoCancel(true).apply { pi?.let { setContentIntent(it) } }.build())
    }

    private fun askToAllowInstalls(ctx: Context) = notify(ctx, "Allow Lyfra updates", "Tap, then allow \"Install unknown apps\" so Lyfra can update itself.",
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
}

/** Result of an install session: ask for a tap if Android wants confirmation. */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val v = intent.getLongExtra("version", 0)
        val status = when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                Updater.confirm = confirm
                Updater.notify(ctx, "Lyfra update ready", "Tap to install the new version.", confirm)
                "Waiting for your tap (see notifications)"
            }
            PackageInstaller.STATUS_SUCCESS -> "Updated"
            else -> {
                // Tell the user why, instead of failing silently.
                val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown reason"
                Log.w("Lyfra/Update", "Install failed: $why")
                Updater.notify(ctx, "Lyfra update failed", why.take(150), null)
                "Failed: ${why.take(120)}"
            }
        }
        Updater.setStatus(ctx, "Build $v: $status")
    }
}
