package com.maksforge.larder.work

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.content.getSystemService
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.UUID

private const val SERVICE = "androidx.work.impl.foreground.SystemForegroundService"
private val LOOK_AFTER_MS = listOf(10_000L, 50_000L)

/**
 * After killing the app, Android brings back WorkManager's service with the notification of work that new work has since
 * replaced, and nothing would ever end it. Any other running work may need the service, so then it stays.
 */
suspend fun Context.endLeftoverForeground(caller: UUID? = null) {
    val running =
        WorkManager
            .getInstance(this)
            .getWorkInfosFlow(WorkQuery.fromStates(WorkInfo.State.RUNNING))
            .first()
    if (running.none { it.id != caller }) stopService(Intent().setClassName(this, SERVICE))
}

/**
 * A worker's last update can arrive just after WorkManager took its notification away, and would then stay. Android
 * ignores this while a foreground service still shows the notification.
 */
fun Context.endLateNotification(id: Int) {
    getSystemService<NotificationManager>()?.cancel(id)
}

/** Android may bring the service back a while after the process. */
suspend fun Context.endLeftoverForegroundAfterStart() {
    for (wait in LOOK_AFTER_MS) {
        delay(wait)
        endLeftoverForeground()
    }
}
