package com.maksforge.larder.ui.share

import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.ui.common.Pane
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadTargetTest {
    private val shown = listOf("Photos", "2026")

    private fun checked(
        pane: Pane,
        folder: List<String> = shown,
    ) = Place(PairedServer("id", "PC", "key", listOf("h:1")), folder, pane)

    @Test
    fun `uploads to the folder shown, also while its server is out of reach`() {
        for (pane in listOf(Pane.Listing(emptyList()), Pane.Unreachable, Pane.Problem("odd"))) {
            assertEquals(checked(pane), uploadTarget(shown, checked(pane)))
        }
    }

    @Test
    fun `uploads nothing when the folder shown is gone`() {
        val parent = checked(Pane.Listing(emptyList()), shown.dropLast(1))
        assertEquals(null, uploadTarget(shown, parent))
        assertEquals(parent, uploadTarget(parent.folder, parent))
    }

    @Test
    fun `uploads nothing to a server that refuses this phone`() {
        assertEquals(null, uploadTarget(shown, checked(Pane.Revoked)))
        assertEquals(null, uploadTarget(shown, checked(Pane.OtherKey)))
        assertEquals(null, uploadTarget(shown, null))
    }
}
