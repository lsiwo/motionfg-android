package dev.lsiwo.motionfg

import android.view.SurfaceView
import android.content.Context
import android.os.Build
import android.app.Activity
import android.view.View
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

private data class MotionPalette(
    val background: Color, val card: Color, val control: Color,
    val mint: Color, val ink: Color, val soft: Color, val border: Color,
    val highlight: Color, val navigation: Color
)

private val AmoledPalette = MotionPalette(
    background = Color(0xFF000000),
    card = Color(0xD9162029),
    control = Color(0xE51D2934),
    mint = Color(0xFF8CF5D2),
    ink = Color(0xFFF3FAF7),
    soft = Color(0xFFB5C6C1),
    border = Color(0x665F817A),
    highlight = Color(0xD0143430),
    navigation = Color(0xF2080D12)
)
private val LightPalette = MotionPalette(
    background = Color(0xFFF2F6F4),
    card = Color(0xDFFFFFFF),
    control = Color(0xFFE5EEEA),
    mint = Color(0xFF087D66),
    ink = Color(0xFF17231F),
    soft = Color(0xFF52645D),
    border = Color(0x66879C93),
    highlight = Color(0xFFDCEFE8),
    navigation = Color(0xF7FFFFFF)
)
private val LocalMotionPalette = staticCompositionLocalOf { AmoledPalette }
private val MotionBackground: Color @Composable get() = LocalMotionPalette.current.background
private val MotionCard: Color @Composable get() = LocalMotionPalette.current.card
private val MotionControl: Color @Composable get() = LocalMotionPalette.current.control
private val MotionMint: Color @Composable get() = LocalMotionPalette.current.mint
private val MotionInk: Color @Composable get() = LocalMotionPalette.current.ink
private val MotionSoft: Color @Composable get() = LocalMotionPalette.current.soft
private val MotionBorder: Color @Composable get() = LocalMotionPalette.current.border

@Composable
fun MotionFgTheme(mode: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    // Dynamic Monet colors and derived palettes are stable for a given context/theme.
    // Keep them out of unrelated recompositions caused by live screen state updates.
    val monetScheme = remember(context, mode) {
        if (Build.VERSION.SDK_INT >= 31) {
            if (mode == 1) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
        } else if (mode == 1) lightColorScheme() else darkColorScheme()
    }
    val palette = remember(monetScheme, mode) {
        val base = if (mode == 1) LightPalette else AmoledPalette
        base.copy(
            mint = monetScheme.primary,
            soft = monetScheme.onSurfaceVariant,
            border = monetScheme.outline.copy(alpha = 0.58f),
            highlight = monetScheme.secondaryContainer.copy(alpha = if (mode == 1) 0.92f else 0.42f),
            control = monetScheme.surfaceVariant.copy(alpha = 0.78f),
            card = if (mode == 1) monetScheme.surface.copy(alpha = 0.92f) else AmoledPalette.card
        )
    }
    val scheme = remember(monetScheme, palette) {
        monetScheme.copy(
            primary = palette.mint,
            background = palette.background,
            surface = palette.card,
            surfaceVariant = palette.control,
            onBackground = palette.ink,
            onSurface = palette.ink,
            onSurfaceVariant = palette.soft,
            outline = palette.border
        )
    }
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            window.statusBarColor = palette.background.toArgb()
            window.navigationBarColor = palette.background.toArgb()
            val lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val currentFlags = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility = if (mode == 1) {
                currentFlags or lightFlags
            } else {
                currentFlags and lightFlags.inv()
            }
            if (Build.VERSION.SDK_INT >= 29) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
        }
    }
    CompositionLocalProvider(LocalMotionPalette provides palette) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
private fun AppFrame(
    selectedTab: Int,
    onGame: () -> Unit,
    onVideo: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    Scaffold(
        containerColor = MotionBackground,
        contentWindowInsets = WindowInsets.systemBars,
        bottomBar = {
            NavigationBar(containerColor = LocalMotionPalette.current.navigation) {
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
                    .background(Brush.linearGradient(listOf(MotionBackground, MotionCard, MotionBackground)))
            ) {
                HeaderBar()
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
            }
        }
    }
}
@Composable
private fun HeaderBar() {
    Row(
        modifier = Modifier.fillMaxWidth().widthIn(max = 620.dp).padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(painter = painterResource(R.drawable.ic_motion), contentDescription = null, modifier = Modifier.size(42.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Motion FG", fontSize = 23.sp, fontWeight = FontWeight.Bold, color = MotionInk)
            Text(stringResource(R.string.real_time_frame_engine).uppercase(), fontSize = 9.sp,
                letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold, color = MotionSoft)
        }
        Surface(color = Color(0xFF172B36), shape = RoundedCornerShape(50),
            border = androidx.compose.foundation.BorderStroke(1.dp, MotionBorder)) {
            Text(stringResource(R.string.app_release_version), modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                color = MotionMint, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
        }
    }
}

@Composable
private fun SectionCard(
    highlight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = if (highlight) LocalMotionPalette.current.highlight else MotionCard),
        border = androidx.compose.foundation.BorderStroke(1.dp, MotionBorder.copy(alpha = 0.72f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp, pressedElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.linearGradient(listOf(MotionCard.copy(alpha = 0.96f), MotionControl.copy(alpha = 0.42f))),
                    RoundedCornerShape(24.dp)
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                color = if (index == 1) LocalMotionPalette.current.highlight else MotionControl,
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MotionBorder)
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

/** Launcher-only glass treatment. Static compositing, no backdrop capture or blur. */
@Composable
private fun LauncherGlass(
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    val palette = LocalMotionPalette.current
    Surface(
        modifier = modifier,
        color = Color.Transparent,
        shape = shape,
        border = androidx.compose.foundation.BorderStroke(
            1.dp, Brush.linearGradient(listOf(palette.border, palette.mint.copy(alpha = 0.24f), palette.border.copy(alpha = 0.35f)))
        )
    ) {
        Column(
            modifier = Modifier.background(
                Brush.linearGradient(
                    if (highlight) listOf(palette.highlight, palette.card, palette.control.copy(alpha = 0.74f))
                    else listOf(palette.card, palette.control.copy(alpha = 0.66f), palette.card)
                ), shape
            ).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun LauncherGlyph(index: Int, modifier: Modifier = Modifier) {
    val color = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(modifier.size(24.dp)) {
        val scale = size.width / 24f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color, androidx.compose.ui.geometry.Offset(x1 * scale, y1 * scale),
            androidx.compose.ui.geometry.Offset(x2 * scale, y2 * scale),
            strokeWidth = 1.8f * scale, cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
        when (index) {
            0 -> { line(3f, 11f, 12f, 4f); line(12f, 4f, 21f, 11f); line(5f, 10f, 5f, 20f); line(19f, 10f, 19f, 20f); line(5f, 20f, 19f, 20f) }
            1 -> { line(3f, 13f, 7f, 13f); line(7f, 13f, 10f, 5f); line(10f, 5f, 14f, 19f); line(14f, 19f, 17f, 11f); line(17f, 11f, 21f, 11f) }
            2 -> { line(8f, 5f, 8f, 19f); line(8f, 5f, 19f, 12f); line(19f, 12f, 8f, 19f) }
            else -> {
                listOf(6f, 12f, 18f).forEachIndexed { i, y ->
                    line(3f, y, 21f, y)
                    drawCircle(color, radius = 2.4f * scale, center = androidx.compose.ui.geometry.Offset((if (i == 1) 15f else 9f) * scale, y * scale))
                }
            }
        }
    }
}

@Composable
private fun LauncherFrame(
    page: Int,
    onPage: (Int) -> Unit,
    onVideo: () -> Unit,
    state: MainScreenState,
    onCaptureAction: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    val palette = LocalMotionPalette.current
    val labels = listOf(
        stringResource(R.string.launcher_home), stringResource(R.string.launcher_engine),
        stringResource(R.string.video), stringResource(R.string.launcher_settings)
    )
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    androidx.activity.compose.BackHandler(enabled = page != 0) { onPage(0) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(MotionBackground)) {
        // Wide, short windows use a single action/navigation row instead of
        // consuming two stacked rows of the scarce vertical space.
        val compactDock = maxHeight < 420.dp && maxWidth >= 560.dp
        val launch: @Composable (Modifier) -> Unit = { modifier ->
            Button(onClick = onCaptureAction, modifier = modifier.heightIn(min = 54.dp),
                shape = RoundedCornerShape(26.dp)) {
                Text(state.launchLabel, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 5.dp))
            }
        }
        val navigation: @Composable (Modifier) -> Unit = { modifier ->
            Surface(
                modifier = modifier,
                shape = RoundedCornerShape(30.dp),
                color = palette.navigation,
                border = androidx.compose.foundation.BorderStroke(1.dp, palette.border)
            ) {
                NavigationBar(containerColor = Color.Transparent, windowInsets = WindowInsets(0, 0, 0, 0)) {
                    labels.forEachIndexed { index, label ->
                        NavigationBarItem(
                            selected = page == index,
                            onClick = { if (index == 2) onVideo() else onPage(index) },
                            icon = { LauncherGlyph(index) },
                            label = { Text(label, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }
        }
        // Atmospheric gradient drawn only in this activity, no per-frame animation.
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(
                listOf(palette.mint.copy(alpha = 0.19f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, size.height * 0.14f),
                radius = size.width * 0.85f
            ))
            drawRect(Brush.radialGradient(
                listOf(palette.highlight.copy(alpha = 0.50f), Color.Transparent),
                center = androidx.compose.ui.geometry.Offset(size.width * 0.08f, size.height * 0.68f),
                radius = size.width
            ))
        }
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.systemBars,
            bottomBar = {
                Box(
                    Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (compactDock) {
                        Row(
                            Modifier.widthIn(max = 920.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            launch(Modifier.weight(1f))
                            navigation(Modifier.weight(2f))
                        }
                    } else {
                        Column(
                            Modifier.widthIn(max = 620.dp).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            launch(Modifier.fillMaxWidth())
                            navigation(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 620.dp).fillMaxSize()) {
                    holder.SaveableStateProvider(page) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // Scroll the header with content so large text and
                            // landscape do not consume the entire viewport.
                            item(key = "launcher-header") { HeaderBar() }
                            content()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LauncherMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = MotionControl.copy(alpha = 0.82f), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, color = MotionSoft, fontSize = 12.sp)
            Text(value, color = MotionInk, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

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
    onCanvas: (Int, Int) -> Unit,
    onAccessMode: () -> Unit
) {
    var page by rememberSaveable { mutableStateOf(0) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var showCanvas by rememberSaveable { mutableStateOf(false) }
    var showLanguage by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }

    LauncherFrame(page, { page = it }, onOpenVideo, state, onCaptureAction) {
        if (page == 0) {
        item(key = "session-heading") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        stringResource(R.string.engine_section_label),
                        color = MotionSoft,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        stringResource(if (state.running) R.string.session_active else R.string.ready_when_you_are),
                        color = MotionInk,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    color = if (state.running) Color(0xFF17483D) else MotionControl,
                    shape = RoundedCornerShape(50),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (state.running) Color(0xFF438B73) else MotionBorder
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            if (state.running) "●" else "○",
                            color = if (state.running) MotionMint else MotionSoft,
                            fontSize = 10.sp
                        )
                        Text(
                            stringResource(if (state.running) R.string.status_live else R.string.status_standby),
                            color = if (state.running) MotionMint else MotionSoft,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp
                        )
                    }
                }
            }
        }

        item(key = "session-hero") {
            LauncherGlass(Modifier.fillMaxWidth(), highlight = true) {
                Text(stringResource(R.string.output_target), color = MotionMint, fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                Text(state.goalText, color = MotionInk, fontSize = 44.sp, lineHeight = 48.sp,
                    letterSpacing = (-1.6).sp, fontWeight = FontWeight.Bold)
                Text(state.syncLabel, color = MotionSoft, fontSize = 15.sp)
                Description(state.goalNote)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LauncherMetric(stringResource(R.string.launcher_display), "${state.displayLimit} Hz", Modifier.weight(1f))
                    LauncherMetric(stringResource(R.string.capture_profile),
                        stringResource(if (state.profile == CaptureProfile.NATIVE_ID) R.string.native_profile else R.string.performance),
                        Modifier.weight(1f))
                }
            }
        }
        item(key = "session-readiness") {
            LauncherGlass(Modifier.fillMaxWidth()) {
                SectionTitle(stringResource(R.string.launcher_session))
                Description(state.captureNote)
                Description(state.overlayMessage)
                if (state.lastStatus.isNotBlank()) {
                    HorizontalDivider(color = MotionBorder)
                    Description(state.lastStatus)
                }
                OutlinedButton(onClick = { page = 1 }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.launcher_engine))
                }
                OutlinedButton(onClick = onOpenDemo, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.open_test_scene))
                }
            }
        }
        }
        if (page == 1) {
            item(key = "engine-title") {
                Text(stringResource(R.string.launcher_engine), color = MotionInk,
                    fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
            }
        item(key = "generation-controls") {
            LauncherGlass(Modifier.fillMaxWidth()) {
                SectionTitle(stringResource(R.string.frame_generation))
                SwitchRow(
                    stringResource(R.string.adaptive_generation),
                    stringResource(R.string.adaptive_generation_hint),
                    state.adaptive
                ) { onBooleanSetting(RenderSettings.ADAPTIVE, it) }

                if (state.adaptive) {
                    ChoiceRow(
                        stringResource(R.string.output_fps_target),
                        outputLabels(),
                        Ui.OUTPUT_RATES.toList(),
                        state.targetFps
                    ) { onIntSetting(RenderSettings.TARGET_FPS, it) }
                } else {
                    ChoiceRow(
                        stringResource(R.string.frame_generation),
                        factorLabels(),
                        Ui.FACTOR_VALUES.toList(),
                        state.factor
                    ) { onIntSetting(RenderSettings.FACTOR, it) }
                    Description(stringResource(R.string.high_multiplier_load_warning))
                }

                HorizontalDivider(color = MotionBorder)
                SwitchRow(
                    stringResource(R.string.low_latency),
                    stringResource(R.string.shows_original_frames_immediately),
                    state.lowLatency
                ) { onBooleanSetting(RenderSettings.LOW_LATENCY, it) }
            }
        }

        item(key = "quality-controls") {
            LauncherGlass(Modifier.fillMaxWidth()) {
                SectionTitle(stringResource(R.string.quality))
                ChoiceRow(
                    stringResource(R.string.capture_profile),
                    listOf(stringResource(R.string.native_profile), stringResource(R.string.performance)),
                    listOf(CaptureProfile.NATIVE_ID, CaptureProfile.PERFORMANCE_ID),
                    state.profile
                ) { onIntSetting(RenderSettings.PROFILE, it) }
                Description(
                    stringResource(
                        if (state.profile == CaptureProfile.NATIVE_ID)
                            R.string.profile_native_hint
                        else
                            R.string.profile_performance_hint
                    )
                )
            }
        }

        item(key = "advanced-controls") {
            LauncherGlass(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        SectionTitle(stringResource(R.string.performance_settings))
                        Description(stringResource(R.string.advanced_controls_hint))
                    }
                    Text(
                        if (advancedExpanded) "−" else "+",
                        color = MotionMint,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Light
                    )
                }
                OutlinedButton(
                    onClick = { advancedExpanded = !advancedExpanded },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(
                            if (advancedExpanded) R.string.hide_advanced_controls
                            else R.string.show_advanced_controls
                        )
                    )
                }
                if (advancedExpanded) {
                    ChoiceRow(
                        stringResource(R.string.input_fps_limit),
                        inputLabels(),
                        Ui.INPUT_RATES.toList(),
                        state.fps
                    ) { onIntSetting(CaptureService.FPS, it) }

                    SwitchRow(
                        stringResource(R.string.fps_counter),
                        stringResource(R.string.game_output_frames),
                        state.counter
                    ) { onBooleanSetting(CaptureService.COUNTER, it) }

                    SwitchRow(
                        stringResource(R.string.force_vsync),
                        stringResource(R.string.force_vsync_hint),
                        state.vsync
                    ) { onBooleanSetting(RenderSettings.VSYNC, it) }

                    HorizontalDivider(color = MotionBorder)
                    SwitchRow(
                        stringResource(R.string.hdr10_or_scrgb_output),
                        stringResource(R.string.hdr10_or_scrgb_output),
                        state.hdr == RenderSettings.HDR10
                    ) {
                        onIntSetting(RenderSettings.HDR, if (it) RenderSettings.HDR10 else RenderSettings.SDR)
                    }
                    if (state.hdr == RenderSettings.HDR10) {
                        ChoiceRow(
                            stringResource(R.string.sdr_white_in_hdr),
                            Ui.sdrWhiteLabels().toList(),
                            Ui.SDR_WHITE_VALUES.toList(),
                            state.sdrWhite
                        ) { onIntSetting(RenderSettings.SDR_WHITE, it) }
                    }

                    OutlinedButton(
                        onClick = { showCanvas = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(state.canvasLabel) }
                    Description(stringResource(R.string.quality_resolution_changes_apply_next_session))

                    if (state.captureScopeSelectable) {
                        ChoiceRow(
                            stringResource(R.string.capture_source),
                            listOf(stringResource(R.string.capture_full_display), stringResource(R.string.capture_android_choice)),
                            listOf(CaptureScope.FULL_DISPLAY, CaptureScope.USER_CHOICE),
                            state.captureScope
                        ) { onIntSetting(CaptureScope.PREFERENCE, it) }
                    }

                    SwitchRow(
                        stringResource(R.string.experimental_engine_14),
                        stringResource(R.string.experimental_engine_14_hint),
                        state.experimentalEngine
                    ) { onBooleanSetting(RenderSettings.EXPERIMENTAL_ENGINE, it) }

                    SwitchRow(
                        stringResource(R.string.spatial_sr_preview),
                        stringResource(R.string.spatial_sr_preview_hint),
                        state.spatialSr
                    ) { onBooleanSetting(RenderSettings.SPATIAL_SR, it) }

                    OutlinedButton(
                        onClick = onOpenDemo,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.open_test_scene)) }
                }
            }
        }

        }
        if (page == 3) {
        item(key = "settings-title") {
            Text(stringResource(R.string.launcher_settings), color = MotionInk,
                fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
        }
        item(key = "app-preferences") {
            LauncherGlass(Modifier.fillMaxWidth()) {
                SectionTitle(stringResource(R.string.app_section))
                OutlinedButton(onClick = onAccessMode, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.access_mode))
                }
                ChoiceRow(
                    stringResource(R.string.appearance),
                    listOf(stringResource(R.string.theme_amoled), stringResource(R.string.theme_light)),
                    listOf(0, 1),
                    state.themeMode
                ) { onIntSetting("theme_mode", it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showLanguage = true },
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.language)) }
                    OutlinedButton(
                        onClick = { showAbout = true },
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.about)) }
                }
            }
        }
        }
    }

    if (showCanvas) CanvasDialog(
        initialWidth = state.canvasWidth,
        initialHeight = state.canvasHeight,
        onDismiss = { showCanvas = false },
        onApply = { width, height -> onCanvas(width, height); showCanvas = false },
        onUseProfile = { onCanvas(0, 0); showCanvas = false }
    )
    if (showLanguage) LanguageDialog(
        current = state.language,
        onDismiss = { showLanguage = false },
        onSelect = { onLanguage(it); showLanguage = false }
    )
    if (showAbout) AlertDialog(
        onDismissRequest = { showAbout = false },
        title = { Text(stringResource(R.string.about)) },
        text = {
            Text(
                stringResource(R.string.about_description) + "\n\n"
                        + stringResource(R.string.app_release_version) + "\n"
                        + "https://github.com/lsiwo/motionfg-android/tree/main"
            )
        },
        confirmButton = {
            TextButton(onClick = { showAbout = false; onOpenProject() }) {
                Text(stringResource(R.string.open_github))
            }
        },
        dismissButton = {
            TextButton(onClick = { showAbout = false }) {
                Text(stringResource(android.R.string.ok))
            }
        }
    )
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
        item(key = "video-heading") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        stringResource(R.string.offline_workflow),
                        color = MotionSoft,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                    Text(
                        stringResource(R.string.video_laboratory),
                        color = MotionInk,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    color = MotionControl,
                    shape = RoundedCornerShape(50),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MotionBorder)
                ) {
                    Text(
                        "MP4",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        color = MotionMint,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            }
        }

        item(key = "video-source") {
            SectionCard(highlight = true) {
                Text(
                    stringResource(R.string.video_processing).uppercase(),
                    color = MotionMint,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp
                )
                Description(stringResource(R.string.increase_the_frame_rate_or_resolution_and_export_to_mp4))
                Surface(
                    color = MotionControl,
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MotionBorder)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("▣", color = MotionMint, fontSize = 22.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                state.inputName ?: stringResource(R.string.select_video),
                                color = MotionInk,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp
                            )
                            Description(stringResource(if (state.hasInput) R.string.source_selected else R.string.choose_source_video))
                        }
                    }
                }
                Button(
                    onClick = onPickVideo,
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text(
                        stringResource(if (state.hasInput) R.string.change_source_video else R.string.select_video),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        item(key = "video-quality") {
            SectionCard {
                SectionTitle(stringResource(R.string.frame_rate))
                ChoiceRow(
                    stringResource(R.string.frame_rate),
                    videoFactorLabels(),
                    Ui.FACTOR_VALUES.toList(),
                    state.factor
                ) { onIntSetting(RenderSettings.FACTOR, it) }
                HorizontalDivider(color = MotionBorder)
                ChoiceRow(
                    stringResource(R.string.capture_profile),
                    listOf(stringResource(R.string.native_profile), stringResource(R.string.performance)),
                    listOf(CaptureProfile.NATIVE_ID, CaptureProfile.PERFORMANCE_ID),
                    state.profile
                ) { onIntSetting(RenderSettings.PROFILE, it) }
            }
        }

        item(key = "video-output") {
            SectionCard {
                SectionTitle(stringResource(R.string.mp4_settings))
                ChoiceRow(
                    stringResource(R.string.resolution),
                    listOf(stringResource(R.string.original), "720p", "1080p", "1440p", "2160p"),
                    listOf(0, 720, 1080, 1440, 2160),
                    state.size
                ) { onIntSetting("size", it) }
                HorizontalDivider(color = MotionBorder)
                ChoiceRow(
                    stringResource(R.string.color),
                    listOf(stringResource(R.string.automatic), "SDR", "HDR10"),
                    listOf(VideoExport.AUTO_COLOR, RenderSettings.SDR, RenderSettings.HDR10),
                    state.color
                ) { onIntSetting(RenderSettings.HDR, it) }
                SwitchRow(stringResource(R.string.keep_audio), null, state.audio, onAudio)
            }
        }

        item(key = "video-export") {
            SectionCard {
                if (state.running) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(stringResource(R.string.export_in_progress))
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (state.progress < 0) "…" else "${state.progress}%",
                            color = MotionMint,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (state.progress < 0) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Description(state.status)
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.cancel_export)) }
                } else {
                    SectionTitle(stringResource(R.string.render_queue))
                    Description(stringResource(if (state.hasInput) R.string.source_ready_export else R.string.select_video_first))
                    Button(
                        onClick = onExport,
                        enabled = state.hasInput,
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) { Text(stringResource(R.string.export_mp4), fontWeight = FontWeight.Bold) }
                    if (state.status.isNotBlank()) Description(state.status)
                }
            }
        }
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
            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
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
                .background(MotionCard, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .windowInsetsPadding(WindowInsets.navigationBars)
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

