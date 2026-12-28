package com.maksforge.larder.ui.share

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import com.maksforge.larder.R
import com.maksforge.larder.transfer.AndroidPhoneFiles
import com.maksforge.larder.transfer.PickedFile
import com.maksforge.larder.transfer.TransferRunner
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** One file another app shared. [PickedFile.size] is negative while unknown. */
class SharedItem(
    val file: PickedFile,
    val open: () -> InputStream,
)

/** What an app sent through Android's share menu: files, or a text without any. */
fun sharedItems(
    context: Context,
    files: AndroidPhoneFiles,
    intent: Intent,
): List<SharedItem> {
    val uris =
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
    if (uris.isEmpty()) return listOfNotNull(sharedText(context, intent))
    val found = uris.distinct().map { it to if (mayRead(it, context.packageName)) look(files, it) else null }
    val names = TransferRunner.distinctNames(found.map { (uri, file) -> file?.name ?: nameIn(uri) })
    return found.zip(names) { (uri, file), name ->
        SharedItem(PickedFile(name, file?.size ?: -1, file?.modified)) {
            if (file == null) throw IOException("Not a file Larder may read")
            files.open(uri.toString())
        }
    }
}

/** Any app can open this screen, so it must not be talked into uploading Larder's own files. */
internal fun mayRead(
    uri: Uri,
    ownPackage: String,
) = mayRead(uri.scheme, uri.authority, ownPackage)

internal fun mayRead(
    scheme: String?,
    authority: String?,
    ownPackage: String,
) = scheme == ContentResolver.SCHEME_CONTENT &&
    authority != null &&
    !authority.substringAfter('@').startsWith(ownPackage)

/** The app that owns the file may answer with any error at all. */
private fun look(
    files: AndroidPhoneFiles,
    uri: Uri,
): PickedFile? = runCatching { files.look(uri.toString()) }.getOrNull()

private fun nameIn(uri: Uri) = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "file"

private fun sharedText(
    context: Context,
    intent: Intent,
): SharedItem? {
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.ifBlank { null } ?: return null
    val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss"))
    val fallback = context.getString(R.string.share_text_name) + " " + now
    val content = text.toByteArray()
    val name = textFileName(intent.getStringExtra(Intent.EXTRA_SUBJECT), fallback)
    return SharedItem(PickedFile(name, content.size.toLong(), System.currentTimeMillis())) { content.inputStream() }
}

private const val LONGEST_NAME = 80
private val refusedByWindows = Regex("""[\\/:*?"<>|\p{Cntrl}]+""")

/** A name any server can store, Windows included. */
internal fun textFileName(
    subject: String?,
    fallback: String,
): String {
    val clean =
        subject
            .orEmpty()
            .replace(refusedByWindows, " ")
            .replace(Regex("\\s+"), " ")
            .take(LONGEST_NAME)
            .trim(' ', '.')
    return clean.ifEmpty { fallback } + ".txt"
}
