package com.maksforge.larder.backup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import java.io.IOException
import java.io.InputStream
import java.text.Collator
import java.util.concurrent.TimeUnit

data class Album(
    val id: String,
    val name: String,
    val count: Int,
    val isCamera: Boolean,
)

/** [modified] and [added] are in seconds, as Android keeps them, and [taken] in milliseconds. */
data class Photo(
    val uri: String,
    val name: String,
    val size: Long,
    val modified: Long,
    val taken: Long,
    val added: Long = modified,
) {
    /** Not the phone's own number for it, which changes when Android rebuilds its library. */
    val key = "$size $modified ${name.replace('\n', ' ')}"
}

enum class LibraryAccess { None, Selected, Full }

interface PhotoLibrary {
    fun access(): LibraryAccess

    fun albums(): List<Album>

    fun cameraAlbums(): Set<String>

    /** Newest first. */
    fun photos(albums: Set<String>): List<Photo>

    /** The original, with the place it was taken. */
    fun open(uri: String): InputStream
}

class AndroidPhotoLibrary(
    private val context: Context,
) : PhotoLibrary {
    private val resolver = context.contentResolver

    override fun access(): LibraryAccess {
        val seesOriginals =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || holds(Manifest.permission.ACCESS_MEDIA_LOCATION)
        return when {
            !seesOriginals -> LibraryAccess.None
            readPermissions.all(::holds) -> LibraryAccess.Full
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                holds(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> LibraryAccess.Selected
            else -> LibraryAccess.None
        }
    }

    private fun holds(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    override fun albums(): List<Album> {
        val found = LinkedHashMap<String, Album>()
        val paths = mutableMapOf<String, String>()
        for (collection in COLLECTIONS) {
            resolver.query(collection, arrayOf(BUCKET_ID, BUCKET_NAME, PATH), null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val path = paths.getOrPut(id) { cursor.getString(2).orEmpty().substringBeforeLast('/') }
                    // An SD card has a camera album of its own.
                    val isCamera = id == CAMERA || path.endsWith(CAMERA_PATH, ignoreCase = true)
                    val known = found[id] ?: Album(id, cursor.getString(1).orEmpty(), 0, isCamera)
                    found[id] = known.copy(count = known.count + 1)
                }
            }
        }
        return told(found.values.toList(), paths)
            .sortedWith(compareByDescending<Album> { it.isCamera }.thenBy(Collator.getInstance()) { it.name })
    }

    /** Says that something was added, changed or deleted, not what. */
    fun changes(): Flow<Unit> =
        callbackFlow {
            val observer =
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) {
                        trySend(Unit)
                    }
                }
            COLLECTIONS.forEach { resolver.registerContentObserver(it, true, observer) }
            awaitClose { resolver.unregisterContentObserver(observer) }
        }.conflate()

    override fun cameraAlbums() = albums().filter { it.isCamera }.map { it.id }.toSet() + CAMERA

    override fun photos(albums: Set<String>): List<Photo> {
        if (albums.isEmpty()) return emptyList()
        val found = mutableListOf<Photo>()
        for (collection in COLLECTIONS) {
            val columns =
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.DATE_MODIFIED,
                    DATE_TAKEN,
                    BUCKET_ID,
                    MediaStore.MediaColumns.DATE_ADDED,
                )
            resolver.query(collection, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(5) !in albums) continue
                    val size = cursor.getLong(2)
                    if (size <= 0) continue
                    val modified = cursor.getLong(3)
                    found +=
                        Photo(
                            uri = Uri.withAppendedPath(collection, cursor.getLong(0).toString()).toString(),
                            name = cursor.getString(1) ?: continue,
                            size = size,
                            modified = modified,
                            taken = cursor.getLong(4).takeIf { it > 0 } ?: TimeUnit.SECONDS.toMillis(modified),
                            added = cursor.getLong(6),
                        )
                }
            }
        }
        return found.sortedByDescending { it.taken }
    }

    /** Android 10 and newer blank the place, and 12 and newer may convert a video, unless told otherwise. */
    override fun open(uri: String): InputStream {
        val photo = uri.toUri()
        val original =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.setRequireOriginal(photo) else photo
        val stream =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val asIs = Bundle().apply { putBoolean(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT, true) }
                resolver.openTypedAssetFileDescriptor(original, "*/*", asIs)?.createInputStream()
            } else {
                resolver.openInputStream(original)
            }
        return stream ?: throw IOException("The photo cannot be opened")
    }

    companion object {
        private val COLLECTIONS =
            listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)

        // The same columns for both, and older than the common names MediaColumns gives them from Android 10 on.
        private const val BUCKET_ID = MediaStore.Images.ImageColumns.BUCKET_ID
        private const val BUCKET_NAME = MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME
        private const val DATE_TAKEN = MediaStore.Images.ImageColumns.DATE_TAKEN

        private const val PATH = MediaStore.MediaColumns.DATA
        private const val CAMERA_PATH = "/DCIM/Camera"

        /** Android numbers an album by its path, so the camera's is known before the first photo is taken. */
        val CAMERA = "/storage/emulated/0/DCIM/Camera".lowercase().hashCode().toString()

        /** Two albums may share a name, and one may have none. Their paths tell them apart. */
        internal fun told(
            albums: List<Album>,
            paths: Map<String, String>,
        ): List<Album> {
            val uses = albums.groupingBy { it.name }.eachCount()
            return albums.map {
                val path = paths[it.id].orEmpty()
                when {
                    it.name.isBlank() || path.endsWith("/emulated/0") -> it.copy(name = path)
                    uses.getValue(it.name) > 1 -> it.copy(name = "${it.name} ($path)")
                    else -> it
                }
            }
        }

        private val readPermissions =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            } else {
                listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }

        /** All asked for in one go, which Android shows as one question. */
        val permissions: List<String> =
            buildList {
                addAll(readPermissions)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACCESS_MEDIA_LOCATION)
            }
    }
}
