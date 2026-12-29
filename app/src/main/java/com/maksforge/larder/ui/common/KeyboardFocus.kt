package com.maksforge.larder.ui.common

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

internal val usesKeyboard: Boolean
    @Composable get() = LocalInputModeManager.current.inputMode == InputMode.Keyboard

private class FocusKeeper {
    val requester = FocusRequester()
    var focused = false
    var owed = true
    private var shown: Any? = null

    fun changesTo(next: Any?) {
        if (next != shown && focused) owed = true
        shown = next
    }
}

/**
 * Puts a keyboard's focus on the first control when a change of what is [shown] removes the focused one. Android itself
 * would move it to the first control of the window, so where it was has to be read before the change.
 */
@Composable
internal fun Modifier.keepsKeyboardFocus(shown: Any?): Modifier {
    val keeper = remember { FocusKeeper() }
    val keyboard = usesKeyboard
    keeper.changesTo(shown)
    LaunchedEffect(shown) {
        withFrameNanos { }
        if (keyboard && keeper.owed && !keeper.focused) keeper.requester.requestFocus()
        keeper.owed = false
    }
    return onFocusChanged { keeper.focused = it.hasFocus }.focusRequester(keeper.requester).focusGroup()
}
