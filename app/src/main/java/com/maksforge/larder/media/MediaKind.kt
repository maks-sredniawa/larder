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
