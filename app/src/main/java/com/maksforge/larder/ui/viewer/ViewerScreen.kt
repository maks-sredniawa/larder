package com.maksforge.larder.ui.viewer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maksforge.larder.MainApplication
import com.maksforge.larder.media.MediaKind
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.theme.ViewerTheme
import com.maksforge.larder.ui.common.OpenedFile

/** Looks at a photo, or plays a video or a recording, without keeping it on the phone. */
@Composable
fun ViewerScreen(
    file: OpenedFile,
    onBack: () -> Unit,
    onOpenTransfers: () -> Unit,
) {
    val preferences = (LocalContext.current.applicationContext as MainApplication).preferences
    val materialYou by preferences.materialYou.collectAsStateWithLifecycle(initialValue = false)
    ViewerTheme(dynamicColor = materialYou) {
        KeepBarInsets {
            if (mediaKind(file.entry.name) == MediaKind.Photo) {
                PhotoViewer(file, onBack, onOpenTransfers)
            } else {
                PlayerViewer(file, onBack, onOpenTransfers)
            }
        }
    }
}
