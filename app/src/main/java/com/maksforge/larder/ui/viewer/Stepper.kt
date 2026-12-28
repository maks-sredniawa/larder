package com.maksforge.larder.ui.viewer

import androidx.annotation.StringRes
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import com.maksforge.larder.R
import com.maksforge.larder.theme.Spacing

@Composable
internal fun Stepper(
    number: Int,
    count: Int,
    name: String,
    onStep: (Int) -> Unit,
) {
    val spoken = stringResource(R.string.viewer_photo_position, number, count, name)
    val previous = remember { FocusRequester() }
    val next = remember { FocusRequester() }
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(barInsets.only(WindowInsetsSides.Bottom))
                .padding(bottom = Spacing.base),
    ) {
        Surface(color = shade, contentColor = MaterialTheme.colorScheme.onSurface, shape = CircleShape) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    label = R.string.viewer_previous_photo,
                    enabled = number > 1,
                    self = previous,
                    other = next,
                ) { onStep(-1) }
                Text(
                    stringResource(R.string.viewer_position, number, count),
                    style = MaterialTheme.typography.labelLarge,
                    modifier =
                        Modifier
                            .clearAndSetSemantics {
                                contentDescription = spoken
                                liveRegion = LiveRegionMode.Polite
                            }.padding(horizontal = Spacing.hair),
                )
                StepButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    label = R.string.viewer_next_photo,
                    enabled = number < count,
                    self = next,
                    other = previous,
                ) { onStep(1) }
            }
        }
    }
}

/** At the last photo the button goes out and loses the focus, which then goes to the [other] one. */
@Composable
private fun StepButton(
    icon: ImageVector,
    @StringRes label: Int,
    enabled: Boolean,
    self: FocusRequester,
    other: FocusRequester,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val wasFocused = focused
    LaunchedEffect(enabled) { if (!enabled && wasFocused) other.requestFocus() }
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactions,
        colors =
            IconButtonDefaults.iconButtonColors(
                contentColor = colors.onSurface,
                disabledContentColor = colors.outline,
            ),
        modifier = Modifier.size(48.dp).focusRequester(self),
    ) { Icon(icon, stringResource(label)) }
}
