package com.maksforge.larder.demo

import android.content.res.AssetManager
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

private const val SAMPLES = "demo"

/** Copies what art/make-demo-files.py made. Its list says when each file was "taken", which an asset cannot. */
internal fun copySamples(
    assets: AssetManager,
    folder: File,
) {
    val list = assets.open("$SAMPLES/list.txt").bufferedReader().use { it.readLines() }
    for (line in list.filter { it.isNotBlank() }) {
        val (taken, path) = line.split(' ', limit = 2)
        val file = File(folder, path)
        file.parentFile?.mkdirs()
        assets.open("$SAMPLES/files/$path").use { sample -> file.outputStream().use(sample::copyTo) }
        file.setLastModified(
            LocalDateTime
                .parse(taken)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli(),
        )
    }
    folder.walkBottomUp().filter { it.isDirectory }.forEach { it.setLastModified(it.newestInside()) }
}

private fun File.newestInside() = listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: lastModified()
