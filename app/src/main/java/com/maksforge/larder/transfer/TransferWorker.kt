package com.maksforge.larder.transfer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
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
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.work.endLateNotification
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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

    override suspend fun doWork(): Result =
        try {
            drain()
        } finally {
            applicationContext.endLateNotification(NOTIFICATION_ID)
        }

    private suspend fun drain(): Result {
        if (isRetry && runner.transfers.first().none { it.isPending }) return Result.success()
        showHeldUp(applicationContext, emptyList())
        var inForeground = (!isRetry || mayEnterForeground()) && enterForeground()
        if (!inForeground && !isRetry) {
            // WorkManager ignores Android's order to stop a worker that was refused, so another one takes over.
            if (!runner.isDraining) retryLater(applicationContext, delayMinutes = 0, needsNetwork())
            return Result.success()
        }
        coroutineScope {
            val notifier =
                launch {
                    while (!inForeground) {
                        delay(ENTER_AGAIN_MS)
                        inForeground = mayEnterForeground() && enterForeground()
                    }
                    keepNotificationCurrent()
                }
            runner.drain { inForeground }
            notifier.cancel()
        }
        val heldUp = runner.heldUp()
        showHeldUp(applicationContext, heldUp)
        if (heldUp.none { it.waitsForServer }) return Result.success()
        if (isRetry) return Result.retry()
        retryLater(applicationContext)
        return Result.success()
    }

    private suspend fun needsNetwork() = runner.transfers.first().none { it.isPending && it.serverId == DEMO_ID }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    /** Android 12+ refuses this until the app is opened. Until then a transfer is cut off after some ten minutes. */
    private suspend fun enterForeground(): Boolean =
        try {
            setForeground(foregroundInfo())
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            false
        }

    private fun mayEnterForeground() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)

    private suspend fun keepNotificationCurrent() {
        val manager = applicationContext.getSystemService<NotificationManager>() ?: return
        while (true) {
            delay(NOTIFY_EVERY_MS)
            manager.notify(NOTIFICATION_ID, foregroundInfo().notification)
        }
    }

    private suspend fun foregroundInfo(): ForegroundInfo {
        val context = ContextCompat.getContextForLanguage(applicationContext)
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
        internal const val NOTIFICATION_ID = 1
        private const val HELD_UP_ID = 2
        private const val ENTER_AGAIN_MS = 3_000L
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
        private fun retryLater(
            context: Context,
            delayMinutes: Long = RETRY_MINUTES,
            needsNetwork: Boolean = true,
        ) {
            val network = if (needsNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED
            val request =
                OneTimeWorkRequestBuilder<TransferWorker>()
                    .addTag(RETRY)
                    .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork("transfers-retry", ExistingWorkPolicy.REPLACE, request)
        }

        /** Takes the notification away when nothing is [heldUp]. */
        suspend fun showHeldUp(
            appContext: Context,
            heldUp: List<Transfer>,
        ) {
            val context = ContextCompat.getContextForLanguage(appContext)
            val manager = context.getSystemService<NotificationManager>() ?: return
            if (heldUp.isEmpty()) return manager.cancel(HELD_UP_ID)
            val servers =
                (appContext.applicationContext as MainApplication)
                    .container.servers.book.servers
                    .first()
            val names = servers.filter { server -> heldUp.any { it.serverId == server.id } }.map { it.name }
            val needOpenApp = heldUp.count { it.needsOpenApp }
            val title = if (needOpenApp > 0) R.plurals.transfers_need_app else R.plurals.uploads_waiting
            val count = if (needOpenApp > 0) needOpenApp else heldUp.size
            createChannel(context)
            manager.notify(
                HELD_UP_ID,
                NotificationCompat
                    .Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(
                        context.resources.getQuantityString(title, count, count),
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
