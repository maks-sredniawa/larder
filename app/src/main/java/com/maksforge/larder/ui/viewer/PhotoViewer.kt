package com.maksforge.larder.ui.viewer

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.R
import com.maksforge.larder.media.Trouble
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.OpenedFile
import com.maksforge.larder.ui.common.onMobileData
import com.maksforge.larder.ui.common.sizeText
import kotlinx.coroutines.launch

@Composable
internal fun PhotoViewer(
    file: OpenedFile,
    onBack: () -> Unit,
    onOpenTransfers: () -> Unit,
    viewModel: PhotosViewModel = viewModel(factory = PhotosViewModel.factory(file), extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf(file.entry.name) }
    // A new pager once the folder's other photos are known, opened where the first one stood.
    key(state.entries.size) { Photos(file, state, viewModel, name, { name = it }, onBack, onOpenTransfers) }
}

@Composable
private fun Photos(
    file: OpenedFile,
    state: PhotosUiState,
    viewModel: PhotosViewModel,
    name: String,
    onName: (String) -> Unit,
    onBack: () -> Unit,
    onOpenTransfers: () -> Unit,
) {
    val entries = state.entries
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager =
        rememberPagerState(entries.indexOfFirst { it.name == name }.coerceAtLeast(0)) { entries.size }
    var before by remember { mutableStateOf(pager.currentPage) }
    var barsShown by rememberSaveable { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val current = entries[pager.currentPage.coerceIn(entries.indices)]

    LaunchedEffect(pager.currentPage) {
        val page = pager.currentPage
        val ahead = if (page < before) page - 1 else page + 1
        before = page
        zoomed = false
        onName(entries[page].name)
        viewModel.look(entries[page], entries.getOrNull(ahead)?.takeIf { !context.onMobileData() })
    }

    fun turn(by: Int): Boolean {
        val page = pager.currentPage + by
        if (page !in entries.indices) return false
        scope.launch { pager.animateScrollToPage(page) }
        return true
    }

    val trouble = (state.photos[current.name] as? Photo.Failed)?.trouble
    ViewerShell(
        file = file.copy(entry = current),
        trouble = trouble,
        server = state.server,
        controlsShown = barsShown || trouble != null || context.exploresByTouch(),
        onBack = onBack,
        onOpenTransfers = onOpenTransfers,
        controls =
            if (entries.size > 1) ({ Position(pager.currentPage + 1, entries.size, current.name) }) else null,
    ) { onDownload ->
        val next = stringResource(R.string.viewer_next_photo)
        val previous = stringResource(R.string.viewer_previous_photo)
        HorizontalPager(
            state = pager,
            key = { entries[it].name },
            pageSpacing = Spacing.base,
            userScrollEnabled = !zoomed,
            modifier =
                Modifier.fillMaxSize().semantics {
                    if (entries.size > 1) {
                        customActions =
                            listOf(
                                CustomAccessibilityAction(next) { turn(1) },
                                CustomAccessibilityAction(previous) { turn(-1) },
                            )
                    }
                },
        ) { page ->
            PhotoPage(
                entry = entries[page],
                photo = state.photos[entries[page].name] ?: Photo.Loading(total = entries[page].size),
                atRest = page == pager.currentPage,
                onZoomed = { if (page == pager.currentPage) zoomed = it },
                onTap = { barsShown = !barsShown },
                failed = {
                    TroublePane(
                        trouble = it,
                        file = file.copy(entry = entries[page]),
                        server = state.server,
                        onRetry = { viewModel.retry(entries[page]) },
                        onBack = onBack,
                        onDownload = onDownload,
                    )
                },
            )
        }
    }
}

@Composable
private fun PhotoPage(
    entry: RemoteEntry,
    photo: Photo,
    atRest: Boolean,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
    failed: @Composable (Trouble) -> Unit,
) {
    when (photo) {
        is Photo.Failed -> failed(photo.trouble)
        is Photo.Shown -> ZoomablePhoto(photo.image, entry.name, atRest, onZoomed, onTap)
        is Photo.Loading -> {
            val context = LocalContext.current
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onTap() } },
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
    }
}

/** Fits the screen at 1, where a drag turns the page. Zoomed in, a drag moves the photo. */
@Composable
private fun ZoomablePhoto(
    image: ImageBitmap,
    name: String,
    atRest: Boolean,
    onZoomed: (Boolean) -> Unit,
    onTap: () -> Unit,
) {
    var screen by remember { mutableStateOf(Size.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val description = stringResource(R.string.viewer_photo, name)

    fun place(
        newScale: Float,
        newOffset: Offset,
    ) {
        scale = newScale.coerceIn(1f, MOST_ZOOM)
        offset = keptOnScreen(newOffset, scale, Size(image.width.toFloat(), image.height.toFloat()), screen)
        onZoomed(scale > 1f)
    }

    suspend fun glide(
        toScale: Float,
        toOffset: Offset,
    ) {
        val fromScale = scale
        val fromOffset = offset
        animate(0f, 1f) { part, _ ->
            place(fromScale + (toScale - fromScale) * part, fromOffset + (toOffset - fromOffset) * part)
        }
    }

    LaunchedEffect(atRest) { if (!atRest) place(1f, Offset.Zero) }
    Image(
        bitmap = image,
        contentDescription = description,
        contentScale = ContentScale.Fit,
        modifier =
            Modifier
                .fillMaxSize()
                .onSizeChanged { screen = it.toSize() }
                .pointerInput(image) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers > 1 || (fingers == 1 && scale > 1f)) {
                                val zoom = event.calculateZoom()
                                val from = event.calculateCentroid(useCurrent = false)
                                val middle = Offset(screen.width / 2, screen.height / 2)
                                val target = (scale * zoom).coerceIn(1f, MOST_ZOOM)
                                val held = if (from == Offset.Unspecified) Offset.Zero else from - middle
                                val moved = held - (held - offset) * (target / scale) + event.calculatePan()
                                place(target, moved)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (scale > 1f && scale < BARELY_ZOOMED) scope.launch { glide(1f, Offset.Zero) }
                    }
                }.pointerInput(image) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { at ->
                            scope.launch {
                                if (scale > 1f) {
                                    glide(1f, Offset.Zero)
                                } else {
                                    val middle = Offset(screen.width / 2, screen.height / 2)
                                    glide(TAP_ZOOM, (middle - at) * (TAP_ZOOM - 1))
                                }
                            }
                        },
                    )
                }.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
    )
}

private const val MOST_ZOOM = 4f
private const val TAP_ZOOM = 2.5f
private const val BARELY_ZOOMED = 1.05f

/** As far as the photo may move at [scale] without showing more empty screen than it must. */
internal fun keptOnScreen(
    offset: Offset,
    scale: Float,
    image: Size,
    screen: Size,
): Offset {
    if (screen.isEmpty() || image.isEmpty()) return Offset.Zero
    val fit = minOf(screen.width / image.width, screen.height / image.height)
    val sideways = ((image.width * fit * scale - screen.width) / 2).coerceAtLeast(0f)
    val upDown = ((image.height * fit * scale - screen.height) / 2).coerceAtLeast(0f)
    return Offset(offset.x.coerceIn(-sideways, sideways), offset.y.coerceIn(-upDown, upDown))
}

@Composable
private fun Position(
    number: Int,
    count: Int,
    name: String,
) {
    val spoken = stringResource(R.string.viewer_photo_position, number, count, name)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(barInsets.only(WindowInsetsSides.Bottom))
                .padding(bottom = Spacing.base),
    ) {
        Surface(
            color = shade,
            shape = CircleShape,
            modifier =
                Modifier.clearAndSetSemantics {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
        ) {
            Text(
                stringResource(R.string.viewer_position, number, count),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = Spacing.snug, vertical = Spacing.hair),
            )
        }
    }
}
