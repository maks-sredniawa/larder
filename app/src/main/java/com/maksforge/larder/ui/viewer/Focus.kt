package com.maksforge.larder.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maksforge.larder.R
import com.maksforge.larder.theme.Spacing

private val LINE = 2.dp

internal val usesKeyboard: Boolean
    @Composable get() = LocalInputModeManager.current.inputMode == InputMode.Keyboard

/** Drawn outside the bounds, so nothing moves when it appears. The dark line keeps it visible on a white photo. */
@Composable
internal fun Modifier.focusRing(
    focused: Boolean,
    shape: Shape,
    gap: Dp = 2.dp,
): Modifier {
    if (!focused || !usesKeyboard) return this
    val light = MaterialTheme.colorScheme.onSurface
    val dark = MaterialTheme.colorScheme.scrim
    return drawWithContent {
        drawContent()
        line(shape, light, gap)
        line(shape, dark, gap + LINE)
    }
}

private fun DrawScope.line(
    shape: Shape,
    color: Color,
    gap: Dp,
) {
    val out = (gap + LINE / 2).toPx()
    val outline = shape.createOutline(Size(size.width + out * 2, size.height + out * 2), layoutDirection, this)
    translate(-out, -out) { drawOutline(outline, color, style = Stroke(LINE.toPx())) }
}

/** The ring of a photo or a picture that fills the screen, clear of the system bars. */
@Composable
internal fun ScreenFocusRing(focused: Boolean) =
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(barInsets)
            .padding(Spacing.hair + LINE * 2)
            .focusRing(focused, MaterialTheme.shapes.medium, gap = 0.dp),
    )

internal val KeyEvent.isPress: Boolean
    get() = key == Key.Enter || key == Key.NumPadEnter || key == Key.Spacebar || key == Key.DirectionCenter

/** The tap that shows or hides the controls, for a switch. With touch exploration they never hide. */
@Composable
internal fun Modifier.controlsToggle(
    name: String,
    onToggle: () -> Unit,
): Modifier {
    if (LocalContext.current.exploresByTouch()) return this
    val label = stringResource(R.string.viewer_show_hide)
    return semantics {
        contentDescription = name
        onClick(label) {
            onToggle()
            true
        }
    }
}
