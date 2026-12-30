package com.maksforge.larder.backup

import java.io.File

/** What one server already has, a line per photo (ADR-0010). */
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

    /** Of all that was ever uploaded, whatever became of it on the phone since. */
    @Synchronized
    fun bytes() = keys.sumOf { it.substringBefore(' ').toLongOrNull() ?: 0 }

    @Synchronized
    fun add(photo: Photo) {
        if (!keys.add(photo.key)) return
        file.parentFile?.mkdirs()
        file.appendText(photo.key + "\n")
    }

    @Synchronized
    fun forget() {
        keys.clear()
        file.delete()
    }
}
