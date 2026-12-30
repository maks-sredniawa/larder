package com.maksforge.larder.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.maksforge.larder.MainActivity
import com.maksforge.larder.R

internal object BackupNotifications {
    const val RUNNING_ID = 3
    private const val STOPPED_ID = 4
    private const val CHANNEL = "backup"
    private const val OPEN_REQUEST = 1

    fun running(
        appContext: Context,
        status: BackupStatus?,
        serverName: String,
    ): Notification {
        val context = ContextCompat.getContextForLanguage(appContext)
        val left = status?.left?.coerceAtLeast(1) ?: 1
        return builder(context)
            .setContentTitle(context.resources.getQuantityString(R.plurals.backup_notification_running, left, left))
            .setContentText(context.getString(R.string.backup_notification_to, serverName))
            .setProgress(100, status?.percent ?: 0, status == null)
            .setOngoing(true)
            .build()
    }

    /** For a backup that stopped while nobody was looking. Takes the notification away when [trouble] is null. */
    fun showStopped(
        appContext: Context,
        trouble: BackupTrouble?,
    ) {
        val manager = appContext.getSystemService<NotificationManager>() ?: return
        val context = ContextCompat.getContextForLanguage(appContext)
        val why =
            when (trouble) {
                BackupTrouble.NoAccess -> R.string.backup_state_no_access
                BackupTrouble.Revoked -> R.string.revoked_title
                BackupTrouble.OtherKey -> R.string.files_other_key
                BackupTrouble.ServerFull -> R.string.stop_server_full
                BackupTrouble.LostServer, BackupTrouble.Refused, null -> return manager.cancel(STOPPED_ID)
            }
        val notification =
            builder(context)
                .setContentTitle(context.getString(R.string.backup_stopped))
                .setContentText(context.getString(why))
                .setAutoCancel(true)
                .build()
        manager.notify(STOPPED_ID, notification)
    }

    private fun builder(context: Context): NotificationCompat.Builder {
        val name = context.getString(R.string.backup_title)
        context
            .getSystemService<NotificationManager>()
            ?.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        val open =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.OPEN_BACKUP, true)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return NotificationCompat
            .Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(PendingIntent.getActivity(context, OPEN_REQUEST, open, flags))
            .setOnlyAlertOnce(true)
    }
}
