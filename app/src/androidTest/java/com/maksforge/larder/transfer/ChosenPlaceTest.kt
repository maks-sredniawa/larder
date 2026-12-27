package com.maksforge.larder.transfer

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Below Android 10 the user picks the place first, so the real name exists before the download does. */
@RunWith(AndroidJUnit4::class)
class ChosenPlaceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = AndroidPhoneFiles(context)
    private val chosen = File(context.filesDir, "chosen.txt").apply { writeText("cut off last ti") }
    private val uri = Uri.fromFile(chosen).toString()

    @After
    fun clean() {
        chosen.delete()
    }

    @Test
    fun theFileShowsOnlyWhenItIsWhole() {
        files.write(uri).use {
            it.write("hello".toByteArray())
            it.flush()
            assertEquals("", chosen.readText())
        }
        files.finishDownload(uri)
        assertEquals("hello", chosen.readText())
        assertEquals(0, partsLeft())
    }

    @Test
    fun aPlaceThatCannotBeDeletedIsLeftEmpty() {
        files.write(uri).use { it.write("hel".toByteArray()) }
        files.discard(uri)
        assertEquals("", chosen.readText())
        assertEquals(0, partsLeft())
    }

    private fun partsLeft() = File(context.cacheDir, "downloads").list().orEmpty().size
}
