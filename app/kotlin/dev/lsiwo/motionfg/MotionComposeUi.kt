package dev.lsiwo.motionfg

import android.view.SurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

private val MotionBackground = Color(0xFF0C121D)
private val MotionCard = Color(0xB8203042)
private val MotionControl = Color(0xC52B3B50)
private val MotionMint = Color(0xFF83EFC4)
private val MotionInk = Color(0xFFF2F6FF)
private val MotionSoft = Color(0xFFB0BFD4)
private val MotionBorder = Color(0x665F8190)

@Composable
fun MotionFgTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = MotionMint,
            onPrimary = Color(0xFF09251D),
            secondary = Color(0xFF8BCAC0),
            background = MotionBackground,
            surface = MotionCard,
            surfaceVariant = MotionControl,
            onBackground = MotionInk,
            onSurface = MotionInk,
            onSurfaceVariant = MotionSoft,
            outline = MotionBorder
        ),
        content = content
    )
}

@Composable
private fun AppFrame(
    selectedTab: Int,
    onGame: () -> Unit,
    onVideo: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Scaffold(
        containerColor = MotionBackground,
        contentWindowInsets = WindowInsets.systemBars,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0D121C)) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = onGame,
                    icon = { Text("◈", fontSize = 20.sp) },
                    label = { Text(stringResource(R.string.game)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = onVideo,
                    icon = { Text("▣", fontSize = 20.sp) },
                    label = { Text(stringResource(R.string.video)) }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 620.dp)
                    .background(Brush.linearGradient(listOf(Color(0xFF09111D), Color(0xFF142638), Color(0xFF0A1420))))
            ) {
                HeaderBar()
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 24.dp),
                    content = {
                        item { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
                    }
                )
            }
        }
    }
}

@Composable
private fun HeaderBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.ic_motion),
            contentDescription = null,
            modifier = Modifier.size(36.dp)
        )
        Spacer(Modifier.width(11.dp))
        Column {
            Text("Motion FG", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MotionInk)
            Text(
                stringResource(R.string.real_time_frame_engine),
                fontSize = 9.sp,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.Bold,
                color = MotionSoft
            )
        }
    }
}

@Composable
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MotionCard),
        border = androidx.compose.foundation.BorderStroke(1.dp, MotionBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 7.dp, pressedElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MotionInk)
}

@Composable
private fun Description(text: String) {
    Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = MotionSoft)
}

@Composable
private fun Pipeline(labels: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            Surface(
                modifier = Modifier.weight(1f),
                color = if (index == 1) Color(0xFF1A3437) else Color(0xFF192333),
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, if (index == 1) Color(0xFF3D6660) else MotionBorder)
            ) {
                Text(
                    label,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (index == 1) MotionMint else MotionSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    labels: List<String>,
    values: List<Int>,
    selected: Int,
    onSelected: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = MotionSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            labels.forEachIndexed { index, label ->
                FilterChip(
                    selected = values[index] == selected,
                    onClick = { onSelected(values[index]) },
                    label = { Text(label, maxLines = 1, fontSize = 12.sp) }
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChecked),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = MotionInk, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            if (!hint.isNullOrBlank()) Description(hint)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun factorLabels(): List<String> = listOf(stringResource(R.string.off), "×2", "×3", "×4", "×5", "×6")

@Composable
private fun videoFactorLabels(): List<String> = listOf("×1", "×2", "×3", "×4", "×5", "×6")

@Composable
private fun outputLabels(): List<String> = Ui.OUTPUT_RATES.map { "$it FPS" }

@Composable
private fun inputLabels(): List<String> = listOf(stringResource(R.string.auto), "24", "30", "45", "60", "90", "120")
    .mapIndexed { index, label -> if (index == 0) label else "$label FPS" }

@Composable
internal fun MainScreen(
    state: MainScreenState,
    onIntSetting: (String, Int) -> Unit,
    onBooleanSetting: (String, Boolean) -> Unit,
    onCaptureAction: () -> Unit,
    onOpenDemo: () -> Unit,
    onOpenVideo: () -> Unit,
    onLanguage: (String) -> Unit,
    onOpenProject: () -> Unit,
    onCanvas: (Int, Int) -> Unit
) {
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var showCanvas by rememberSaveable { mutableStateOf(false) }
    var showLanguage by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }

    AppFrame(selectedTab = 0, onGame = {}, onVideo = onOpenVideo) {
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                SectionTitle(stringResource(R.string.game_profile))
                Surface(color = Color(0xFF1A3538), shape = RoundedCornerShape(10.dp)) {
                    Text(state.syncLabel, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp), color = MotionMint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(state.goalText, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MotionInk, fontFamily = FontFamily.Monospace)
            Description(state.goalNote)
            Pipeline(listOf(stringResource(R.string.stage_capture), stringResource(R.string.stage_motion), stringResource(R.string.stage_reconstruction)))
            Description(state.overlayMessage)
            Button(onClick = onCaptureAction, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text(state.launchLabel, fontWeight = FontWeight.Bold)
            }
            if (state.lastStatus.isNotBlank()) Description(state.lastStatus)
        }

        SectionCard {
            SectionTitle(stringResource(R.string.capture_source))
            if (state.captureScopeSelectable) {
                ChoiceRow(
                    stringResource(R.string.capture_source),
                    listOf(stringResource(R.string.capture_full_display), stringResource(R.string.capture_android_choice)),
                    listOf(CaptureScope.FULL_DISPLAY, CaptureScope.USER_CHOICE),
                    state.captureScope
                ) { onIntSetting(CaptureScope.PREFERENCE, it) }
                Description(stringResource(R.string.capture_source_help))
            } else {
                Description(state.captureNote)
            }
        }

        SectionCard {
            SectionTitle(stringResource(R.string.frame_generation))
            ChoiceRow(stringResource(R.string.frame_generation), factorLabels(), Ui.FACTOR_VALUES.toList(), state.factor) {
                onIntSetting(RenderSettings.FACTOR, it)
            }
            Description(stringResource(R.string.high_multiplier_load_warning))
            SwitchRow(
                stringResource(R.string.adaptive_generation),
                stringResource(R.string.adaptive_generation_hint),
                state.adaptive
            ) { onBooleanSetting(RenderSettings.ADAPTIVE, it) }
            if (state.adaptive) {
                ChoiceRow(stringResource(R.string.output_fps_target), outputLabels(), Ui.OUTPUT_RATES.toList(), state.targetFps) {
                    onIntSetting(RenderSettings.TARGET_FPS, it)
                }
            }
            HorizontalDivider(color = MotionBorder)
            SwitchRow(
                stringResource(R.string.low_latency),
                stringResource(R.string.shows_original_frames_immediately),
                state.lowLatency
            ) { onBooleanSetting(RenderSettings.LOW_LATENCY, it) }
        }

        SectionCard {
            SectionTitle(stringResource(R.string.image_processing))
            val profileLabels = listOf(
                stringResource(R.string.native_profile), stringResource(R.string.performance)
            )
            ChoiceRow(stringResource(R.string.capture_profile), profileLabels,
                listOf(CaptureProfile.NATIVE_ID, CaptureProfile.PERFORMANCE_ID), state.profile) {
                onIntSetting(RenderSettings.PROFILE, it)
            }
            OutlinedButton(onClick = { showCanvas = true }, modifier = Modifier.fillMaxWidth()) {
                Text(state.canvasLabel)
            }
            SwitchRow("HDR", stringResource(R.string.hdr10_or_scrgb_output), state.hdr == RenderSettings.HDR10) {
                onIntSetting(RenderSettings.HDR, if (it) RenderSettings.HDR10 else RenderSettings.SDR)
            }
            if (state.hdr == RenderSettings.HDR10) {
                ChoiceRow(stringResource(R.string.sdr_white_in_hdr), Ui.sdrWhiteLabels().toList(), Ui.SDR_WHITE_VALUES.toList(), state.sdrWhite) {
                    onIntSetting(RenderSettings.SDR_WHITE, it)
                }
            }
        }

        SectionCard {
            OutlinedButton(onClick = { advancedExpanded = !advancedExpanded }, modifier = Modifier.fillMaxWidth()) {
                Text(if (advancedExpanded) stringResource(R.string.performance_settings) else stringResource(R.string.performance_settings_suffix))
            }
            if (advancedExpanded) {
                ChoiceRow(stringResource(R.string.input_fps_limit), inputLabels(), Ui.INPUT_RATES.toList(), state.fps) {
                    onIntSetting(CaptureService.FPS, it)
                }
                SwitchRow(stringResource(R.string.fps_counter), stringResource(R.string.game_output_frames), state.counter) {
                    onBooleanSetting(CaptureService.COUNTER, it)
                }
            }
        }

        OutlinedButton(onClick = onOpenDemo, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.open_test_scene))
        }
        SectionCard {
            OutlinedButton(onClick = { showLanguage = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.language)) }
            OutlinedButton(onClick = { showAbout = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.about)) }
        }
    }

    if (showCanvas) CanvasDialog(
        initialWidth = state.canvasWidth,
        initialHeight = state.canvasHeight,
        onDismiss = { showCanvas = false },
        onApply = { width, height -> onCanvas(width, height); showCanvas = false },
        onUseProfile = { onCanvas(0, 0); showCanvas = false }
    )
    if (showLanguage) {
        LanguageDialog(
            current = state.language,
            onDismiss = { showLanguage = false },
            onSelect = { onLanguage(it); showLanguage = false }
        )
    }
    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text(stringResource(R.string.about)) },
            text = { Text(stringResource(R.string.about_description) + "\n\n" + "https://github.com/lsiwo/motionfg-android/tree/main") },
            confirmButton = { TextButton(onClick = { showAbout = false; onOpenProject() }) { Text(stringResource(R.string.open_github)) } },
            dismissButton = { TextButton(onClick = { showAbout = false }) { Text(stringResource(android.R.string.ok)) } }
        )
    }
}

@Composable
private fun CanvasDialog(
    initialWidth: Int,
    initialHeight: Int,
    onDismiss: () -> Unit,
    onApply: (Int, Int) -> Unit,
    onUseProfile: () -> Unit
) {
    var width by rememberSaveable { mutableStateOf(if (initialWidth > 0) initialWidth.toString() else "") }
    var height by rememberSaveable { mutableStateOf(if (initialHeight > 0) initialHeight.toString() else "") }
    var error by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.capture_canvas)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Description(stringResource(R.string.set_the_capture_buffer_width_and_height_in_pixels))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(width, { width = it.filter { ch -> ch.isDigit() }.take(5); error = false }, label = { Text(stringResource(R.string.width)) }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(height, { height = it.filter { ch -> ch.isDigit() }.take(5); error = false }, label = { Text(stringResource(R.string.height)) }, modifier = Modifier.weight(1f), singleLine = true)
                }
                if (error) Text(stringResource(R.string.label_160_to_4096_pixels), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val w = width.toIntOrNull() ?: 0
                val h = height.toIntOrNull() ?: 0
                if (RenderSettings.legalDimension(w) && RenderSettings.legalDimension(h)) onApply(w, h) else error = true
            }) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onUseProfile) { Text(stringResource(R.string.use_profile)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        }
    )
}

@Composable
private fun LanguageDialog(current: String, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    val choices = listOf("" to stringResource(R.string.system_default), "en" to "English", "ru" to "Русский")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language)) },
        text = {
            Column {
                choices.forEach { (tag, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = current == tag, onClick = { onSelect(tag) })
                        Text(label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
internal fun VideoScreen(
    state: VideoScreenState,
    onPickVideo: () -> Unit,
    onExport: () -> Unit,
    onCancel: () -> Unit,
    onIntSetting: (String, Int) -> Unit,
    onAudio: (Boolean) -> Unit,
    onGame: () -> Unit
) {
    AppFrame(selectedTab = 1, onGame = onGame, onVideo = {}) {
        SectionCard {
            SectionTitle(stringResource(R.string.video_processing))
            Description(stringResource(R.string.increase_the_frame_rate_or_resolution_and_export_to_mp4))
            Pipeline(listOf(stringResource(R.string.stage_decode), stringResource(R.string.stage_process), stringResource(R.string.stage_export)))
            OutlinedButton(onClick = onPickVideo, modifier = Modifier.fillMaxWidth()) {
                Text(state.inputName ?: stringResource(R.string.select_video), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        SectionCard {
            SectionTitle(stringResource(R.string.frame_rate))
            ChoiceRow(stringResource(R.string.frame_rate), videoFactorLabels(), Ui.FACTOR_VALUES.toList(), state.factor) {
                onIntSetting(RenderSettings.FACTOR, it)
            }
            Description(stringResource(R.string.high_multiplier_load_warning))
            HorizontalDivider(color = MotionBorder)
            ChoiceRow(
                stringResource(R.string.capture_profile),
                listOf(stringResource(R.string.native_profile), stringResource(R.string.performance)),
                listOf(CaptureProfile.NATIVE_ID, CaptureProfile.PERFORMANCE_ID), state.profile
            ) { onIntSetting(RenderSettings.PROFILE, it) }
        }
        SectionCard {
            SectionTitle(stringResource(R.string.mp4_settings))
            ChoiceRow(
                stringResource(R.string.resolution),
                listOf(stringResource(R.string.original), "720p", "1080p", "1440p", "2160p"),
                listOf(0, 720, 1080, 1440, 2160), state.size
            ) { onIntSetting("size", it) }
            HorizontalDivider(color = MotionBorder)
            ChoiceRow(
                stringResource(R.string.color),
                listOf(stringResource(R.string.automatic), "SDR", "HDR10"),
                listOf(VideoExport.AUTO_COLOR, RenderSettings.SDR, RenderSettings.HDR10), state.color
            ) { onIntSetting(RenderSettings.HDR, it) }
            SwitchRow(stringResource(R.string.keep_audio), null, state.audio, onAudio)
        }
        if (state.running) {
            if (state.progress < 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Button(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel_export)) }
        } else {
            Button(onClick = onExport, enabled = state.hasInput, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text(stringResource(R.string.export_mp4), fontWeight = FontWeight.Bold)
            }
        }
        if (state.status.isNotBlank()) Description(state.status)
    }
}

@Composable
internal fun DemoScreen(
    surfaceFactory: (android.content.Context) -> SurfaceView,
    onSurfaceCreated: (SurfaceView) -> Unit,
    onSurfaceDestroyed: (SurfaceView) -> Unit,
    state: DemoScreenState,
    onBack: () -> Unit,
    onAdaptive: (Boolean) -> Unit,
    onTarget: (Int) -> Unit,
    onFactor: (Int) -> Unit
) {
    val surface = remember { mutableStateOf<SurfaceView?>(null) }
    Box(modifier = Modifier.fillMaxSize().background(MotionBackground)) {
        AndroidView(
            factory = { context -> surfaceFactory(context).also { surface.value = it } },
            modifier = Modifier.fillMaxSize(),
            update = { if (surface.value !== it) surface.value = it }
        )
        DisposableEffect(surface.value) {
            val view = surface.value
            if (view != null) onSurfaceCreated(view)
            onDispose { if (view != null) onSurfaceDestroyed(view) }
        }
        Column(
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.back)) }
                Spacer(Modifier.weight(1f))
                Text(state.meter, color = MotionInk, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.width(12.dp))
                Text(state.color, color = MotionMint, fontSize = 11.sp)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xE6101724), RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .padding(16.dp)
                .heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SwitchRow(stringResource(R.string.adaptive_generation), stringResource(R.string.adaptive_generation_hint), state.adaptive, onAdaptive)
            if (state.adaptive) {
                ChoiceRow(stringResource(R.string.output_fps_target), outputLabels(), Ui.OUTPUT_RATES.toList(), state.targetFps, onTarget)
            } else {
                ChoiceRow(stringResource(R.string.frame_rate), factorLabels(), Ui.FACTOR_VALUES.toList(), state.factor, onFactor)
            }
        }
    }
}

