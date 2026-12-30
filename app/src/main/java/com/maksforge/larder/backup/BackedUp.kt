package com.maksforge.larder.backup

import java.io.File

/**
 * What one server already has, a line per photo, so that a photo moved or deleted on the computer is not uploaded
 * again. Losing it costs only that: [PhotoBackup] also looks at what is in the folder. Lines are only ever added,
 * because rewriting a list of thousands after every photo would cost more than the upload.
 */
class BackedUp(
    private val file: File,
) {
    private val keys: MutableSet<String> by lazy {
        if (!file.exists()) return@lazy mutableSetOf()
        val text = file.readText()
        if (text.isNotEmpty() && !text.endsWith('\n')) file.appendText("\n")
        text.lineSequence().filterTo(mutableSetOf()) { it.isNotEmpty() }
    }

    @Synchronized
    operator fun contains(photo: Photo) = photo.key in keys

    @Synchronized
    fun add(photo: Photo) {
        if (!keys.add(photo.key)) return
        file.parentFile?.mkdirs()
        file.appendText(photo.key + "\n")
    }
}
