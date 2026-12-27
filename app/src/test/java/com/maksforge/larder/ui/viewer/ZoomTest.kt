package com.maksforge.larder.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    private val screen = Size(1000f, 2000f)
    private val wide = Size(2000f, 1000f)

    @Test
    fun `a photo that fits stays in the middle`() {
        assertEquals(Offset.Zero, keptOnScreen(Offset(300f, 300f), 1f, wide, screen))
    }

    @Test
    fun `a zoomed photo stops at its edges`() {
        assertEquals(Offset(500f, 0f), keptOnScreen(Offset(900f, 900f), 2f, wide, screen))
    }
}
