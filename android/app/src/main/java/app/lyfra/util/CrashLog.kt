package app.lyfra.util

import android.content.Context

/**
 * Keeps the last crash (or a screen error the app caught) so it can be reported over the live link and fixed
 * without a cable. Stores only the exception type and Lyfra's own code locations: no messages, which
 * could contain personal data.
 */
object CrashLog {
    private const val PREFS = "lyfra_crash"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record(app, "crash", e, commit = true) }
            previous?.uncaughtException(t, e)
        }
    }

    /** A short, data-free description: "IllegalStateException at MoneyScreen.kt:274 < Charts.kt:302". */
    fun describe(e: Throwable): String {
        val root = generateSequence(e) { it.cause }.last()
        val all = (root.stackTrace.asSequence() + e.stackTrace.asSequence())
        // Release builds rename classes, so also match by source file name (kept by the R8 rules), then fall back to the top frames.
        val ours = all.filter { it.className.startsWith("app.lyfra") || ownFile(it.fileName) }
        val frames = (ours.ifEmpty { all.take(4) }).map { "${it.fileName}:${it.lineNumber}" }.distinct().take(4).toList()
        return root.javaClass.simpleName + (if (frames.isEmpty()) "" else " at " + frames.joinToString(" < "))
    }

    private val libraryFiles = Regex("^(Lazy|Compose|Composer|Recomposer|Snapshot|Layout|Android|Choreographer|Handler|Looper|Activity|Zygote|Method|View|Thread).*")
    private fun ownFile(f: String?) = f != null && f.endsWith(".kt") && !libraryFiles.matches(f)

    fun record(ctx: Context, kind: String, e: Throwable, commit: Boolean = false) {
        val line = "$kind ${java.time.LocalDateTime.now(app.lyfra.core.model.LyfraTime.ZONE).toString().take(16)} ${describe(e)}"
        val ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", line)
        if (kind == "crash") ed.putString("pending", line)
        if (commit) ed.commit() else ed.apply()
    }

    fun last(ctx: Context): String? = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last", null)

    // ---------- Crash reports, opt-in ----------
    // A crash is kept on the phone. Next time the app opens it asks before sending (unless set to always or
    // never in Settings). What's sent is exactly the line shown: exception type and Lyfra's own code
    // locations, plus app version and phone model. Nothing is sent without a yes.

    enum class Mode(val label: String) { ASK("Ask each time"), ALWAYS("Always send"), NEVER("Never send") }

    fun mode(ctx: Context): Mode = runCatching { Mode.valueOf(prefs(ctx).getString("mode", null) ?: "ASK") }.getOrDefault(Mode.ASK)
    fun setMode(ctx: Context, m: Mode) { prefs(ctx).edit().putString("mode", m.name).apply(); if (m == Mode.NEVER) clearPending(ctx) }

    /** The crash waiting for a decision, if any. */
    fun pending(ctx: Context): String? = prefs(ctx).getString("pending", null)
    fun clearPending(ctx: Context) = prefs(ctx).edit().remove("pending").apply()

    /** Sends the pending crash through the feedback relay; it stays pending if sending fails. */
    suspend fun sendPending(ctx: Context): Boolean {
        val line = pending(ctx) ?: return false
        val ok = runCatching { dagger.hilt.android.EntryPointAccessors.fromApplication(ctx.applicationContext, RelayEntryPoint::class.java).relay().sendFeedback("crash", "Crash: $line", null) }.isSuccess
        if (ok) clearPending(ctx)
        return ok
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface RelayEntryPoint { fun relay(): app.lyfra.sync.RelaySync; fun live(): app.lyfra.sync.LiveLink }
