package app.lyfra.winddown

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.WindowManager
import app.lyfra.ui.theme.LyfraTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The wind-down pause drawn as a full-screen overlay window on top of the chosen app (call on the main thread). */
object WindDownOverlay {
    private var current: ComposeView? = null

    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        fun start() { saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
        fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    fun show(ctx: Context, pkg: String, mode: String) {
        val app = ctx.applicationContext
        val wm = app.getSystemService(WindowManager::class.java)
        dismiss(app)
        val cfg = WindDown.config(app)
        val appName = runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("this app")
        val usedMin = WindDown.usedTodayMin(app, setOf(pkg))
        val sleepLine = mutableStateOf<String?>(null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch { sleepLine.value = runCatching { WindDown.sleepIfNow(app) }.getOrNull() }
        val owner = Owner().also { it.start() }
        val view = ComposeView(app)
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        fun close() { scope.cancel(); owner.stop(); runCatching { wm.removeView(view) }; if (current === view) current = null }
        view.setContent {
            LyfraTheme {
                Screen(mode, appName, usedMin, cfg, sleepLine.value,
                    onContinue = { why ->
                        why?.let { WindDown.countWhy(app, it) }
                        WindDown.allowUntil(app, pkg, System.currentTimeMillis() + (if (mode == "overlay") 5 else 10) * 60_000L)
                        close()
                    },
                    onClose = {
                        WindDown.allowUntil(app, pkg, 0)
                        app.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        close()
                    })
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        wm.addView(view, lp)
        current = view
    }

    fun dismiss(ctx: Context) {
        val v = current ?: return
        runCatching { ctx.applicationContext.getSystemService(WindowManager::class.java).removeView(v) }
        current = null
    }
}
