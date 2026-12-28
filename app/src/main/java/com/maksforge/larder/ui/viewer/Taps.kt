package com.maksforge.larder.ui.viewer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** Compose calls it a tap wherever the finger lifts, so a swipe from the screen's edge would be one too. */
@Composable
internal fun Modifier.onTap(
    onDoubleTap: ((Offset) -> Unit)? = null,
    onTap: () -> Unit,
): Modifier {
    var moved by remember { mutableStateOf(false) }
    val tap by rememberUpdatedState(onTap)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    return this
        .pointerInput(Unit) {
            awaitEachGesture {
                val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                moved = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { (it.position - start).getDistance() > viewConfiguration.touchSlop }) {
                        moved =
                            true
                    }
                } while (event.changes.any { it.pressed })
            }
        }.pointerInput(onDoubleTap != null) {
            detectTapGestures(
                onTap = { if (!moved) tap() },
                onDoubleTap = if (doubleTap == null) null else ({ at -> if (!moved) doubleTap?.invoke(at) }),
            )
        }
}
