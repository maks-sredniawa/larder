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
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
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
import java.util.concurrent.TimeUnit

/** Keeps transfers going while the app is off screen, behind the notification Android asks for. */
class TransferWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    private val runner = (context.applicationContext as MainApplication).container.transfers
    private val isRetry = RETRY in tags

    override suspend fun doWork(): Result {
        if (isRetry && runner.waitingForServer().isEmpty()) return Result.success()
        coroutineScope {
            val notifier = launch { keepNotificationCurrent() }
            runner.drain()
            notifier.cancel()
        }
        val waiting = runner.waitingForServer()
        if (isRetry) updateWaiting(applicationContext, waiting) else showWaiting(applicationContext, waiting)
        if (waiting.isEmpty()) return Result.success()
        if (isRetry) return Result.retry()
        retryLater(applicationContext)
        return Result.success()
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
        createChannel(context)
        val pending = runner.transfers.first().filter { it.isPending }
        val progress = runner.progress.value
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
                .setContentIntent(openTransfers(context))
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
        private const val WAITING_ID = 2
        private const val RETRY = "retry"
        private const val RETRY_MINUTES = 10L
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

        /** Its own work, so that a new transfer never queues up behind the delay. */
        private fun retryLater(context: Context) {
            val request =
                OneTimeWorkRequestBuilder<TransferWorker>()
                    .addTag(RETRY)
                    .setInitialDelay(RETRY_MINUTES, TimeUnit.MINUTES)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork("transfers-retry", ExistingWorkPolicy.REPLACE, request)
        }

        /** Leaves a notification alone that the user swiped away. */
        suspend fun updateWaiting(
            context: Context,
            waiting: List<Transfer>,
        ) {
            val manager = context.getSystemService<NotificationManager>() ?: return
            if (manager.activeNotifications.any { it.id == WAITING_ID }) showWaiting(context, waiting)
        }

        private suspend fun showWaiting(
            context: Context,
            waiting: List<Transfer>,
        ) {
            val manager = context.getSystemService<NotificationManager>() ?: return
            if (waiting.isEmpty()) return manager.cancel(WAITING_ID)
            val servers =
                (context.applicationContext as MainApplication)
                    .container.servers.book.servers
                    .first()
            val names = servers.filter { server -> waiting.any { it.serverId == server.id } }.map { it.name }
            createChannel(context)
            manager.notify(
                WAITING_ID,
                NotificationCompat
                    .Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(
                        context.resources.getQuantityString(R.plurals.uploads_waiting, waiting.size, waiting.size),
                    ).setContentText(names.joinToString())
                    .setContentIntent(openTransfers(context))
                    .setOnlyAlertOnce(true)
                    .build(),
            )
        }

        private fun createChannel(context: Context) {
            val name = context.getString(R.string.tab_transfers)
            context
                .getSystemService<NotificationManager>()
                ?.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        }

        private fun openTransfers(context: Context): PendingIntent {
            val open =
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.OPEN_TRANSFERS, true)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            return PendingIntent.getActivity(context, 0, open, flags)
        }
    }
}

val Progress.percent: Int get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
