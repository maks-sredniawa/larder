package com.maksforge.larder.picker

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class CopiesTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val copies = Copies(folder, scope)
    private val bytes = ByteArray(1000) { it.toByte() }
    private var fetched = 0

    @After
    fun end() = scope.cancel()

    private fun lend(key: Copies.Key) =
        runBlocking {
            copies.lend(key) {
                fetched++
                it.write(bytes)
            }
        }

    @Test
    fun aFileWithoutADateIsLentWithoutOne() {
        lend(Copies.Key("a", 1000, modified = 0)).use { assertEquals(0L, Os.fstat(it.fileDescriptor).st_mtime) }
    }

    @Test
    fun theSameFileIsFetchedOnceAndAChangedOneAgain() {
        lend(Copies.Key("a", 1000, modified = 5_000)).close()
        lend(Copies.Key("a", 1000, modified = 5_000)).close()
        assertEquals(1, fetched)
        lend(Copies.Key("a", 1000, modified = 6_000)).close()
        assertEquals(2, fetched)
    }

    @Test
    fun aCopyOfAnotherSizeIsNotLent() {
        assertThrows(IOException::class.java) { lend(Copies.Key("a", 1001, modified = 5_000)) }
    }
}
