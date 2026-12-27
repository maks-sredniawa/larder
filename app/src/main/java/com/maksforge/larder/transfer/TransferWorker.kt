package com.maksforge.larder.transfer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maksforge.larder.MainActivity
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Keeps transfers going while the app is off screen, behind the notification Android asks for. */
class TransferWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    private val runner = (context.applicationContext as MainApplication).container.transfers

    override suspend fun doWork(): Result =
        coroutineScope {
            val notifier = launch { keepNotificationCurrent() }
            runner.drain()
            notifier.cancel()
            Result.success()
        }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    private suspend fun keepNotificationCurrent() {
        // Android 12+ refuses a foreground start from the background. The transfer then runs as plain
        // work, which is still better than not running.
        if (runCatching { setForeground(foregroundInfo()) }.isFailure) return
        val manager = applicationContext.getSystemService<NotificationManager>() ?: return
        while (true) {
            delay(NOTIFY_EVERY_MS)
            manager.notify(NOTIFICATION_ID, foregroundInfo().notification)
        }
    }

    private suspend fun foregroundInfo(): ForegroundInfo {
        val context = applicationContext
        context.getSystemService<NotificationManager>()?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.tab_transfers), NotificationManager.IMPORTANCE_LOW),
        )
        val pending = runner.transfers.first().filter { it.isPending }
        val progress = runner.progress.value
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(
                    context.resources.getQuantityString(
                        R.plurals.transfers_left,
                        pending.size.coerceAtLeast(1),
                        pending.size.coerceAtLeast(1),
                    ),
                ).setContentText(pending.firstOrNull { it.id == progress?.id }?.name)
                .setProgress(100, progress?.percent ?: 0, progress == null)
                .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL = "transfers"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFY_EVERY_MS = 1_000L

        fun start(context: Context) = enqueue(context, ExistingWorkPolicy.APPEND_OR_REPLACE)

        /** Appended work would wait out the retry delay Android gives a worker it interrupted. */
        fun startAfresh(context: Context) = enqueue(context, ExistingWorkPolicy.REPLACE)

        private fun enqueue(
            context: Context,
            policy: ExistingWorkPolicy,
        ) {
            val request =
                OneTimeWorkRequestBuilder<TransferWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork("transfers", policy, request)
        }
    }
}

val Progress.percent: Int get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
