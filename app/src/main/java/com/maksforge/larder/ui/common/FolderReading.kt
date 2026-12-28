package com.maksforge.larder.ui.common

import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.server.ServerUnreachable
import com.maksforge.larder.server.Servers
import java.io.IOException

sealed interface Pane {
    data object Loading : Pane

    data class Listing(
        val entries: List<RemoteEntry>,
    ) : Pane

    data object Unreachable : Pane

    data object Revoked : Pane

    data object OtherKey : Pane

    data class Problem(
        val message: String,
    ) : Pane
}

enum class FolderProblem { Taken, NotAllowed, Failed }

data class FolderReading(
    /** The nearest parent that is still there, when the folder asked for is gone. */
    val folder: List<String>,
    val pane: Pane,
    val status: ServerStatus? = null,
)

suspend fun Servers.read(
    serverId: String,
    folder: List<String>,
): FolderReading {
    val api = connect(serverId) ?: return FolderReading(folder, Pane.Revoked)
    return try {
        val entries = api.list(folder)
        val status = api.status()
        book.markReached(serverId, System.currentTimeMillis())
        FolderReading(folder, Pane.Listing(entries), status)
    } catch (e: ServerRefusal) {
        when (e.code) {
            "not-paired" -> FolderReading(folder, Pane.Revoked)
            "not-found" if folder.isNotEmpty() -> read(serverId, folder.dropLast(1))
            else -> FolderReading(folder, Pane.Problem(e.message.orEmpty()))
        }
    } catch (e: ServerUnreachable) {
        FolderReading(folder, if (e.otherKey) Pane.OtherKey else Pane.Unreachable)
    } catch (e: IOException) {
        FolderReading(folder, Pane.Unreachable)
    }
}

suspend fun Servers.makeFolder(
    serverId: String,
    path: List<String>,
): FolderProblem? =
    try {
        val api = connect(serverId)
        api?.makeFolder(path)
        if (api == null) FolderProblem.Failed else null
    } catch (e: ServerRefusal) {
        when (e.code) {
            "exists" -> FolderProblem.Taken
            "bad-path" -> FolderProblem.NotAllowed
            else -> FolderProblem.Failed
        }
    } catch (e: IOException) {
        FolderProblem.Failed
    }
