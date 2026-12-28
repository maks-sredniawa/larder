package com.maksforge.larder.ui.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundMissingTest {
    @Test
    fun `sound this phone cannot decode is missing`() {
        assertTrue(isSoundMissing(pictureDecodes = true, hasSound = true, soundDecodes = false))
    }

    @Test
    fun `sound that decodes is not`() {
        assertFalse(isSoundMissing(pictureDecodes = true, hasSound = true, soundDecodes = true))
    }

    @Test
    fun `a silent video misses nothing`() {
        assertFalse(isSoundMissing(pictureDecodes = true, hasSound = false, soundDecodes = false))
    }

    @Test
    fun `without a picture it is the whole file that cannot be played`() {
        assertFalse(isSoundMissing(pictureDecodes = false, hasSound = true, soundDecodes = false))
    }
}
