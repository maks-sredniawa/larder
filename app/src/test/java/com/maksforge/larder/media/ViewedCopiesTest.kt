package com.maksforge.larder.media

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ViewedCopiesTest {
    @get:Rule
    val cache = TemporaryFolder()

    private fun viewed() = File(cache.root, "viewed").listFiles().orEmpty().toList()

    @Test
    fun `a copy left by an ended app is gone before the next photo is fetched`() =
        runTest {
            File(cache.newFolder("viewed"), "photo1.tmp").writeText("left")
            ViewedCopies(cache.root, this).withCopy { copy ->
                copy.writeText("new")
                assertEquals(listOf(copy), viewed())
            }
        }

    @Test
    fun `nothing stays once the photo is decoded`() =
        runTest {
            ViewedCopies(cache.root, this).withCopy { it.writeText("new") }
            assertTrue(viewed().isEmpty())
        }
}
