package com.maksforge.larder

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import com.maksforge.larder.ui.common.OpenedFile
import kotlinx.serialization.Serializable

@Serializable data object Files : NavKey

@Serializable data object Transfers : NavKey

@Serializable data object Settings : NavKey

/** [link] is the whole pairing link, already checked. [askFirst]: it came from outside the app. */
@Serializable
data class PairServer(
    val link: String,
    val askFirst: Boolean = false,
) : NavKey

@Serializable data object PairFromDemo : NavKey

@Serializable
data class ServerDetails(
    val serverId: String,
) : NavKey

@Serializable
data class Viewer(
    val file: OpenedFile,
) : NavKey

@Serializable data object PhotoBackup : NavKey

@Serializable data object PhotoBackupAlbums : NavKey

@Serializable data object Support : NavKey

@Serializable data object Licences : NavKey

@Serializable
data class LicenceText(
    val spdxId: String,
    val title: String,
) : NavKey

enum class TopLevelDestination(
    val key: NavKey,
    @param:StringRes val label: Int,
    @param:DrawableRes val selectedIcon: Int,
    @param:DrawableRes val icon: Int,
) {
    FilesTab(Files, R.string.tab_files, R.drawable.ic_folder, R.drawable.ic_folder_outline),
    TransfersTab(Transfers, R.string.tab_transfers, R.drawable.ic_transfers, R.drawable.ic_transfers),
    SettingsTab(Settings, R.string.tab_settings, R.drawable.ic_settings, R.drawable.ic_settings),
}
