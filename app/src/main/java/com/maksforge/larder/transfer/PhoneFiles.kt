package com.maksforge.larder.transfer

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

data class PickedFile(
    val name: String,
    val size: Long,
    val modified: Long?,
)

/** The phone's side of a transfer. */
interface PhoneFiles {
    fun describe(uri: String): PickedFile

    fun open(uri: String): InputStream

    /** A new file in Downloads, for when the user did not choose a place. */
    fun createDownload(name: String): String

    /** What is written shows at [uri] only after [finishDownload]. */
    fun write(uri: String): OutputStream

    fun finishDownload(uri: String)

    fun discard(uri: String)
}

fun mimeTypeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"

/** Asks where to save a file by its name, with its real type: the picker adds " (1)" after the ending of any other. */
class CreateFile : ActivityResultContract<String, Uri?>() {
    override fun createIntent(
        context: Context,
        input: String,
    ): Intent = CreateDocument(mimeTypeOf(input)).createIntent(context, input)

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): Uri? = intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

class AndroidPhoneFiles(
    context: Context,
) : PhoneFiles {
    private val resolver = context.contentResolver

    private val parts = File(context.cacheDir, "downloads")

    /** Not the cache: while a file is being replaced this holds its only whole copy, and Android may empty the cache. */
    private val replaced = File(context.noBackupFilesDir, "replaced")

    /** Without this the grant dies with the process, and a resumed upload could not read its file. */
    fun keepAccess(uri: Uri) = keep(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun keepPlace(uri: Uri) = keep(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    private fun keep(
        uri: Uri,
        access: Int,
    ) {
        runCatching { resolver.takePersistableUriPermission(uri, access) }
    }

    override fun describe(uri: String): PickedFile {
        val file = look(uri)
        return if (file.size < 0) file.copy(size = open(uri).use(::count)) else file
    }

    /** Without reading the file, so its size is negative when the app that owns it does not say. */
    fun look(uri: String): PickedFile {
        var name: String? = null
        var size = -1L
        var modified: Long? = null
        resolver.query(uri.toUri(), null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use

            fun <T> read(
                column: String,
                get: (Int) -> T,
            ): T? = cursor.getColumnIndex(column).takeIf { it >= 0 && !cursor.isNull(it) }?.let(get)
            name = read(OpenableColumns.DISPLAY_NAME, cursor::getString)
            size = read(OpenableColumns.SIZE, cursor::getLong) ?: -1
            modified = read(MediaStore.MediaColumns.DATE_TAKEN, cursor::getLong)
                ?: read(DocumentsContract.Document.COLUMN_LAST_MODIFIED, cursor::getLong)
        }
        return PickedFile(name?.replace('/', '_')?.ifBlank { null } ?: "file", size, modified)
    }

    override fun open(uri: String): InputStream =
        resolver.openInputStream(uri.toUri()) ?: throw IOException("The file cannot be opened")

    override fun createDownload(name: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return createInDownloads(name)
        error("Before Android 10 the user picks the place")
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createInDownloads(name: String): String {
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeTypeOf(name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val created = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        return (created ?: throw IOException("Downloads refused the file")).toString()
    }

    override fun write(uri: String): OutputStream {
        if (isMediaStore(uri)) return overwrite(uri)
        putBack(uri)
        parts.mkdirs()
        return partOf(uri).outputStream()
    }

    override fun finishDownload(uri: String) {
        if (isMediaStore(uri)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val shown = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri.toUri(), shown, null, null)
            }
            return
        }
        val part = partOf(uri)
        val old = oldOf(uri)
        try {
            if (!old.exists()) setAside(uri, old)
            fill(uri, part)
            old.delete()
        } catch (e: Throwable) {
            putBack(uri)
            throw e
        } finally {
            part.delete()
        }
    }

    override fun discard(uri: String) {
        if (isMediaStore(uri)) {
            runCatching { resolver.delete(uri.toUri(), null, null) }
            return
        }
        partOf(uri).delete()
        halfOf(oldOf(uri)).delete()
        putBack(uri)
        val placeholder = runCatching { open(uri).use { it.read() < 0 } }.getOrDefault(false)
        if (placeholder) runCatching { DocumentsContract.deleteDocument(resolver, uri.toUri()) }
    }

    /** The user may have chosen to replace a file. [old] gets its name only once it is a whole copy. */
    private fun setAside(
        uri: String,
        old: File,
    ) {
        val copy = halfOf(old)
        replaced.mkdirs()
        try {
            open(uri).use { place -> copy.outputStream().use(place::copyTo) }
            if (!copy.renameTo(old)) throw IOException("The old file cannot be kept")
        } finally {
            copy.delete()
        }
    }

    private fun putBack(uri: String) {
        val old = oldOf(uri)
        if (!old.exists()) return
        runCatching { fill(uri, old) }.onSuccess { old.delete() }
    }

    private fun fill(
        uri: String,
        content: File,
    ) = overwrite(uri).use { place -> content.inputStream().use { it.copyTo(place) } }

    private fun overwrite(uri: String): OutputStream =
        resolver.openOutputStream(uri.toUri(), "wt") ?: throw IOException("The file cannot be written")

    private fun partOf(uri: String) = File(parts, UUID.nameUUIDFromBytes(uri.toByteArray()).toString())

    private fun halfOf(old: File) = File(old.path + ".part")

    private fun oldOf(uri: String) = File(replaced, partOf(uri).name + ".old")

    private fun isMediaStore(uri: String) = uri.toUri().authority == MediaStore.AUTHORITY

    private fun count(stream: InputStream): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) return total
            total += read
        }
    }
}
