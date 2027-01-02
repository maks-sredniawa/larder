package com.maksforge.larder.work

import android.content.Context
import android.os.PowerManager
import androidx.core.content.getSystemService

/** Whether the user lets this app use the battery unrestricted. Read live: it is changed in Android's settings only. */
fun Context.batteryUnrestricted(): Boolean =
    getSystemService<PowerManager>()?.isIgnoringBatteryOptimizations(packageName) == true
