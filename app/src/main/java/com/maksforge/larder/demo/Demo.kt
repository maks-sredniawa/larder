package com.maksforge.larder.demo

import com.maksforge.larder.backup.Photo
import com.maksforge.larder.server.PairedServer

/** The demo takes a server's place, and never exists beside a paired one (ADR-0011). */
const val DEMO_ID = "demo"

const val DEMO_BACKUP_BYTES = 50_000_000L

val PairedServer.isDemo get() = id == DEMO_ID

fun demoEntry(
    name: String,
    phoneName: String,
) = PairedServer(id = DEMO_ID, name = name, keyHash = DEMO_ID, addresses = emptyList(), phoneName = phoneName)

/** What the demo's photo backup may copy: all it has already, and the newest that still fit in [limit]. */
internal fun fitInDemo(
    photos: List<Photo>,
    had: (Photo) -> Boolean,
    limit: Long = DEMO_BACKUP_BYTES,
): List<Photo> {
    var room = limit - photos.filter(had).sumOf { it.size }
    return photos.filter { photo ->
        if (had(photo)) return@filter true
        val fits = photo.size <= room
        if (fits) room -= photo.size
        fits
    }
}
