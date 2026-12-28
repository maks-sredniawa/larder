package com.maksforge.larder.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A photo's copy lives only while it is decoded. When Android ends the app meanwhile, the next start removes it. */
class ViewedCopies(
    cacheDir: File,
    scope: CoroutineScope,
) {
    private val folder = File(cacheDir, "viewed")
    private val emptied = scope.launch(Dispatchers.IO) { folder.deleteRecursively() }

    suspend fun <T> withCopy(use: suspend (File) -> T): T =
        withContext(Dispatchers.IO) {
            emptied.join()
            folder.mkdirs()
            val copy = File.createTempFile("photo", null, folder)
            try {
                use(copy)
            } finally {
                copy.delete()
            }
        }
}
