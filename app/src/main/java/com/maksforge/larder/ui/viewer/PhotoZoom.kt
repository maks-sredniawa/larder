package com.maksforge.larder.ui.viewer

import androidx.compose.animation.core.animate
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** How close the photo is, and how far it is moved from the middle of the screen. */
@Stable
internal class PhotoZoom {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    private var image = Size.Zero
    private var screen = Size.Zero
    private val moves = MutatorMutex()

    val zoomed get() = scale > 1f
    val closest get() = scale >= MOST_ZOOM
    val middle get() = Offset(screen.width / 2, screen.height / 2)

    fun fit(
        newImage: Size,
        newScreen: Size,
    ) {
        image = newImage
        screen = newScreen
        place(scale, offset)
    }

    fun place(
        newScale: Float,
        newOffset: Offset,
    ) {
        scale = if (image.isEmpty()) 1f else newScale.coerceIn(1f, MOST_ZOOM)
        offset = keptOnScreen(newOffset, scale, image, screen)
    }

    /** The point [held] between the fingers, measured from the middle of the screen, stays under them. */
    fun pinch(
        by: Float,
        held: Offset,
        dragged: Offset,
    ) {
        val target = (scale * by).coerceIn(1f, MOST_ZOOM)
        place(target, held - (held - offset) * (target / scale) + dragged)
    }

    /** Closer to the point [at], or back to the whole photo. */
    suspend fun toggle(at: Offset = middle) =
        if (zoomed) glide(1f, Offset.Zero) else glide(TAP_ZOOM, (middle - at) * (TAP_ZOOM - 1))

    suspend fun settle() {
        if (zoomed && scale < BARELY_ZOOMED) glide(1f, Offset.Zero)
    }

    suspend fun step(closer: Boolean) =
        moves.mutate {
            val target = steppedZoom(scale, closer)
            place(target, offset * (target / scale))
        }

    /** Looks further [right] and [down], in quarters of the screen. */
    suspend fun look(
        right: Int,
        down: Int,
    ) = moves.mutate { place(scale, offset - Offset(right * screen.width / 4, down * screen.height / 4)) }

    private suspend fun glide(
        toScale: Float,
        toOffset: Offset,
    ) = moves.mutate {
        val fromScale = scale
        val fromOffset = offset
        animate(0f, 1f) { part, _ ->
            place(fromScale + (toScale - fromScale) * part, fromOffset + (toOffset - fromOffset) * part)
        }
        place(toScale, toOffset)
    }
}

private const val MOST_ZOOM = 4f
private const val TAP_ZOOM = 2.5f
private const val BARELY_ZOOMED = 1.05f
private const val ZOOM_STEP = 1.5f

internal fun steppedZoom(
    scale: Float,
    closer: Boolean,
): Float {
    val target = if (closer) scale * ZOOM_STEP else scale / ZOOM_STEP
    return if (target < BARELY_ZOOMED) 1f else target.coerceAtMost(MOST_ZOOM)
}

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
