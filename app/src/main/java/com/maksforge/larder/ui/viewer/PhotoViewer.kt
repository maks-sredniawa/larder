package com.maksforge.larder.ui.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.R
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.OpenedFile
import com.maksforge.larder.ui.common.onMobileData
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.common.usesKeyboard
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun PhotoViewer(
    file: OpenedFile,
    onBack: () -> Unit,
    onOpenTransfers: () -> Unit,
    viewModel: PhotosViewModel = viewModel(factory = PhotosViewModel.factory(file), extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val entries = state.entries
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(file.entry.name) }
    // A new pager once the folder's other photos are known, opened where the first one stood.
    val pager =
        key(entries.size) {
            rememberPagerState(entries.indexOfFirst { it.name == name }.coerceAtLeast(0)) { entries.size }
        }
    var before by remember { mutableStateOf(pager.currentPage) }
    var barsShown by rememberSaveable { mutableStateOf(true) }
    val current = entries[pager.currentPage.coerceIn(entries.indices)]
    val zoom = remember(current.name) { PhotoZoom() }
    val zoomed by remember(zoom) { derivedStateOf { zoom.zoomed } }
    val photo = state.photos[current.name]
    val trouble = (photo as? Photo.Failed)?.trouble
    val barsPinned = trouble != null || photo == Photo.AsksFirst || context.exploresByTouch()
    val controlsShown = barsShown || barsPinned

    LaunchedEffect(pager, pager.currentPage) {
        val page = pager.currentPage
        val ahead = if (page < before) page - 1 else page + 1
        before = page
        name = entries[page].name
        viewModel.look(entries[page], entries.getOrNull(ahead)?.takeIf { !context.onMobileData(file.serverId) })
    }

    val photoFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = usesKeyboard
    LaunchedEffect(Unit) { if (keyboard) photoFocus.requestFocus() }
    LaunchedEffect(controlsShown) { if (!controlsShown) photoFocus.requestFocus() }

    fun toggleBars() {
        if (!barsPinned) barsShown = !barsShown
    }

    fun turn(by: Int): Boolean {
        val page = pager.targetPage + by
        if (page !in entries.indices) return false
        scope.launch { pager.animateScrollToPage(page) }
        return true
    }

    val towardsEnd = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1

    fun sideways(right: Int) {
        photoFocus.requestFocus()
        if (zoom.zoomed) scope.launch { zoom.look(right, 0) } else turn(right * towardsEnd)
    }

    fun upDown(down: Int): Boolean {
        when {
            zoom.zoomed -> scope.launch { zoom.look(0, down) }
            !controlsShown -> barsShown = true
            else -> return false
        }
        return true
    }

    fun showBarsFirst(): Boolean {
        if (controlsShown) return false
        barsShown = true
        return true
    }

    fun onKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        if (event.isPress) {
            if (event.nativeKeyEvent.repeatCount == 0) toggleBars()
            return true
        }
        when (event.key) {
            Key.DirectionLeft -> sideways(-1)
            Key.DirectionRight -> sideways(1)
            Key.DirectionUp -> return upDown(-1)
            Key.DirectionDown -> return upDown(1)
            Key.Tab -> return showBarsFirst()
            Key.Plus, Key.Equals, Key.NumPadAdd, Key.ZoomIn -> scope.launch { zoom.step(closer = true) }
            Key.Minus, Key.NumPadSubtract, Key.ZoomOut -> scope.launch { zoom.step(closer = false) }
            else -> return false
        }
        return true
    }

    ViewerShell(
        file = file.copy(entry = current),
        trouble = trouble,
        server = state.server,
        controlsShown = controlsShown,
        onBack = onBack,
        onOpenTransfers = onOpenTransfers,
        action = if (photo is Photo.Shown) zoomAction(zoomed) { scope.launch { zoom.toggle() } } else null,
        controls =
            if (entries.size > 1) {
                { Stepper(pager.currentPage + 1, entries.size, current.name) { turn(it) } }
            } else {
                null
            },
    ) { onDownload ->
        HorizontalPager(
            state = pager,
            key = { entries[it].name },
            pageSpacing = Spacing.base,
            userScrollEnabled = !zoomed,
            modifier =
                Modifier
                    .fillMaxSize()
                    .onFocusChanged { focused = it.isFocused }
                    .focusRequester(photoFocus)
                    .onKeyEvent { onKey(it) }
                    .focusTarget(),
        ) { page ->
            val entry = entries[page]
            when (val shown = state.photos[entry.name] ?: Photo.Loading(total = entry.size)) {
                is Photo.Shown ->
                    ZoomablePhoto(
                        image = shown.image,
                        name = entry.name,
                        zoom = if (page == pager.currentPage) zoom else remember { PhotoZoom() },
                        onTurn = if (entries.size > 1) ({ turn(it) }) else null,
                        onTap = { toggleBars() },
                    )
                is Photo.Loading -> LoadingPhoto(shown, entry.name, { toggleBars() })
                Photo.AsksFirst ->
                    MobileDataGate(
                        body = stringResource(R.string.viewer_metered_photo, context.sizeText(entry.size)),
                        button = stringResource(R.string.viewer_show),
                    ) {
                        if (keyboard) photoFocus.requestFocus()
                        viewModel.showAnyway(entry)
                    }
                is Photo.Failed ->
                    TroublePane(
                        trouble = shown.trouble,
                        file = file.copy(entry = entry),
                        server = state.server,
                        onRetry = {
                            if (keyboard) photoFocus.requestFocus()
                            viewModel.retry(entry)
                        },
                        onBack = onBack,
                        onDownload = onDownload,
                    )
            }
        }
        ScreenFocusRing(focused)
    }
}

private fun zoomAction(
    zoomed: Boolean,
    onClick: () -> Unit,
) = if (zoomed) {
    BarAction(R.drawable.ic_zoom_out, R.string.viewer_zoom_out, onClick)
} else {
    BarAction(R.drawable.ic_zoom_in, R.string.viewer_zoom_in, onClick)
}

@Composable
private fun LoadingPhoto(
    photo: Photo.Loading,
    name: String,
    onTap: () -> Unit,
) {
    val context = LocalContext.current
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxSize()
                .onTap(onTap = onTap)
                .controlsToggle(stringResource(R.string.viewer_photo, name), onTap),
    ) {
        Waiting(
            slowText =
                stringResource(
                    R.string.viewer_slow_photo,
                    context.sizeText(photo.done),
                    context.sizeText(photo.total),
                ),
            progress = if (photo.done > 0 && photo.total > 0) photo.done.toFloat() / photo.total else null,
        )
    }
}

/** Fits the screen at 1, where a drag turns the page. Zoomed in, a drag moves the photo. */
@Composable
private fun ZoomablePhoto(
    image: ImageBitmap,
    name: String,
    zoom: PhotoZoom,
    onTurn: ((Int) -> Boolean)?,
    onTap: () -> Unit,
) {
    var screen by remember { mutableStateOf(Size.Zero) }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val description = stringResource(R.string.viewer_photo, name)

    LaunchedEffect(zoom, image, screen) { zoom.fit(Size(image.width.toFloat(), image.height.toFloat()), screen) }

    fun action(
        label: Int,
        act: suspend () -> Unit,
    ) = CustomAccessibilityAction(resources.getString(label)) {
        scope.launch { act() }
        true
    }

    fun actions(): List<CustomAccessibilityAction> =
        buildList {
            if (onTurn != null) {
                add(CustomAccessibilityAction(resources.getString(R.string.viewer_next_photo)) { onTurn(1) })
                add(CustomAccessibilityAction(resources.getString(R.string.viewer_previous_photo)) { onTurn(-1) })
            }
            if (!zoom.closest) add(action(R.string.viewer_zoom_in) { zoom.step(closer = true) })
            if (zoom.zoomed) {
                add(action(R.string.viewer_zoom_out) { zoom.step(closer = false) })
                add(action(R.string.viewer_move_left) { zoom.look(-1, 0) })
                add(action(R.string.viewer_move_right) { zoom.look(1, 0) })
                add(action(R.string.viewer_move_up) { zoom.look(0, -1) })
                add(action(R.string.viewer_move_down) { zoom.look(0, 1) })
            }
        }

    Image(
        bitmap = image,
        contentDescription = description,
        contentScale = ContentScale.Fit,
        modifier =
            Modifier
                .fillMaxSize()
                .onSizeChanged { screen = it.toSize() }
                .semantics {
                    customActions = actions()
                    if (zoom.zoomed) {
                        val percent = (zoom.scale * 100).roundToInt()
                        stateDescription = resources.getString(R.string.viewer_zoom_state, percent)
                    }
                }.controlsToggle(description, onTap)
                .pointerInput(zoom) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers > 1 || (fingers == 1 && zoom.zoomed)) {
                                val from = event.calculateCentroid(useCurrent = false)
                                val held = if (from == Offset.Unspecified) Offset.Zero else from - zoom.middle
                                zoom.pinch(event.calculateZoom(), held, event.calculatePan())
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        scope.launch { zoom.settle() }
                    }
                }.onTap(
                    onDoubleTap = { at -> scope.launch { zoom.toggle(at) } },
                    onTap = onTap,
                ).graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
    )
}
