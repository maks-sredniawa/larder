package com.maksforge.larder.media

import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerUnreachable
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class MediaTest {
    @Test
    fun `opens pictures, films and sound, and leaves the rest to other apps`() {
        assertEquals(MediaKind.Photo, mediaKindOf("image/heic"))
        assertEquals(MediaKind.Video, mediaKindOf("video/x-msvideo"))
        assertEquals(MediaKind.Audio, mediaKindOf("audio/mpeg"))
        assertEquals(null, mediaKindOf("application/octet-stream"))
    }

    @Test
    fun `an avi always has a picture, a phone recording may not`() {
        assertEquals(true, alwaysHasPicture("Film.AVI"))
        assertEquals(false, alwaysHasPicture("voice.3gp"))
    }

    @Test
    fun `a large photo is read at a fraction of its size`() {
        assertEquals(1, sampleSize(4096))
        assertEquals(2, sampleSize(8000))
        assertEquals(4, sampleSize(12000))
    }

    @Test
    fun `finds what went wrong under what the player wraps around it`() {
        assertEquals(Trouble.Gone, troubleOf(IOException(ServerRefusal("not-found", ""))))
        assertEquals(Trouble.Unpaired, troubleOf(IOException(ServerRefusal("not-paired", ""))))
        assertEquals(Trouble.Unreachable, troubleOf(IOException(ServerUnreachable(null))))
        assertEquals(Trouble.Unpaired, troubleOf(ServerUnreachable(null, otherKey = true)))
        assertEquals(Trouble.Other("cut off"), troubleOf(IOException(IOException("cut off"))))
    }
}
