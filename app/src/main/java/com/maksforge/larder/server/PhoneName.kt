package com.maksforge.larder.server

import android.content.Context
import android.os.Build
import android.provider.Settings

fun Context.phoneName(): String =
    Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
