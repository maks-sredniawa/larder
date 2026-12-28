package com.maksforge.larder.media

import com.maksforge.larder.transfer.mimeTypeOf

/** What Larder can open by itself. Whether this phone can decode it shows only when it tries. */
enum class MediaKind { Photo, Video, Audio }

fun mediaKind(name: String): MediaKind? = mediaKindOf(mimeTypeOf(name))

internal fun mediaKindOf(mimeType: String): MediaKind? =
    when (mimeType.substringBefore('/')) {
        "image" -> MediaKind.Photo
        "video" -> MediaKind.Video
        "audio" -> MediaKind.Audio
        else -> null
    }

/** The player leaves out a picture it does not know. Other video files may truly hold only sound, an AVI does not. */
fun alwaysHasPicture(name: String) = name.endsWith(".avi", ignoreCase = true)
