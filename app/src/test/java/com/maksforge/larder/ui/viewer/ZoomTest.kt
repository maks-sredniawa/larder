package com.maksforge.larder.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `steps closer end at four times`() {
        val steps = generateSequence(1f) { steppedZoom(it, closer = true) }.take(6).toList()
        assertEquals(listOf(1f, 1.5f, 2.25f, 3.375f, 4f, 4f), steps)
    }

    @Test
    fun `steps away end at the whole photo`() {
        val steps = generateSequence(4f) { steppedZoom(it, closer = false) }.take(6).toList()
        assertEquals(listOf(1f, 1f), steps.takeLast(2))
        assertEquals(1f, steppedZoom(1.5f, closer = false))
    }

    @Test
    fun `looking right moves the photo left by a quarter of the screen`() =
        runTest {
            val zoom = PhotoZoom().apply { fit(wide, screen) }
            zoom.place(4f, Offset.Zero)
            zoom.look(right = 1, down = 0)
            assertEquals(Offset(-250f, 0f), zoom.offset)
        }

    @Test
    fun `looking past the edge stops there`() =
        runTest {
            val zoom = PhotoZoom().apply { fit(wide, screen) }
            zoom.place(2f, Offset.Zero)
            repeat(5) { zoom.look(right = -1, down = 1) }
            assertEquals(500f, zoom.offset.x)
            assertEquals(0f, zoom.offset.y, 0.01f)
        }

    @Test
    fun `a step keeps what is in the middle there`() =
        runTest {
            val zoom = PhotoZoom().apply { fit(wide, screen) }
            zoom.place(2f, Offset(200f, 0f))
            zoom.step(closer = true)
            assertEquals(Offset(300f, 0f), zoom.offset)
        }

    @Test
    fun `the last step away leaves the photo whole`() =
        runTest {
            val zoom = PhotoZoom().apply { fit(wide, screen) }
            zoom.step(closer = true)
            assertTrue(zoom.zoomed)
            zoom.step(closer = false)
            assertFalse(zoom.zoomed)
            assertEquals(Offset.Zero, zoom.offset)
        }

    @Test
    fun `a pinch keeps the point between the fingers under them`() {
        val zoom = PhotoZoom().apply { fit(wide, screen) }
        zoom.pinch(by = 2f, held = Offset(100f, 0f), dragged = Offset.Zero)
        assertEquals(2f, zoom.scale)
        assertEquals(Offset(-100f, 0f), zoom.offset)
    }

    @Test
    fun `nothing zooms before the photo is here`() =
        runTest {
            val zoom = PhotoZoom()
            zoom.step(closer = true)
            assertFalse(zoom.zoomed)
        }
}
