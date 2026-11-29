package dev.lsiwo.motionfg

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.PerformanceHintManager
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class DemoScreenState(
    val factor: Int = 2,
    val targetFps: Int = RenderSettings.DEFAULT_TARGET_FPS,
    val adaptive: Boolean = true,
    val meter: String = "— / — FPS",
    val color: String = ""
)

class DemoActivity : ComponentActivity() {
    private var engine: MotionEngine? = null
    private var surfaceView: SurfaceView? = null
    private var surfaceCallback: SurfaceHolder.Callback? = null
    private var state by mutableStateOf(DemoScreenState())
    private lateinit var prefs: android.content.SharedPreferences

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val settings = RenderSettings.read(prefs)
        state = DemoScreenState(
            factor = settings.factor,
            targetFps = settings.targetFps,
            adaptive = settings.adaptive
        )
        window.setDecorFitsSystemWindows(false)
        if (settings.hdr == RenderSettings.HDR10) {
            window.setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_HDR)
        }
        applyImmersiveMode()
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        engine = MotionEngine(
            assets,
            settings,
            true,
            ColorSignal.displayHdr10(display),
            object : MotionEngine.Listener {
                override fun failed(message: String) = updateOnUi { state = state.copy(meter = message) }
                override fun rates(game: Int, output: Int) = updateOnUi { state = state.copy(meter = RenderSettings.meter(game, output)) }
                override fun colorMode(mode: Int) = updateOnUi { state = state.copy(color = ColorSignal.outputLabel(mode)) }
            },
            getSystemService(PerformanceHintManager::class.java),
            getSystemService(android.app.ActivityManager::class.java)?.memoryClass ?: 128,
            getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice ?: false
        )
        // The demo must not render while the Activity is being created off-screen.
        // onResume() explicitly re-enables the pipeline after the window is visible.
        engine?.setSuspended(true)
        val bounds = windowManager.maximumWindowMetrics.bounds
        engine?.setSourceSize(bounds.width(), bounds.height(), null)

        setContent {
            MotionFgTheme {
                DemoScreen(
                    surfaceFactory = { context -> SurfaceView(context) },
                    onSurfaceCreated = ::attachSurface,
                    onSurfaceDestroyed = ::detachSurface,
                    state = state,
                    onBack = { finish() },
                    onAdaptive = ::setAdaptive,
                    onTarget = ::setTarget,
                    onFactor = ::setFactor
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        restoreSurfaceIfAvailable()
        // Resume only after the current Surface has been reattached (if it survived
        // the background transition). SurfaceHolder callbacks handle recreation.
        engine?.setSuspended(false)
    }

    override fun onPause() {
        // Immediately gate new frame submissions on the UI thread. EGL detachment
        // itself stays serialized on MotionEngine's GPU HandlerThread.
        engine?.setSuspended(true)
        engine?.detachOutput()
        super.onPause()
    }

    private fun restoreSurfaceIfAvailable() {
        val view = surfaceView ?: return
        val surface = view.holder.surface
        if (!surface.isValid) return
        val currentDisplay = view.display
        val refreshRate = currentDisplay?.refreshRate ?: 60f
        engine?.setOutput(surface, refreshRate, rateLimit(currentDisplay))
        val width = view.width
        val height = view.height
        if (width > 0 && height > 0) {
            engine?.resizeOutput(surface, width, height, currentDisplay?.refreshRate ?: 0f)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveMode()
    }

    private fun applyImmersiveMode() {
        val controller = window.insetsController ?: return
        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsets.Type.systemBars())
    }

    private fun updateOnUi(action: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) action()
        }
    }

    private fun attachSurface(view: SurfaceView) {
        if (surfaceView === view && surfaceCallback != null) return
        detachSurface(surfaceView)
        surfaceView = view
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                val display = view.display
                engine?.setOutput(
                    holder.surface,
                    display?.refreshRate ?: 60f,
                    rateLimit(display)
                )
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                val display = view.display
                engine?.resizeOutput(holder.surface, width, height, display?.refreshRate ?: 0f)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                engine?.detachOutput()
            }
        }
        surfaceCallback = callback
        view.holder.addCallback(callback)
        if (view.holder.surface.isValid) {
            val display = view.display
            engine?.setOutput(view.holder.surface, display?.refreshRate ?: 60f, rateLimit(display))
        }
    }

    private fun detachSurface(view: SurfaceView?) {
        if (view == null) return
        surfaceCallback?.let(view.holder::removeCallback)
        if (surfaceView === view) {
            surfaceView = null
            surfaceCallback = null
        }
        engine?.detachOutput()
    }

    private fun setAdaptive(enabled: Boolean) {
        prefs.edit().putBoolean(RenderSettings.ADAPTIVE, enabled).apply()
        state = state.copy(adaptive = enabled)
        engine?.setDemoOutputMode(enabled, state.targetFps)
    }

    private fun setTarget(value: Int) {
        prefs.edit().putInt(RenderSettings.TARGET_FPS, value).apply()
        state = state.copy(targetFps = value)
        engine?.setDemoOutputMode(state.adaptive, value)
    }

    private fun setFactor(value: Int) {
        prefs.edit().putInt(RenderSettings.FACTOR, value).apply()
        state = state.copy(factor = value)
        engine?.setDemoSettings(value)
    }

    override fun onDestroy() {
        detachSurface(surfaceView)
        engine?.close()
        engine = null
        super.onDestroy()
    }

    companion object {
        @JvmStatic
        fun rateLimit(display: Display?): Float {
            if (display == null) return 60f
            var rate = display.refreshRate
            display.supportedModes.forEach { mode -> rate = maxOf(rate, mode.refreshRate) }
            return rate
        }
    }
}
