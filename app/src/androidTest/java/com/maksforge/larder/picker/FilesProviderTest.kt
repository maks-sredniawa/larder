package com.maksforge.larder.picker

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maksforge.larder.MainApplication
import com.maksforge.larder.demo.DEMO_ID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException

@RunWith(AndroidJUnit4::class)
class FilesProviderTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MainApplication
    private val resolver = app.contentResolver
    private val authority = "${app.packageName}.files"

    @Before
    fun startDemo() =
        runBlocking {
            app.preferences.setInFilePicker(true)
            assertTrue(app.container.startDemo())
        }

    @After
    fun leaveDemo() =
        runBlocking {
            app.preferences.setInFilePicker(true)
            app.container.leaveDemo()
        }

    private fun names(
        uri: Uri,
        column: String,
    ): List<String> =
        resolver.query(uri, null, null, null, null)!!.use { cursor ->
            generateSequence {
                if (cursor.moveToNext()) {
                    cursor.getString(
                        cursor.getColumnIndexOrThrow(column),
                    )
                } else {
                    null
                }
            }.toList()
        }

    private fun roots() = names(DocumentsContract.buildRootsUri(authority), Root.COLUMN_ROOT_ID)

    private fun children(id: String) =
        names(DocumentsContract.buildChildDocumentsUri(authority, id), Document.COLUMN_DOCUMENT_ID)

    private fun document(id: String) = DocumentsContract.buildDocumentUri(authority, id)

    private fun isFolder(id: String) = names(document(id), Document.COLUMN_MIME_TYPE).single() == Document.MIME_TYPE_DIR

    private fun aFile(folder: String = DEMO_ID): String {
        val (folders, files) = children(folder).partition(::isFolder)
        return files.firstOrNull() ?: folders.firstNotNullOf { aFile(it) }
    }

    private suspend fun bytes(id: String): ByteArray {
        val path = requireNotNull(DocumentId.parse(id)).path
        val size =
            app.container.servers
                .connect(DEMO_ID)!!
                .open(path, 0)
                .use { it.length }
        val whole = ByteArrayOutputStream(size.toInt())
        app.container.servers
            .connect(DEMO_ID)!!
            .download(path, whole) { _, _ -> }
        return whole.toByteArray()
    }

    @Test
    fun aFileIsFoundAndReadFromAnyPlace() {
        assertEquals(listOf(DEMO_ID), roots())
        val id = aFile()
        val whole = runBlocking { bytes(id) }
        assertArrayEquals(whole, resolver.openInputStream(document(id))!!.use { it.readBytes() })

        resolver.openFileDescriptor(document(id), "r")!!.use { file ->
            assertEquals(whole.size.toLong(), file.statSize)
            val from = whole.size / 2
            Os.lseek(file.fileDescriptor, from.toLong(), OsConstants.SEEK_SET)
            val rest = ParcelFileDescriptor.AutoCloseInputStream(file.dup()).use { it.readBytes() }
            assertArrayEquals(whole.copyOfRange(from, whole.size), rest)
        }
    }

    @Test
    fun switchedOffNothingIsListedAndNothingOpens() {
        val id = aFile()
        runBlocking { app.preferences.setInFilePicker(false) }
        assertEquals(emptyList<String>(), roots())
        assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(document(id), "r") }
    }

    @Test
    fun aServerThatIsGoneTakesItsFilesAlong() {
        val id = aFile()
        runBlocking { app.container.leaveDemo() }
        assertEquals(emptyList<String>(), roots())
        assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(document(id), "r") }
    }

    @Test
    fun nothingIsLentToWriteAndNothingOutsideItsFolder() {
        assertThrows(Exception::class.java) { resolver.openFileDescriptor(document(aFile()), "w") }
        assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(document("$DEMO_ID/.."), "r") }
        assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(document(DEMO_ID), "r") }
    }

    @Test
    fun theFileCarriesTheDateItIsListedWith() {
        val id = aFile()
        val listed = names(document(id), Document.COLUMN_LAST_MODIFIED).single().toLong()
        resolver.openFileDescriptor(document(id), "r")!!.use { file ->
            assertEquals(listed / 1000, Os.fstat(file.fileDescriptor).st_mtime)
        }
    }

    @Test
    fun eachReaderHasItsOwnPlaceAndNoCopyIsLeftBehind() {
        val uri = document(aFile())
        resolver.openFileDescriptor(uri, "r")!!.use { first ->
            Os.lseek(first.fileDescriptor, 1, OsConstants.SEEK_SET)
            resolver.openFileDescriptor(uri, "r")!!.use { second ->
                assertEquals(0L, Os.lseek(second.fileDescriptor, 0, OsConstants.SEEK_CUR))
            }
        }
        assertEquals(emptyList<String>(), app.cacheDir.list()!!.filter { it.startsWith("lent") })
    }

    @Test
    fun aVideoIsReadFromAnyPlaceAndListedWithoutADate() {
        val id = children("$DEMO_ID/Videos").first()
        assertEquals(emptyList<String>(), names(document(id), Document.COLUMN_LAST_MODIFIED))
        val whole = runBlocking { bytes(id) }
        resolver.openFileDescriptor(document(id), "r")!!.use { file ->
            assertEquals(whole.size.toLong(), file.statSize)
            for (from in listOf(whole.size / 2, 0)) {
                Os.lseek(file.fileDescriptor, from.toLong(), OsConstants.SEEK_SET)
                val rest = ParcelFileDescriptor.AutoCloseInputStream(file.dup()).use { it.readBytes() }
                assertArrayEquals(whole.copyOfRange(from, whole.size), rest)
            }
        }
    }
}
