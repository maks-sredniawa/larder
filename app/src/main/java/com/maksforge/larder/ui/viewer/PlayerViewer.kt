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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
import com.maksforge.larder.ui.common.sizeText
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
    var dragging by remember { mutableStateOf(false) }
    var touches by remember { mutableIntStateOf(0) }

    // While it plays, and while it waits for more to play. At every other time there is a choice to make.
    val busy = state.started && state.wantsToPlay && !state.ended && state.trouble == null
    val mayHide = picture && busy && !dragging && !context.exploresByTouch()
    val patience =
        LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(HIDE_AFTER_MS, true, false, true)
            ?: HIDE_AFTER_MS
    LaunchedEffect(mayHide, shown, touches) {
        if (!mayHide) {
            shown = true
        } else if (shown) {
            delay(patience)
            shown = false
        }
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

    val transport: @Composable (Dp) -> Unit = { gap ->
        Transport(
            state = state,
            gap = gap,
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
    val floating = picture && sideways
    ViewerShell(
        file = file,
        trouble = state.trouble,
        server = state.server,
        controlsShown = shown || !mayHide,
        onBack = onBack,
        onOpenTransfers = onOpenTransfers,
        onRotate = if (picture && !state.asksFirst) ({ activity?.turn(toSide = !sideways) }) else null,
        controls =
            if (state.asksFirst || state.trouble != null) {
                null
            } else {
                {
                    Panel(state, picture, sideways, onDragging = { dragging = it }, onSeek = viewModel::seekTo) {
                        if (!floating) transport(Spacing.section)
                    }
                }
            },
    ) { onDownload ->
        val trouble = state.trouble
        when {
            trouble != null -> TroublePane(trouble, file, state.server, viewModel::retry, onBack, onDownload)
            state.asksFirst -> MobileDataGate(file.entry.size, viewModel::playAnyway)
            picture ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier.fillMaxSize().onTap { if (mayHide) shown = !shown },
                ) {
                    player?.let { Picture(it, state.aspectRatio) }
                    if (!state.pictureDrawn) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim))
                    }
                    if (floating && (shown || !mayHide) && !state.waiting) transport(Spacing.block)
                    if (state.waiting) Waiting(stringResource(R.string.viewer_slow))
                }
            else -> Sound(state)
        }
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
private fun MobileDataGate(
    size: Long,
    onPlay: () -> Unit,
) = Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(max = 480.dp).padding(horizontal = Spacing.block),
    ) {
        Text(
            stringResource(R.string.file_metered),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.tertiary,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.viewer_metered_body, LocalContext.current.sizeText(size)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.hair),
        )
        Button(onClick = onPlay, modifier = Modifier.padding(top = Spacing.base)) {
            Text(stringResource(R.string.viewer_play))
        }
    }
}

@Composable
private fun Panel(
    state: PlayerUiState,
    picture: Boolean,
    sideways: Boolean,
    onDragging: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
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
        SeekBar(state, onDragging, onSeek)
        transport()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekBar(
    state: PlayerUiState,
    onDragging: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
) {
    var held by remember { mutableStateOf<Float?>(null) }
    val total = state.durationMs
    val known = total > 0
    val at = held?.toLong() ?: state.positionMs.coerceIn(0, total)
    val name = stringResource(R.string.viewer_seek)
    val spoken = stringResource(R.string.viewer_seek_state, spokenTime(at), spokenTime(total))
    val colors = MaterialTheme.colorScheme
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
        thumb = { Box(Modifier.size(20.dp).background(if (known) colors.primary else colors.outline, CircleShape)) },
        track = {
            val played = if (known) at.toFloat() / total else 0f
            val loaded = if (known) (state.loadedMs.toFloat() / total).coerceIn(played, 1f) else 0f
            SeekTrack(played, loaded, colors.outlineVariant, colors.outline, colors.primary)
        },
        modifier =
            Modifier.fillMaxWidth().height(48.dp).semantics {
                contentDescription = name
                if (known) stateDescription = spoken
            },
    )
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
    ) {
        val style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
        Text(DateUtils.formatElapsedTime(at / MS_IN_SECOND), style = style)
        if (known) Text(DateUtils.formatElapsedTime(total / MS_IN_SECOND), style = style)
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
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onForward: () -> Unit,
) = Row(
    horizontalArrangement = Arrangement.spacedBy(gap),
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.padding(top = Spacing.tight),
) {
    val colors = MaterialTheme.colorScheme
    val known = state.durationMs > 0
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
        56.dp,
        32.dp,
        shade,
        colors.onSurface,
        onBack,
    )
    RoundButton(icon, stringResource(label), true, 72.dp, 40.dp, colors.primary, colors.onPrimary, onPlay)
    RoundButton(
        painterResource(R.drawable.ic_forward_10),
        stringResource(R.string.viewer_forward_10),
        known,
        56.dp,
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
) = Surface(
    onClick = onClick,
    enabled = enabled,
    shape = CircleShape,
    color = color,
    contentColor = if (enabled) contentColor else MaterialTheme.colorScheme.outline,
    modifier =
        Modifier.size(size).semantics {
            contentDescription = label
            role = Role.Button
        },
) {
    Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(iconSize)) }
}

private val TILE = 168.dp
private const val HIDE_AFTER_MS = 3_000L
private const val MS_IN_SECOND = 1_000L
