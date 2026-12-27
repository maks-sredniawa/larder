package com.maksforge.larder.media

import androidx.media3.common.PlaybackException
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerUnreachable

/** Why a file could not be shown. */
sealed interface Trouble {
    data object Unreachable : Trouble

    data object Gone : Trouble

    /** This phone has no decoder for it, so trying again cannot help. */
    data object Unsupported : Trouble

    /** The server no longer knows this phone, or another one answers. The file list says which. */
    data object Unpaired : Trouble

    data class Other(
        val details: String,
    ) : Trouble
}

fun troubleOf(error: Throwable): Trouble {
    val causes = generateSequence(error) { it.cause }.toList()
    causes.firstNotNullOfOrNull { it as? ServerRefusal }?.let {
        return when (it.code) {
            "not-found" -> Trouble.Gone
            "not-paired" -> Trouble.Unpaired
            else -> Trouble.Other(it.message.orEmpty())
        }
    }
    causes.firstNotNullOfOrNull { it as? ServerUnreachable }?.let {
        return if (it.otherKey) Trouble.Unpaired else Trouble.Unreachable
    }
    if (error is PlaybackException && error.isAboutFormat()) return Trouble.Unsupported
    return Trouble.Other(causes.last().let { it.message ?: it.javaClass.simpleName })
}

private fun PlaybackException.isAboutFormat() = errorCode in FIRST_FORMAT_ERROR..LAST_FORMAT_ERROR

private const val FIRST_FORMAT_ERROR = PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
private const val LAST_FORMAT_ERROR = PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
