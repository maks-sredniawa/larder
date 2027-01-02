package com.maksforge.larder.work

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.getSystemService

/** Whether the user lets this app use the battery unrestricted. Read live: it is changed in Android's settings only. */
fun Context.batteryUnrestricted(): Boolean =
    getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(packageName) == true

/** From Android 12 on the app's own page has the choice. Before, only the list of all apps has it. */
val batteryChoiceIsPerApp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

fun Context.openBatterySettings() =
    if (batteryChoiceIsPerApp) {
        openAppSettings()
    } else {
        startFirstAvailable(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails())
    }
