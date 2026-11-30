package dev.lsiwo.motionfg

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Bundle
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class VideoScreenState(
    val inputUri: String? = null,
    val inputName: String? = null,
    val factor: Int = 2,
    val profile: Int = CaptureProfile.NATIVE_ID,
    val size: Int = 0,
    val color: Int = VideoExport.AUTO_COLOR,
    val audio: Boolean = true,
    val running: Boolean = false,
    val progress: Int = -1,
    val status: String = ""
) {
    val hasInput: Boolean get() = !inputUri.isNullOrBlank()
}

class VideoExportViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("video", Context.MODE_PRIVATE)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)
    private val exportLock = Any()

    @Volatile private var cleared = false
    // Once the completed file has been closed and committed, a late cancel must not
    // turn a successful export into a deletion request.
    private var exportFinalized = false

    internal var uiState by mutableStateOf(loadState())
        private set

    private fun loadState(): VideoScreenState {
        val interrupted = prefs.getBoolean(PREF_EXPORT_IN_PROGRESS, false)
        if (interrupted) {
            // The SAF destination is recorded before the worker starts writing. If
            // Android kills the process mid-copy, retry removal on the next launch.
            var outputRemoved = true
            prefs.getString(PREF_EXPORT_OUTPUT_URI, null)?.let { rawUri ->
                outputRemoved = try {
                    deleteIncompleteOutput(Uri.parse(rawUri))
                } catch (error: RuntimeException) {
                    Log.w("MotionFG", "Could not remove interrupted SAF export", error)
                    false
                }
            }
            // Remove only app-owned temporary MP4 files. Never sweep unrelated cache files.
            getApplication<Application>().cacheDir.listFiles { file ->
                file.isFile && file.name.startsWith("motionfg-") && file.name.endsWith(".mp4")
            }?.forEach { stale -> stale.delete() }
            if (outputRemoved) {
                prefs.edit()
                    .putBoolean(PREF_EXPORT_IN_PROGRESS, false)
                    .remove(PREF_EXPORT_OUTPUT_URI)
                    .commit()
            } else {
                Log.w("MotionFG", "Keeping interrupted export marker so cleanup can be retried")
            }
        }
        val selectedProfile = if (prefs.contains(RenderSettings.PROFILE)) {
            CaptureProfile.at(prefs.getInt(RenderSettings.PROFILE, CaptureProfile.NATIVE_ID))
        } else {
            val legacyMotion = prefs.getInt(RenderSettings.MOTION, RenderSettings.LEGACY_PRECISE)
            if (legacyMotion == RenderSettings.LEGACY_FAST) CaptureProfile.PERFORMANCE else CaptureProfile.NATIVE
        }
        prefs.edit().putInt(RenderSettings.PROFILE, selectedProfile.persistedId())
            .putInt(RenderSettings.MOTION, GenerationModePolicy.motionQuality(selectedProfile)).apply()
        return VideoScreenState(
            inputUri = prefs.getString("input_uri", null),
            inputName = prefs.getString("input_name", null),
            factor = prefs.getInt(RenderSettings.FACTOR, 2),
            profile = selectedProfile.persistedId(),
            size = prefs.getInt("size", 0),
            color = prefs.getInt(RenderSettings.HDR, VideoExport.AUTO_COLOR),
            audio = prefs.getBoolean("audio", true),
            status = if (interrupted) AppText.get(R.string.export_interrupted) else ""
        )
    }

    fun setInput(uri: Uri, name: String) {
        val previous = uiState.inputUri?.let(Uri::parse)
        if (previous != null && previous != uri) {
            try {
                getApplication<Application>().contentResolver.releasePersistableUriPermission(
                    previous, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) { }
            catch (_: IllegalArgumentException) { }
        }
        prefs.edit().putString("input_uri", uri.toString()).putString("input_name", name).apply()
        uiState = uiState.copy(inputUri = uri.toString(), inputName = name, status = "")
    }

    fun setIntSetting(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
        uiState = when (key) {
            RenderSettings.FACTOR -> uiState.copy(factor = value)
            RenderSettings.PROFILE -> {
                val selected = CaptureProfile.at(value)
                prefs.edit().putInt(RenderSettings.PROFILE, selected.persistedId())
                    .putInt(RenderSettings.MOTION, GenerationModePolicy.motionQuality(selected)).apply()
                uiState.copy(profile = selected.persistedId())
            }
            "size" -> uiState.copy(size = value)
            RenderSettings.HDR -> uiState.copy(color = value)
            else -> uiState
        }
    }

    fun setAudio(enabled: Boolean) {
        prefs.edit().putBoolean("audio", enabled).apply()
        uiState = uiState.copy(audio = enabled)
    }

    fun setStatus(message: String) {
        uiState = uiState.copy(status = message)
    }

    fun startExport(destination: Uri) {
        val source = uiState.inputUri?.let(Uri::parse) ?: return
        if (uiState.running || cleared) return

        val target = prefs.getInt("size", 0)
        val color = prefs.getInt(RenderSettings.HDR, VideoExport.AUTO_COLOR)
        val audio = prefs.getBoolean("audio", true)
        val options = RenderSettings(
            0,
            prefs.getInt(RenderSettings.FACTOR, 2),
            GenerationModePolicy.motionQuality(CaptureProfile.at(
                prefs.getInt(RenderSettings.PROFILE, CaptureProfile.NATIVE_ID))),
            color,
            false,
            CaptureProfile.at(prefs.getInt(RenderSettings.PROFILE, CaptureProfile.NATIVE_ID)),
            0,
            0,
            false,
            RenderSettings.DEFAULT_WHITE,
            false,
            RenderSettings.DEFAULT_TARGET_FPS
        )

        try {
            // CreateDocument normally grants write access for the returned URI.
            // Persist it when the provider supports persistable grants so an
            // interrupted export can be cleaned after process death as well.
            try {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    destination, Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) { }
            catch (_: IllegalArgumentException) { }
            catch (_: UnsupportedOperationException) { }

            cancelled.set(false)
            synchronized(exportLock) { exportFinalized = false }
            uiState = uiState.copy(
                running = true,
                progress = -1,
                status = AppText.get(R.string.preparing_gpu_and_codecs)
            )

            worker.execute {
                var pending: File? = null
                var saved = false
                var resultLine = AppText.get(R.string.could_not_export_the_video)
                try {
                    // Commit the recovery marker before creating or writing any output.
                    // A process kill before this point cannot leave a partial SAF document.
                    val markerStored = prefs.edit()
                        .putBoolean(PREF_EXPORT_IN_PROGRESS, true)
                        .putString(PREF_EXPORT_OUTPUT_URI, destination.toString())
                        .commit()
                    if (!markerStored) throw IOException("Could not persist export recovery state")
                    checkExportActive()

                    val tempFile = File.createTempFile("motionfg-", ".mp4", getApplication<Application>().cacheDir)
                    pending = tempFile
                    val result = VideoExport(
                        getApplication<Application>(),
                        cancelled,
                        VideoExport.Progress { percent, line ->
                            main.post {
                                if (!cleared && uiState.running && !cancelled.get()) {
                                    uiState = uiState.copy(progress = percent, status = line)
                                }
                            }
                        }
                    ).use { job -> job.run(source, tempFile, options, target, color, audio) }

                    publishProgress(99, AppText.get(R.string.saving_mp4))
                    copyPending(tempFile, destination)
                    synchronized(exportLock) {
                        checkExportActive()
                        saved = true
                        exportFinalized = true
                    }
                    resultLine = AppText.get(R.string.done) + result
                } catch (_: CancellationException) {
                    resultLine = AppText.get(R.string.export_canceled)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    resultLine = AppText.get(R.string.export_canceled)
                } catch (error: Exception) {
                    Log.e("MotionFG", "Video export failed", error)
                    resultLine = error.message ?: AppText.get(R.string.could_not_export_the_video)
                } finally {
                    try {
                        pending?.delete()
                    } catch (error: RuntimeException) {
                        Log.w("MotionFG", "Could not remove temporary export file", error)
                    }
                    val outputRemoved = if (saved) {
                        true
                    } else {
                        try {
                            deleteIncompleteOutput(destination)
                        } catch (error: RuntimeException) {
                            Log.w("MotionFG", "Could not remove failed export destination", error)
                            false
                        }
                    }
                    if (saved || outputRemoved) {
                        val markerCleared = prefs.edit()
                            .putBoolean(PREF_EXPORT_IN_PROGRESS, false)
                            .remove(PREF_EXPORT_OUTPUT_URI)
                            .commit()
                        if (!markerCleared) Log.w("MotionFG", "Could not clear export recovery marker")
                        releaseOutputPermission(destination)
                    } else {
                        // If the first marker commit failed (or the document provider
                        // refused deletion), make one more durable attempt so the next
                        // process can retry cleanup with the recorded SAF destination.
                        val recoveryStored = prefs.edit()
                            .putBoolean(PREF_EXPORT_IN_PROGRESS, true)
                            .putString(PREF_EXPORT_OUTPUT_URI, destination.toString())
                            .commit()
                        if (!recoveryStored) {
                            Log.w("MotionFG", "Keeping interrupted export cleanup in memory was not possible")
                        } else {
                            Log.w("MotionFG", "Keeping export recovery marker for next-launch cleanup")
                        }
                    }
                }
                main.post {
                    if (!cleared) uiState = uiState.copy(running = false, progress = 100, status = resultLine)
                }
            }
        } catch (error: java.util.concurrent.RejectedExecutionException) {
            cancelled.set(true)
            val outputRemoved = try {
                deleteIncompleteOutput(destination)
            } catch (_: RuntimeException) {
                false
            }
            if (!outputRemoved) {
                val recoveryStored = prefs.edit()
                    .putBoolean(PREF_EXPORT_IN_PROGRESS, true)
                    .putString(PREF_EXPORT_OUTPUT_URI, destination.toString())
                    .commit()
                if (!recoveryStored) Log.w("MotionFG", "Could not persist rejected export cleanup")
            }
            uiState = uiState.copy(running = false, progress = -1,
                status = error.message ?: AppText.get(R.string.could_not_export_the_video))
        }
    }

    private fun checkExportActive() {
        if (cancelled.get() || Thread.currentThread().isInterrupted() || cleared) {
            throw CancellationException()
        }
    }

    private fun publishProgress(percent: Int, message: String) {
        main.post {
            if (!cleared && uiState.running && !cancelled.get()) {
                uiState = uiState.copy(progress = percent, status = message)
            }
        }
    }

    private fun copyPending(pending: File, destination: Uri) {
        checkExportActive()
        val buffer = ByteArray(262_144)
        FileInputStream(pending).use { input ->
            val output = getApplication<Application>().contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException(AppText.get(R.string.the_selected_file_is_not_writable))
            output.use { sink ->
                while (true) {
                    checkExportActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    sink.write(buffer, 0, count)
                }
                sink.flush()
            }
        }
        // Cancellation may race with the final write/flush. Do not publish a
        // partially accepted result as successful.
        checkExportActive()
    }

    private fun deleteIncompleteOutput(uri: Uri): Boolean {
        val resolver = getApplication<Application>().contentResolver
        var deleted = false
        try {
            if (DocumentsContract.isDocumentUri(getApplication(), uri)) {
                deleted = DocumentsContract.deleteDocument(resolver, uri)
            }
        } catch (error: RuntimeException) {
            Log.w("MotionFG", "DocumentsProvider could not delete interrupted output", error)
        }
        if (!deleted) {
            try {
                deleted = resolver.delete(uri, null, null) > 0
            } catch (error: RuntimeException) {
                Log.w("MotionFG", "ContentResolver could not delete interrupted output", error)
            }
        }
        if (!deleted) {
            Log.w("MotionFG", "Interrupted output may remain in the selected document provider: $uri")
        } else {
            releaseOutputPermission(uri)
        }
        return deleted
    }

    private fun releaseOutputPermission(uri: Uri) {
        try {
            getApplication<Application>().contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) { }
        catch (_: IllegalArgumentException) { }
    }

    fun cancelExport() {
        synchronized(exportLock) {
            if (!uiState.running || exportFinalized) return
            cancelled.set(true)
            uiState = uiState.copy(status = AppText.get(R.string.canceling))
        }
    }

    override fun onCleared() {
        synchronized(exportLock) {
            cleared = true
            if (!exportFinalized) cancelled.set(true)
        }
        // This Handler belongs exclusively to this ViewModel. The `cleared`
        // guard also protects callbacks posted by the worker after this removal.
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        super.onCleared()
    }

    private companion object {
        const val PREF_EXPORT_IN_PROGRESS = "export_in_progress"
        const val PREF_EXPORT_OUTPUT_URI = "export_output_uri"
    }
}

class VideoActivity : ComponentActivity() {
    private lateinit var exportModel: VideoExportViewModel
    private lateinit var openVideo: androidx.activity.result.ActivityResultLauncher<Array<String>>
    private lateinit var createOutput: androidx.activity.result.ActivityResultLauncher<String>

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportModel = ViewModelProvider(this).get(VideoExportViewModel::class.java)
        openVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) acceptInput(uri)
        }
        createOutput = registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { destination ->
            if (destination != null) {
                val source = exportModel.uiState.inputUri?.let(Uri::parse)
                if (source != null && sameDocument(source, destination)) {
                    exportModel.setStatus(AppText.get(R.string.choose_a_different_output_file))
                } else {
                    exportModel.startExport(destination)
                }
            }
        }
        setContent {
            MotionFgTheme(getSharedPreferences("settings", MODE_PRIVATE).getInt("theme_mode", 0).coerceIn(0, 1)) {
                val state = exportModel.uiState
                androidx.compose.runtime.DisposableEffect(state.running) {
                    if (state.running) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
                VideoScreen(
                    state = state,
                    onPickVideo = { openVideo.launch(arrayOf("video/*")) },
                    onExport = {
                        if (state.hasInput) createOutput.launch("MotionFG.mp4")
                        else openVideo.launch(arrayOf("video/*"))
                    },
                    onCancel = exportModel::cancelExport,
                    onIntSetting = exportModel::setIntSetting,
                    onAudio = exportModel::setAudio,
                    onGame = { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
                )
            }
        }
    }

    private fun acceptInput(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: IllegalArgumentException) {
            exportModel.setStatus(AppText.get(R.string.could_not_keep_access_to_selected_video))
            return
        } catch (_: SecurityException) {
            exportModel.setStatus(AppText.get(R.string.could_not_keep_access_to_selected_video))
            return
        } catch (_: UnsupportedOperationException) {
            exportModel.setStatus(AppText.get(R.string.could_not_keep_access_to_selected_video))
            return
        }
        var name = AppText.get(R.string.video_selected)
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.let { name = it }
            }
        } catch (_: RuntimeException) { }
        exportModel.setInput(uri, name)
    }

    private fun sameDocument(source: Uri, destination: Uri): Boolean {
        if (source == destination) return true
        return try {
            source.authority == destination.authority &&
                DocumentsContract.isDocumentUri(this, source) &&
                DocumentsContract.isDocumentUri(this, destination) &&
                DocumentsContract.getDocumentId(source) == DocumentsContract.getDocumentId(destination)
        } catch (_: RuntimeException) {
            false
        }
    }
}
