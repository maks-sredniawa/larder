package com.maksforge.larder.ui.viewer

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateUtils
import android.view.SurfaceView
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.ExoPlayer
import com.maksforge.larder.R
import com.maksforge.larder.media.MediaKind
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.OpenedFile
import com.maksforge.larder.ui.common.announcedWhen
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.common.usesKeyboard
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun PlayerViewer(
    file: OpenedFile,
    onBack: () -> Unit,
    onOpenTransfers: () -> Unit,
) {
    var leftAt by rememberSaveable { mutableStateOf<Long?>(null) }
    val viewModel: PlayerViewModel =
        viewModel(factory = PlayerViewModel.factory(file, leftAt), extras = appViewModelExtras())
    val state by viewModel.state.collectAsStateWithLifecycle()
    val player by viewModel.player.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val context = LocalContext.current
    val picture = state.hasPicture ?: (mediaKind(file.entry.name) == MediaKind.Video)
    val sideways = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var shown by rememberSaveable { mutableStateOf(true) }
    var soundNoticeRead by rememberSaveable { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var touches by remember { mutableIntStateOf(0) }

    // While it plays, and while it waits for more to play. At every other time there is a choice to make.
    val busy = state.started && state.wantsToPlay && !state.ended && state.trouble == null
    val mayHide = picture && busy && !dragging && !context.exploresByTouch()
    val hidesItself = mayHide && !usesKeyboard
    val controlsShown = shown || !mayHide
    val newNotice = state.soundMissing && !soundNoticeRead
    val patience =
        LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = if (newNotice) NOTICE_HIDES_AFTER_MS else HIDE_AFTER_MS,
            containsIcons = true,
            containsText = newNotice,
            containsControls = true,
        ) ?: HIDE_AFTER_MS

    fun hide() {
        shown = false
        soundNoticeRead = state.soundMissing
    }

    fun toggleControls() {
        if (!mayHide) return
        if (shown) hide() else shown = true
    }

    LaunchedEffect(mayHide, hidesItself, shown, touches, newNotice) {
        if (!mayHide) {
            shown = true
        } else if (shown && hidesItself) {
            delay(patience)
            hide()
        }
    }

    fun onAnyKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.isSystem) return false
        touches++
        if (controlsShown) return false
        shown = true
        return true
    }

    LifecycleResumeEffect(viewModel) {
        onPauseOrDispose { leftAt = viewModel.state.value.positionMs }
    }
    LifecycleStartEffect(viewModel) {
        onStopOrDispose { if (activity?.isChangingConfigurations != true) viewModel.pause() }
    }
    KeepScreenOn(state.playing)
    DisposableEffect(activity) {
        onDispose { activity?.unlockRotation() }
    }

    val transport: @Composable (Dp, Dp, Modifier) -> Unit = { gap, playSize, modifier ->
        Transport(
            state = state,
            gap = gap,
            playSize = playSize,
            modifier = modifier,
            onBack = {
                touches++
                viewModel.skipBack()
            },
            onPlay = {
                touches++
                viewModel.playOrPause()
            },
            onForward = {
                touches++
                viewModel.skipForward()
            },
        )
    }
    val hasControls = !state.asksFirst && state.trouble == null
    val floating = picture && sideways && hasControls
    val wait = if (state.waiting) rememberWait() else null
    ViewerShell(
        file = file,
        trouble = state.trouble,
        server = state.server,
        controlsShown = controlsShown,
        onBack = onBack,
        onOpenTransfers = onOpenTransfers,
        modifier = Modifier.onPreviewKeyEvent { onAnyKey(it) },
        action =
            if (picture && hasControls) {
                BarAction(R.drawable.ic_rotate, R.string.viewer_rotate) { activity?.turn(toSide = !sideways) }
            } else {
                null
            },
        notice = { onDownload ->
            Box(Modifier.announcedWhen(true)) { if (state.soundMissing && hasControls) NoSound(sideways, onDownload) }
        },
        middle =
            if (floating) {
                { room -> transport(Spacing.block, room.coerceIn(SMALLEST_BUTTON, PLAY_SIZE), Modifier) }
            } else {
                null
            },
        controls =
            if (hasControls) {
                {
                    Panel(
                        state = state,
                        picture = picture,
                        sideways = sideways,
                        onDragging = { dragging = it },
                        onSeek = viewModel::seekTo,
                        onSkip = { forward -> if (forward) viewModel.skipForward() else viewModel.skipBack() },
                        status = {
                            if (floating && wait != null) SlowLine(stringResource(R.string.viewer_slow), wait)
                        },
                    ) {
                        if (!floating) transport(Spacing.section, PLAY_SIZE, Modifier.padding(top = Spacing.tight))
                    }
                }
            } else {
                null
            },
    ) { onDownload ->
        val trouble = state.trouble
        when {
            trouble != null -> TroublePane(trouble, file, state.server, viewModel::retry, onBack, onDownload)
            state.asksFirst ->
                MobileDataGate(
                    body = stringResource(R.string.viewer_metered_body, context.sizeText(file.entry.size)),
                    button = stringResource(R.string.viewer_play),
                    onAgree = viewModel::playAnyway,
                )
            picture ->
                PictureArea(file.entry.name, controlsShown, { toggleControls() }) {
                    player?.let { Picture(it, state.aspectRatio) }
                    if (!state.pictureDrawn) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim))
                    }
                    if (wait != null && !(floating && controlsShown)) {
                        Waiting(stringResource(R.string.viewer_slow), wait = wait)
                    }
                }
            else -> Sound(state)
        }
    }
}

/** Holds the focus while the controls are hidden, or no key would reach the screen to bring them back. */
@Composable
private fun PictureArea(
    name: String,
    controlsShown: Boolean,
    onToggle: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = usesKeyboard
    LaunchedEffect(controlsShown) { if (keyboard || !controlsShown) focus.requestFocus() }

    fun onKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || !event.isPress) return false
        if (event.nativeKeyEvent.repeatCount == 0) onToggle()
        return true
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxSize()
                .onTap(onTap = onToggle)
                .controlsToggle(name, onToggle)
                .onFocusChanged { focused = it.isFocused }
                .focusRequester(focus)
                .onKeyEvent { onKey(it) }
                .focusTarget(),
    ) {
        content()
        ScreenFocusRing(focused)
    }
}

@Composable
private fun NoSound(
    sideways: Boolean,
    onDownload: () -> Unit,
) = Surface(
    color = shade,
    contentColor = MaterialTheme.colorScheme.onSurface,
    shape = MaterialTheme.shapes.medium,
    modifier =
        Modifier
            .windowInsetsPadding(barInsets.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = if (sideways) Spacing.section else Spacing.base),
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.snug),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.padding(
                start = Spacing.snug,
                top = Spacing.hair,
                end = Spacing.hair,
                bottom = Spacing.hair,
            ),
    ) {
        Icon(painterResource(R.drawable.ic_volume_off), null, tint = MaterialTheme.colorScheme.tertiary)
        Text(
            stringResource(R.string.viewer_no_sound),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDownload) { Text(stringResource(R.string.file_download)) }
    }
}

private fun Activity.turn(toSide: Boolean) {
    requestedOrientation =
        if (toSide) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
}

private fun Activity.unlockRotation() {
    if (!isChangingConfigurations) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
}

@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun Picture(
    player: ExoPlayer,
    aspectRatio: Float,
) = AndroidView(
    factory = { SurfaceView(it).also(player::setVideoSurfaceView) },
    onRelease = player::clearVideoSurfaceView,
    modifier = if (aspectRatio > 0) Modifier.aspectRatio(aspectRatio) else Modifier.fillMaxSize(),
)

@Composable
private fun Sound(state: PlayerUiState) =
    BoxWithConstraints(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
        // Half of a small or sideways screen belongs to the bar and the panel.
        val roomy = maxHeight / 2 > TILE + Spacing.section * 2
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (roomy) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.size(TILE),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (!state.waiting) Icon(painterResource(R.drawable.ic_music), null, Modifier.size(64.dp))
                    }
                }
            }
        }
        if (state.waiting) Waiting(stringResource(R.string.viewer_slow))
    }

@Composable
private fun Panel(
    state: PlayerUiState,
    picture: Boolean,
    sideways: Boolean,
    onDragging: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (forward: Boolean) -> Unit,
    status: @Composable () -> Unit,
    transport: @Composable () -> Unit,
) {
    val shade = shade
    val fade = with(LocalDensity.current) { Spacing.section.toPx() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .fillMaxWidth()
                .then(if (picture) Modifier.background(bottomShade(shade, fade)) else Modifier)
                .windowInsetsPadding(barInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = if (sideways) Spacing.section else Spacing.base)
                .padding(top = Spacing.section, bottom = Spacing.base),
    ) {
        SeekBar(state, onDragging, onSeek, onSkip, status)
        transport()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(
    state: PlayerUiState,
    onDragging: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (forward: Boolean) -> Unit,
    status: @Composable () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val focusManager = LocalFocusManager.current
    val leftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    var held by remember { mutableStateOf<Float?>(null) }
    val total = state.durationMs
    val known = total > 0
    val at = held?.toLong() ?: state.positionMs.coerceIn(0, total)
    val name = stringResource(R.string.viewer_seek)
    val spoken = stringResource(R.string.viewer_seek_state, spokenTime(at), spokenTime(total))
    val colors = MaterialTheme.colorScheme

    // By itself a slider takes all four arrows for its value, so the focus could not leave it by them.
    fun onKey(event: KeyEvent): Boolean {
        val act: () -> Unit =
            when (event.key) {
                Key.DirectionLeft -> ({ onSkip(!leftToRight) })
                Key.DirectionRight -> ({ onSkip(leftToRight) })
                Key.DirectionUp -> ({ focusManager.moveFocus(FocusDirection.Up) })
                Key.DirectionDown -> ({ focusManager.moveFocus(FocusDirection.Down) })
                else -> return false
            }
        if (event.type == KeyEventType.KeyDown) act()
        return true
    }

    Slider(
        value = if (known) at.toFloat() else 0f,
        onValueChange = {
            held = it
            onDragging(true)
        },
        onValueChangeFinished = {
            held?.let { onSeek(it.toLong()) }
            held = null
            onDragging(false)
        },
        valueRange = 0f..(if (known) total.toFloat() else 1f),
        enabled = known,
        interactionSource = interactions,
        thumb = {
            Box(
                Modifier
                    .size(20.dp)
                    .focusRing(focused, CircleShape)
                    .background(if (known) colors.primary else colors.outline, CircleShape),
            )
        },
        track = {
            val played = if (known) at.toFloat() / total else 0f
            val loaded = if (known) (state.loadedMs.toFloat() / total).coerceIn(played, 1f) else 0f
            SeekTrack(played, loaded, colors.outlineVariant, colors.outline, colors.primary)
        },
        modifier =
            Modifier.fillMaxWidth().height(48.dp).onPreviewKeyEvent { onKey(it) }.semantics {
                contentDescription = name
                if (known) stateDescription = spoken
            },
    )
    Box(contentAlignment = Alignment.Center) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
        ) {
            val style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
            Text(DateUtils.formatElapsedTime(at / MS_IN_SECOND), style = style)
            if (known) Text(DateUtils.formatElapsedTime(total / MS_IN_SECOND), style = style)
        }
        status()
    }
}

@Composable
private fun SeekTrack(
    played: Float,
    loaded: Float,
    restColor: Color,
    loadedColor: Color,
    playedColor: Color,
) = Box(
    Modifier.fillMaxWidth().height(4.dp).drawBehind {
        val corner = CornerRadius(size.height / 2)
        drawRoundRect(restColor, cornerRadius = corner)
        drawRoundRect(loadedColor, size = Size(size.width * loaded, size.height), cornerRadius = corner)
        drawRoundRect(playedColor, size = Size(size.width * played, size.height), cornerRadius = corner)
    },
)

private fun spokenTime(ms: Long): String {
    val seconds = ms / MS_IN_SECOND
    val parts =
        listOf(
            Measure(seconds / 3600, MeasureUnit.HOUR),
            Measure(seconds / 60 % 60, MeasureUnit.MINUTE),
            Measure(seconds % 60, MeasureUnit.SECOND),
        ).filterIndexed { index, part -> part.number.toLong() > 0 || (index == 2 && seconds == 0L) }
    return MeasureFormat
        .getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.WIDE)
        .formatMeasures(*parts.toTypedArray())
}

@Composable
private fun Transport(
    state: PlayerUiState,
    gap: Dp,
    playSize: Dp,
    modifier: Modifier,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onForward: () -> Unit,
) = Row(
    horizontalArrangement = Arrangement.spacedBy(gap),
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier,
) {
    val colors = MaterialTheme.colorScheme
    val known = state.durationMs > 0
    val skipSize = minOf(56.dp, playSize)
    val (icon, label) =
        when {
            state.ended -> painterResource(R.drawable.ic_replay) to R.string.viewer_play_again
            state.wantsToPlay -> painterResource(R.drawable.ic_pause) to R.string.viewer_pause
            else -> rememberVectorPainter(Icons.Filled.PlayArrow) to R.string.viewer_play
        }
    RoundButton(
        painterResource(R.drawable.ic_replay_10),
        stringResource(R.string.viewer_back_10),
        known,
        skipSize,
        32.dp,
        shade,
        colors.onSurface,
        onBack,
    )
    RoundButton(icon, stringResource(label), true, playSize, 40.dp, colors.primary, colors.onPrimary, onPlay)
    RoundButton(
        painterResource(R.drawable.ic_forward_10),
        stringResource(R.string.viewer_forward_10),
        known,
        skipSize,
        32.dp,
        shade,
        colors.onSurface,
        onForward,
    )
}

@Composable
private fun RoundButton(
    icon: Painter,
    label: String,
    enabled: Boolean,
    size: Dp,
    iconSize: Dp,
    color: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = color,
        contentColor = if (enabled) contentColor else MaterialTheme.colorScheme.outline,
        interactionSource = interactions,
        modifier =
            Modifier.size(size).focusRing(focused, CircleShape).semantics {
                contentDescription = label
                role = Role.Button
            },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(iconSize)) }
    }
}

private val TILE = 168.dp
private val PLAY_SIZE = 72.dp
private val SMALLEST_BUTTON = 48.dp
private const val HIDE_AFTER_MS = 3_000L
private const val NOTICE_HIDES_AFTER_MS = 8_000L
private const val MS_IN_SECOND = 1_000L
