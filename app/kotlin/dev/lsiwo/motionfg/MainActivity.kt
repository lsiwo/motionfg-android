package dev.lsiwo.motionfg

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.LocaleList
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

private const val PROJECT_URL = "https://github.com/lsiwo/motionfg-android/tree/main"

internal const val GENERATION_OFF = 0
internal const val GENERATION_ADAPTIVE = 1
internal const val GENERATION_FIXED = 2
private const val LAST_FIXED_FACTOR = "launcher_last_fixed_factor"
private const val LAUNCH_PENDING = "launcher_pending"

internal data class MainScreenState(
    val factor: Int = 2,
    val profile: Int = CaptureProfile.NATIVE_ID,
    val fps: Int = 0,
    val targetFps: Int = RenderSettings.DEFAULT_TARGET_FPS,
    val hdr: Int = RenderSettings.SDR,
    val sdrWhite: Int = RenderSettings.DEFAULT_WHITE,
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
    val generationMode: Int = GENERATION_ADAPTIVE,
    val spatialRequested: Boolean = false,
    val spatialPreset: Int = CaptureService.SPATIAL_BALANCED,
    val lowLatency: Boolean = true,
    val vsync: Boolean = false,
    val experimentalEngine: Boolean = false,
    val counter: Boolean = true,
    val running: Boolean = false,
    val overlayReady: Boolean = false,
    val displayLimit: Int = 60,
    val goalText: String = "",
    val goalNote: String = "",
    val syncLabel: String = "",
    val canvasLabel: String = "",
    val overlayMessage: String = "",
    val launchLabel: String = "",
    val launchPending: Boolean = false,
    val lastStatus: String = "",
    val language: String = "",
    val themeMode: Int = 0,
    val captureScope: Int = CaptureScope.USER_CHOICE,
    val captureScopeSelectable: Boolean = false,
    val captureNote: String = ""
)

class MainActivity : ComponentActivity() {
    private lateinit var prefs: android.content.SharedPreferences
    private var uiState by mutableStateOf(MainScreenState())
    private var launchPending = false
    private lateinit var captureLauncher: ActivityResultLauncher<Intent>
    private lateinit var notificationLauncher: ActivityResultLauncher<String>
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("settings", MODE_PRIVATE)
        launchPending = savedInstanceState?.getBoolean(LAUNCH_PENDING) ?: false

        captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            launchPending = false
            val data = result.data
            if (result.resultCode != RESULT_OK || data == null) {
                refreshUi()
                return@registerForActivityResult
            }
            try {
                val captureScope = CaptureScope.resolve(
                    prefs.getInt(CaptureScope.PREFERENCE, CaptureScope.defaultFor(Build.VERSION.SDK_INT)),
                    Build.VERSION.SDK_INT
                )
                val session = Intent(this, CaptureService::class.java)
                    .putExtra(CaptureService.CONSENT, data)
                    .putExtra(CaptureService.CAPTURE_SCOPE, captureScope)
                    .putExtra(
                        CaptureService.SPATIAL_RECONSTRUCTION,
                        prefs.getBoolean(CaptureService.SPATIAL_RECONSTRUCTION, false)
                    )
                session.putExtra(CaptureService.SPATIAL_PRESET, readSpatialPreset())
                startForegroundService(RenderSettings.read(prefs).put(session))
                moveTaskToBack(true)
            } catch (error: RuntimeException) {
                Toast.makeText(this, R.string.capture_failed_to_start_select_the_game_again, Toast.LENGTH_LONG).show()
            }
            refreshUi()
        }
        notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Notification permission is optional for MediaProjection. Preserve the prior
            // UX: continue to the system's single-app capture consent either way.
            askForGame()
        }

        refreshUi()
        setContent {
            MotionFgTheme(uiState.themeMode) {
                MainScreen(
                    state = uiState,
                    onIntSetting = ::saveIntSetting,
                    onBooleanSetting = ::saveBooleanSetting,
                    onGenerationMode = ::saveGenerationMode,
                    onCaptureAction = ::launchOrStop,
                    onOpenDemo = {
                        stopService(Intent(this, CaptureService::class.java))
                        startActivity(Intent(this, DemoActivity::class.java))
                    },
                    onOpenVideo = {
                        startActivity(Intent(this, VideoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    },
                    onLanguage = ::applyLanguage,
                    onOpenProject = ::openProject,
                    onCanvas = ::saveCanvas
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(LAUNCH_PENDING, launchPending)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        if (!::prefs.isInitialized) return
        val settings = RenderSettings.read(prefs)
        val running = CaptureService.running
        val overlayReady = MotionOverlay.getActive() != null
        val displayLimit = DemoActivity.rateLimit(display).toInt().coerceAtLeast(15)
        val goalText: String
        val goalNote: String
        val syncLabel: String
        if (settings.adaptive) {
            goalText = "${settings.targetFps} FPS"
            syncLabel = getString(R.string.adaptive_generation)
            goalNote = getString(R.string.adaptive_generation_note) +
                getString(R.string.display_limit_note) + displayLimit + getString(R.string.hz)
        } else {
            val target = if (settings.fps == 0) 0 else settings.fps * settings.factor
            goalText = when {
                settings.fps == 0 && settings.factor == 1 -> getString(R.string.original_fps)
                settings.fps == 0 -> getString(R.string.up_to_suffix) + settings.factor + " FPS"
                else -> "${settings.fps} → $target FPS"
            }
            syncLabel = getString(R.string.fixed_multiplier)
            goalNote = getString(R.string.fixed_output_note)
        }
        val captureScope = CaptureScope.resolve(
            prefs.getInt(CaptureScope.PREFERENCE, CaptureScope.defaultFor(Build.VERSION.SDK_INT)),
            Build.VERSION.SDK_INT
        )
        val overlayMessage = when {
            running -> getString(R.string.capture_is_active_tap_fg_in_game_for_quick_settings)
            overlayReady && Build.VERSION.SDK_INT >= 37 -> getString(R.string.capture_app_only_note)
            overlayReady && Build.VERSION.SDK_INT < 34 -> getString(R.string.android_13_screen_capture_note)
            overlayReady -> getString(R.string.in_android_s_prompt_select_a_single_app_and_choose_the_game)
            else -> getString(R.string.enable_motion_fg_in_accessibility_to_display_processed_frames_ove)
        }
        val language = if (Build.VERSION.SDK_INT >= 33) {
            val locales = Api33.getApplicationLocales(this)
            if (locales.isEmpty) "" else locales[0]?.language.orEmpty()
        } else {
            prefs.getString(AppLocale.LANGUAGE, "").orEmpty()
        }
        uiState = MainScreenState(
            factor = settings.factor,
            profile = settings.profileId(),
            fps = settings.fps,
            targetFps = settings.targetFps,
            hdr = settings.hdr,
            sdrWhite = settings.sdrWhite,
            canvasWidth = settings.canvasWidth,
            canvasHeight = settings.canvasHeight,
            generationMode = when {
                settings.adaptive -> GENERATION_ADAPTIVE
                settings.factor > 1 -> GENERATION_FIXED
                else -> GENERATION_OFF
            },
            spatialRequested = prefs.getBoolean(CaptureService.SPATIAL_RECONSTRUCTION, false),
            spatialPreset = readSpatialPreset(),
            lowLatency = settings.lowLatency,
            vsync = settings.vsync,
            experimentalEngine = settings.experimentalEngine,
            counter = settings.counter,
            running = running,
            overlayReady = overlayReady,
            displayLimit = displayLimit,
            goalText = goalText,
            goalNote = goalNote + "\n" + getString(R.string.capture) +
                if (settings.canvasWidth > 0) {
                    "${settings.canvasWidth} × ${settings.canvasHeight}"
                } else {
                    settings.profile.percent.toString() + getString(R.string.of_app_size)
                },
            syncLabel = syncLabel,
            canvasLabel = if (settings.canvasWidth > 0) {
                getString(R.string.canvas) + "${settings.canvasWidth} × ${settings.canvasHeight}"
            } else {
                getString(R.string.canvas_use_profile)
            },
            overlayMessage = overlayMessage,
            launchLabel = if (running) getString(R.string.stop_processing)
                else if (overlayReady) getString(R.string.launch_game_with_motionfg) else getString(R.string.enable_overlay),
            launchPending = launchPending,
            lastStatus = getSharedPreferences("session", MODE_PRIVATE).getString("status", "").orEmpty(),
            language = language,
            themeMode = prefs.getInt("theme_mode", 0).coerceIn(0, 1),
            captureScope = captureScope,
            captureScopeSelectable = false,
            captureNote = when {
                Build.VERSION.SDK_INT >= 37 -> getString(R.string.capture_app_only_note)
                Build.VERSION.SDK_INT >= 34 -> getString(R.string.capture_android_picker_note)
                else -> getString(R.string.android_13_screen_capture_note)
            }
        )
    }

    private fun readSpatialPreset(): Int =
        prefs.getInt(CaptureService.SPATIAL_PRESET, CaptureService.SPATIAL_BALANCED)
            .coerceIn(CaptureService.SPATIAL_PERFORMANCE, CaptureService.SPATIAL_QUALITY)

    private fun saveIntSetting(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
        // Appearance is UI-only: changing a theme must never restart or reconfigure
        // the live capture/renderer pipeline.
        if (key == "theme_mode") MotionOverlay.getActive()?.refreshTheme()
        else if (key != CaptureService.SPATIAL_PRESET) notifyRunningService()
        refreshUi()
    }

    private fun saveGenerationMode(mode: Int) {
        val settings = RenderSettings.read(prefs)
        val edit = prefs.edit()
        if (settings.factor > 1) edit.putInt(LAST_FIXED_FACTOR, settings.factor)
        when (mode) {
            GENERATION_OFF -> edit.putBoolean(RenderSettings.ADAPTIVE, false).putInt(RenderSettings.FACTOR, 1)
            GENERATION_ADAPTIVE -> edit.putBoolean(RenderSettings.ADAPTIVE, true)
            GENERATION_FIXED -> {
                val factor = if (settings.factor > 1) settings.factor
                    else prefs.getInt(LAST_FIXED_FACTOR, 2).coerceIn(2, RenderSettings.MAX_FACTOR)
                edit.putBoolean(RenderSettings.ADAPTIVE, false).putInt(RenderSettings.FACTOR, factor)
            }
            else -> return
        }
        edit.apply()
        notifyRunningService()
        refreshUi()
    }

    private fun saveBooleanSetting(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        if (key == CaptureService.COUNTER && CaptureService.running) {
            try {
                startService(
                    Intent(this, CaptureService::class.java)
                        .setAction(CaptureService.COUNTER_CHANGED)
                        .putExtra(CaptureService.COUNTER, value)
                )
            } catch (_: RuntimeException) { }
        } else if (key != CaptureService.SPATIAL_RECONSTRUCTION) {
            notifyRunningService()
        }
        refreshUi()
    }

    private fun saveCanvas(width: Int, height: Int) {
        prefs.edit()
            .putInt(RenderSettings.CANVAS_WIDTH, width)
            .putInt(RenderSettings.CANVAS_HEIGHT, height)
            .apply()
        notifyRunningService()
        refreshUi()
    }

    private fun notifyRunningService() {
        if (!CaptureService.running) return
        try {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.SETTINGS_CHANGED))
        } catch (_: RuntimeException) {
            // The current foreground session remains usable; stored values apply next launch.
        }
    }

    private fun launchOrStop() {
        if (launchPending) return
        if (CaptureService.running) {
            stopService(Intent(this, CaptureService::class.java))
            mainHandler.postDelayed(::refreshUi, 180L)
            return
        }
        if (MotionOverlay.getActive() == null) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        launchPending = true
        refreshUi()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("asked_notifications", false)
        ) {
            prefs.edit().putBoolean("asked_notifications", true).apply()
            try {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: RuntimeException) {
                askForGame()
            }
        } else {
            askForGame()
        }
    }

    private fun askForGame() {
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val intent = when {
                Build.VERSION.SDK_INT >= 37 -> Api37.createCaptureIntent(manager)
                Build.VERSION.SDK_INT >= 34 -> Api34.createCaptureIntent(manager)
                else -> manager.createScreenCaptureIntent()
            }
            captureLauncher.launch(intent)
        } catch (error: RuntimeException) {
            launchPending = false
            refreshUi()
            Toast.makeText(this, R.string.capture_failed_to_start_select_the_game_again, Toast.LENGTH_LONG).show()
        }
    }

    private fun applyLanguage(tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            Api33.setApplicationLocales(this, LocaleList.forLanguageTags(tag))
        } else {
            AppLocale.setLanguage(this, tag)
            recreate()
        }
    }

    private fun openProject() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PROJECT_URL)))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app_can_open_this_link, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private object Api33 {
        fun getApplicationLocales(activity: MainActivity): LocaleList =
            activity.getSystemService(android.app.LocaleManager::class.java).applicationLocales

        fun setApplicationLocales(activity: MainActivity, locales: LocaleList) {
            activity.getSystemService(android.app.LocaleManager::class.java).applicationLocales = locales
        }
    }

    @androidx.annotation.RequiresApi(34)
    private object Api34 {
        fun createCaptureIntent(manager: MediaProjectionManager): Intent {
            // App-window capture excludes Motion FG's own presentation overlay.
            return manager.createScreenCaptureIntent(
                android.media.projection.MediaProjectionConfig.createConfigForUserChoice()
            )
        }
    }

    @androidx.annotation.RequiresApi(37)
    private object Api37 {
        fun createCaptureIntent(manager: MediaProjectionManager): Intent {
            // Android 17 exposes a public source filter. Do not offer whole-display
            // capture here: it includes our fullscreen output surface and feeds the
            // processed result back into the capture input.
            val appSource = android.media.projection.MediaProjectionConfig.PROJECTION_SOURCE_APP
            val config = android.media.projection.MediaProjectionConfig.Builder()
                .setSourceEnabled(
                    android.media.projection.MediaProjectionConfig.PROJECTION_SOURCE_DISPLAY, false
                )
                .setSourceEnabled(appSource, true)
                .setSourceEnabled(
                    android.media.projection.MediaProjectionConfig.PROJECTION_SOURCE_APP_CONTENT, false
                )
                .setInitiallySelectedSource(appSource)
                .build()
            return manager.createScreenCaptureIntent(config)
        }
    }
}
