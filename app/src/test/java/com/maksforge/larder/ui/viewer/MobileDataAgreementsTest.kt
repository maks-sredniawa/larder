package com.maksforge.larder.ui.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileDataAgreementsTest {
    private var onMobileData = true
    private val agreements = MobileDataAgreements { size -> onMobileData && size > 50 }

    @Test
    fun `a photo that costs nothing much is just shown`() {
        assertFalse(agreements.asksFirst("small.jpg", 50))
    }

    @Test
    fun `a large photo asks until it is agreed to`() {
        assertTrue(agreements.asksFirst("large.tiff", 51))
        agreements.agree("large.tiff")
        assertFalse(agreements.asksFirst("large.tiff", 51))
    }

    @Test
    fun `agreeing to one photo leaves the others asking`() {
        agreements.agree("large.tiff")
        assertTrue(agreements.asksFirst("other.tiff", 51))
    }

    @Test
    fun `nothing asks once the phone is on Wi-Fi`() {
        onMobileData = false
        assertFalse(agreements.asksFirst("large.tiff", 51))
    }
}
