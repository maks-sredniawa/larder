package com.maksforge.larder.ui.viewer

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.areNavigationBarsVisible
import androidx.compose.foundation.layout.areStatusBarsVisible
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.getSystemService
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.maksforge.larder.R
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.media.MediaKind
import com.maksforge.larder.media.Trouble
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.common.DownloadOffer
import com.maksforge.larder.ui.common.FileSheet
import com.maksforge.larder.ui.common.OpenedFile
import com.maksforge.larder.ui.common.ProblemPane
import com.maksforge.larder.ui.common.UnreachablePane
import com.maksforge.larder.ui.common.WideButton
import com.maksforge.larder.ui.common.announcedWhen
import com.maksforge.larder.ui.common.factsText
import com.maksforge.larder.ui.common.fileIcon
import com.maksforge.larder.ui.common.rememberDownload
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How much of what is under a control still shows through. White paper under white text stays readable. */
private const val SHADE = 0.7f
private const val FADE_MS = 150

internal val shade: Color @Composable get() = MaterialTheme.colorScheme.scrim.copy(alpha = SHADE)

private val LocalBarInsets = compositionLocalOf<WindowInsets> { error("Only inside KeepBarInsets") }

/** The room of the system bars and the cutout, whether the bars are shown or not, so nothing moves when they hide. */
internal val barInsets: WindowInsets
    @Composable get() = LocalBarInsets.current

/** Before Android 11 the room is reported as none from the first time the bars hide, so the largest seen is kept. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeepBarInsets(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bars =
        WindowInsets.systemBarsIgnoringVisibility
            .union(
                WindowInsets.systemBars,
            ).union(WindowInsets.displayCutout)
    val now =
        IntRect(
            bars.getLeft(density, direction),
            bars.getTop(density),
            bars.getRight(density, direction),
            bars.getBottom(density),
        )
    var kept by remember(LocalConfiguration.current.orientation) { mutableStateOf(now) }
    val largest =
        IntRect(
            maxOf(kept.left, now.left),
            maxOf(kept.top, now.top),
            maxOf(kept.right, now.right),
            maxOf(kept.bottom, now.bottom),
        )
    SideEffect { kept = largest }
    val insets = WindowInsets(largest.left, largest.top, largest.right, largest.bottom)
    CompositionLocalProvider(LocalBarInsets provides insets, content = content)
}

/** With touch exploration nothing hides by itself: a control cannot be found once it is gone. */
internal fun Context.exploresByTouch() = getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled == true

internal data class BarAction(
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    val onClick: () -> Unit,
)

/**
 * What the viewer's screens share: the bar with the file's facts and Download, over [content].
 * [content] gets the download, for the pane that offers it instead of a file this phone cannot open.
 * [notice] sits under the bar and gets the way to the file's sheet. [middle] floats in the room that is left, and learns how high that is.
 */
@Composable
internal fun ViewerShell(
    file: OpenedFile,
    trouble: Trouble?,
    server: PairedServer?,
    controlsShown: Boolean,
    onBack: () -> Unit,
    onOpenTransfers: () -> Unit,
    modifier: Modifier = Modifier,
    action: BarAction? = null,
    notice: (@Composable (onDownload: () -> Unit) -> Unit)? = null,
    middle: (@Composable (room: Dp) -> Unit)? = null,
    controls: (@Composable () -> Unit)? = null,
    content: @Composable (onDownload: () -> Unit) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var sheet by rememberSaveable { mutableStateOf(false) }
    val download =
        rememberDownload {
            scope.launch {
                val view = resources.getString(R.string.action_view)
                val said =
                    snackbar.showSnackbar(
                        resources.getString(R.string.download_started),
                        view,
                        duration = SnackbarDuration.Long,
                    )
                if (said == SnackbarResult.ActionPerformed) onOpenTransfers()
            }
        }
    LaunchedEffect(trouble) { if (trouble == Trouble.Unpaired) onBack() }
    SystemBars(shown = controlsShown)

    val topFocus = remember { FocusRequester() }
    val middleFocus = remember { FocusRequester() }
    val bottomFocus = remember { FocusRequester() }
    val belowContent =
        when {
            !controlsShown -> FocusRequester.Default
            middle != null -> middleFocus
            controls != null -> bottomFocus
            else -> FocusRequester.Default
        }
    val title = if (trouble == null) file.entry.name else troubleTitle(trouble, file, server)
    Surface(
        color = MaterialTheme.colorScheme.scrim,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxSize().semantics { paneTitle = title },
    ) {
        // The controls lie over the content, where a search by direction would not find them.
        Box(
            Modifier.fillMaxSize().focusProperties {
                up = if (controlsShown) topFocus else FocusRequester.Default
                down = belowContent
            },
        ) { content { download(file) } }
        Column(Modifier.fillMaxSize()) {
            Controls(controlsShown, Modifier.withoutFade().focusRequester(topFocus).focusGroup()) {
                TopArea {
                    ViewerTopBar(
                        file = file,
                        onBack = onBack,
                        onDownload = if (trouble == Trouble.Gone) null else ({ sheet = true }),
                        action = action,
                    )
                    if (notice != null) notice { sheet = true }
                }
            }
            BoxWithConstraints(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).fillMaxWidth().zIndex(1f),
            ) {
                if (middle != null) {
                    val room = maxHeight + Spacing.section
                    Controls(
                        shown = controlsShown,
                        modifier =
                            Modifier
                                .offset(y = Spacing.section / 2)
                                .wrapContentHeight(unbounded = true)
                                .focusRequester(middleFocus)
                                .focusGroup(),
                    ) { middle(room) }
                }
                val alone = controls == null || !controlsShown
                val room = Modifier.windowInsetsPadding(barInsets.only(WindowInsetsSides.Bottom))
                SnackbarHost(snackbar, (if (alone) room else Modifier).align(Alignment.BottomCenter))
            }
            if (controls != null) {
                Controls(controlsShown, Modifier.focusRequester(bottomFocus).focusGroup()) { controls() }
            }
        }
    }
    if (sheet) {
        FileSheet(
            file = file,
            onDismiss = { sheet = false },
            onDownload = {
                sheet = false
                download(file)
            },
        )
    }
}

@Composable
private fun Controls(
    shown: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = AnimatedVisibility(shown, modifier, enter = fadeIn(tween(FADE_MS)), exit = fadeOut(tween(FADE_MS))) { content() }

@Composable
private fun TopArea(content: @Composable ColumnScope.() -> Unit) {
    val shade = shade
    val fade = with(LocalDensity.current) { Spacing.section.toPx() }
    Column(Modifier.background(topShade(shade, fade)).padding(bottom = Spacing.section), content = content)
}

/** What comes below may lie over the fade: on a low screen with large text there is no room to spare. */
private fun Modifier.withoutFade() =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val height = (placeable.height - Spacing.section.roundToPx()).coerceAtLeast(0)
        layout(placeable.width, height) { placeable.place(0, 0) }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewerTopBar(
    file: OpenedFile,
    onBack: () -> Unit,
    onDownload: (() -> Unit)?,
    action: BarAction?,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    TopAppBar(
        title = {
            Column {
                Text(
                    file.entry.name,
                    style = type.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                val facts = LocalContext.current.factsText(file.entry)
                val demo = stringResource(R.string.demo_name)
                Text(
                    if (file.serverId == DEMO_ID) stringResource(R.string.viewer_facts_from, demo, facts) else facts,
                    style = type.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
            }
        },
        actions = {
            if (action != null) {
                IconButton(onClick = action.onClick) {
                    Icon(painterResource(action.icon), stringResource(action.label))
                }
            }
            if (onDownload != null) {
                IconButton(onClick = onDownload) {
                    Icon(painterResource(R.drawable.ic_download), stringResource(R.string.file_download))
                }
            }
        },
        expandedHeight = topBarHeight(),
        windowInsets = barInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = colors.scrim.copy(alpha = 0f),
                navigationIconContentColor = colors.onSurface,
                titleContentColor = colors.onSurface,
                actionIconContentColor = colors.onSurface,
            ),
    )
}

private fun topShade(
    shade: Color,
    fade: Float,
) = object : ShaderBrush() {
    override fun createShader(size: Size) =
        LinearGradientShader(
            from = Offset(0f, (size.height - fade).coerceAtLeast(0f)),
            to = Offset(0f, size.height),
            colors = listOf(shade, shade.copy(alpha = 0f)),
        )
}

internal fun bottomShade(
    shade: Color,
    fade: Float,
): Brush = Brush.verticalGradient(listOf(shade.copy(alpha = 0f), shade), startY = 0f, endY = fade)

/** Two lines of text, and three when the phone's text is large. */
@Composable
private fun topBarHeight(): Dp {
    val type = MaterialTheme.typography
    val lines =
        with(LocalDensity.current) {
            val facts = if (fontScale > 1f) type.bodySmall.lineHeight.toDp() * 2 else type.bodySmall.lineHeight.toDp()
            type.titleMedium.lineHeight.toDp() + facts
        }
    return maxOf(TopAppBarDefaults.TopAppBarExpandedHeight, lines + Spacing.base)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemBars(shown: Boolean) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    val controller = remember(activity, view) { WindowCompat.getInsetsController(activity.window, view) }
    // Android brings the bars back by itself: in a window that turned with the phone, sometimes just after they
    // were hidden, and after the file picker.
    val visible = WindowInsets.areStatusBarsVisible || WindowInsets.areNavigationBarsVisible
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(shown, focused, visible) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(controller) {
        onDispose {
            if (!activity.isChangingConfigurations) controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

internal enum class Wait { Short, Late, Slow }

@Composable
internal fun rememberWait(): Wait {
    var wait by remember { mutableStateOf(Wait.Short) }
    LaunchedEffect(Unit) {
        delay(RING_AFTER_MS)
        wait = Wait.Late
        delay(SLOW_AFTER_MS - RING_AFTER_MS)
        wait = Wait.Slow
    }
    return wait
}

/** Nothing for a moment, then a ring, then a word about the connection. */
@Composable
internal fun Waiting(
    slowText: String,
    progress: Float? = null,
    wait: Wait = rememberWait(),
) {
    if (wait == Wait.Short) return
    val loading = stringResource(R.string.viewer_loading)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(color = shade, shape = CircleShape, modifier = Modifier.size(72.dp)) {
            Box(contentAlignment = Alignment.Center) {
                val ring = Modifier.size(48.dp).semantics { contentDescription = loading }
                if (progress == null) {
                    CircularProgressIndicator(ring)
                } else {
                    CircularProgressIndicator(progress = { progress }, ring)
                }
            }
        }
        Box(Modifier.padding(top = Spacing.base).announcedWhen(true)) {
            if (wait == Wait.Slow) {
                Surface(color = shade, shape = MaterialTheme.shapes.medium) {
                    Text(
                        slowText,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(PaddingValues(Spacing.snug, Spacing.tight)),
                    )
                }
            }
        }
    }
}

/** The word alone, while other controls stand where the ring would be. */
@Composable
internal fun SlowLine(
    text: String,
    wait: Wait,
) = Box(Modifier.announcedWhen(true)) {
    if (wait == Wait.Slow) Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
}

private const val RING_AFTER_MS = 300L
private const val SLOW_AFTER_MS = 5_000L

@Composable
private fun troubleTitle(
    trouble: Trouble,
    file: OpenedFile,
    server: PairedServer?,
) = when (trouble) {
    Trouble.Unreachable -> stringResource(R.string.reach_title, server?.name.orEmpty())
    Trouble.Gone -> stringResource(R.string.viewer_gone_title)
    Trouble.Unsupported ->
        stringResource(
            if (mediaKind(file.entry.name) ==
                MediaKind.Photo
            ) {
                R.string.viewer_cant_show
            } else {
                R.string.viewer_cant_play
            },
        )
    Trouble.Unpaired, is Trouble.Other -> stringResource(R.string.viewer_problem)
}

@Composable
internal fun Modifier.belowBar() = windowInsetsPadding(barInsets).padding(top = topBarHeight())

/** Below the bar, which stays: a pane has nothing to hide. */
@Composable
internal fun TroublePane(
    trouble: Trouble,
    file: OpenedFile,
    server: PairedServer?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onDownload: () -> Unit,
) {
    val title = troubleTitle(trouble, file, server)
    val icon = fileIcon(file.entry.name)
    Box(Modifier.belowBar()) {
        PaneFor(trouble, title, icon, file, server, onRetry, onBack, onDownload)
    }
}

@Composable
private fun PaneFor(
    trouble: Trouble,
    title: String,
    @DrawableRes icon: Int,
    file: OpenedFile,
    server: PairedServer?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onDownload: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    when (trouble) {
        Trouble.Unpaired -> Unit
        Trouble.Unreachable -> if (server != null) UnreachablePane(server, onRetry)
        Trouble.Gone ->
            ProblemPane(
                icon,
                colors.tertiaryContainer,
                colors.onTertiaryContainer,
                title,
                stringResource(R.string.viewer_gone_body, server?.name.orEmpty()),
            ) { WideButton(R.string.viewer_back_to_folder, onBack) }
        Trouble.Unsupported ->
            ProblemPane(
                icon,
                colors.secondaryContainer,
                colors.onSecondaryContainer,
                title,
                stringResource(R.string.viewer_other_app),
            ) { DownloadOffer(file, onDownload, alignment = Alignment.CenterHorizontally) }
        is Trouble.Other ->
            ProblemPane(
                icon,
                colors.tertiaryContainer,
                colors.onTertiaryContainer,
                title,
                stringResource(R.string.viewer_problem_body),
                details = {
                    Text(
                        stringResource(R.string.viewer_problem_detail, trouble.details),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = Spacing.tight),
                    )
                },
            ) { WideButton(R.string.action_retry, onRetry) }
    }
}
