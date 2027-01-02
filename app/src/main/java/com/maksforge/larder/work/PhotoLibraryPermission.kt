package com.maksforge.larder.work

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import com.maksforge.larder.MainApplication
import com.maksforge.larder.backup.AndroidPhotoLibrary
import com.maksforge.larder.backup.LibraryAccess

enum class PhotoLibraryOutcome {
    Full,
    Selected,
    Denied,

    /** Android no longer shows its question, so only its settings can bring the access back. */
    PermanentlyDenied,
}

/** The one ask for the photo library. As with notifications, whether it was the last one is read from the result. */
@Composable
fun rememberPhotoLibraryAsk(onOutcome: (PhotoLibraryOutcome) -> Unit): () -> Unit {
    val library = (LocalContext.current.applicationContext as MainApplication).container.photoLibrary
    val activity = LocalActivity.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            val mayAskAgain =
                activity == null ||
                    answers.filterValues { !it }.keys.any {
                        ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
                    }
            onOutcome(
                when (library.access()) {
                    LibraryAccess.Full -> PhotoLibraryOutcome.Full
                    LibraryAccess.Selected -> PhotoLibraryOutcome.Selected
                    LibraryAccess.None ->
                        if (mayAskAgain) PhotoLibraryOutcome.Denied else PhotoLibraryOutcome.PermanentlyDenied
                },
            )
        }
    return { launcher.launch(AndroidPhotoLibrary.permissions.toTypedArray()) }
}

fun Context.openAppSettings() = startFirstAvailable(appDetails())

/** Xiaomi's own list of apps that may start by themselves, which Android has no name for. */
fun Context.openAutostartSettings() =
    startFirstAvailable(
        Intent().setClassName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity",
        ),
        appDetails(),
    )

internal fun Context.appDetails() =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
