package com.maksforge.larder.transfer

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** Below Android 10 the user picks the place first, so the real name exists before the download does. */
@RunWith(AndroidJUnit4::class)
class ChosenPlaceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = AndroidPhoneFiles(context)
    private val chosen = File(context.filesDir, "chosen.txt").apply { writeText("the old file") }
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
            assertEquals("the old file", chosen.readText())
        }
        files.finishDownload(uri)
        assertEquals("hello", chosen.readText())
        assertEquals(0, partsLeft())
    }

    @Test
    fun aDownloadThatFailsKeepsTheFileItWasToReplace() {
        files.write(uri).use { it.write("hel".toByteArray()) }
        val part = File(context.cacheDir, "downloads").listFiles()!!.single()
        File(part.path + ".old.part").writeText("the o")
        files.discard(uri)
        assertEquals("the old file", chosen.readText())
        assertEquals(0, partsLeft())
    }

    @Test
    fun aFileCutOffWhileItWasReplacedComesBack() {
        files.write(uri).use { it.write("hello".toByteArray()) }
        val part = File(context.cacheDir, "downloads").listFiles()!!.single()
        File(part.path + ".old").writeText("the old file")
        chosen.writeText("hel")
        files.discard(uri)
        assertEquals("the old file", chosen.readText())
        assertEquals(0, partsLeft())
    }

    @Test
    fun aHalfMadeCopyOfTheOldFileIsNeverPutBack() {
        files.write(uri).use { it.write("hello".toByteArray()) }
        val part = File(context.cacheDir, "downloads").listFiles()!!.single()
        File(part.path + ".old.part").writeText("the o")
        files.finishDownload(uri)
        assertEquals("hello", chosen.readText())
        assertEquals(0, partsLeft())
    }

    @Test
    fun aPlaceThatCannotBeReadLosesNothing() {
        files.write(uri).use { it.write("hello".toByteArray()) }
        chosen.setReadable(false)
        assertThrows(IOException::class.java) { files.finishDownload(uri) }
        chosen.setReadable(true)
        assertEquals("the old file", chosen.readText())
        assertEquals(0, partsLeft())
    }

    private fun partsLeft() = File(context.cacheDir, "downloads").list().orEmpty().size
}
