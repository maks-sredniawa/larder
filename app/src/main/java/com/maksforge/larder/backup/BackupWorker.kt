package com.maksforge.larder.backup

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.maksforge.larder.MainApplication
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * One pass of [PhotoBackup]. Without the app open Android ends it after ten minutes and then makes the next one wait ever
 * longer, so it ends by itself just before and asks for another.
 */
class BackupWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    private val container = (context.applicationContext as MainApplication).container
    private val backup = container.backup

    override suspend fun doWork(): Result {
        val before = backup.book.now().trouble
        var trouble: BackupTrouble? = null
        var outOfTime = false
        coroutineScope {
            val pass = launch { trouble = backup.run() }
            val notifier =
                launch {
                    if (withTimeoutOrNull(BACKGROUND_MS) { waitForForeground() } == null) {
                        outOfTime = true
                        pass.cancel()
                    } else {
                        keepNotificationCurrent()
                    }
                }
            pass.join()
            notifier.cancel()
        }
        if (outOfTime) {
            start(applicationContext, afterThis = true)
            return Result.success()
        }
        val needsUser = trouble?.needsUser == true
        when {
            !needsUser -> BackupNotifications.showStopped(applicationContext, null)
            trouble != before && !isOpen() -> BackupNotifications.showStopped(applicationContext, trouble)
        }
        return if (trouble == null || needsUser) Result.success() else Result.retry()
    }

    /** Android 12+ refuses a foreground service until the app is opened. */
    private suspend fun waitForForeground() {
        while (!isOpen() || !enterForeground()) delay(ENTER_AGAIN_MS)
    }

    private suspend fun keepNotificationCurrent() {
        val manager = applicationContext.getSystemService<NotificationManager>() ?: return
        while (true) {
            delay(NOTIFY_EVERY_MS)
            manager.notify(BackupNotifications.RUNNING_ID, foregroundInfo().notification)
        }
    }

    private fun isOpen() =
        ProcessLifecycleOwner
            .get()
            .lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)

    private suspend fun enterForeground(): Boolean =
        try {
            setForeground(foregroundInfo())
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            false
        }

    private suspend fun serverName(): String {
        val id = backup.book.now().serverId
        return container.servers.book.servers
            .first()
            .firstOrNull { it.id == id }
            ?.name
            .orEmpty()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo()

    private suspend fun foregroundInfo(): ForegroundInfo {
        val notification = BackupNotifications.running(applicationContext, backup.status.first(), serverName())
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(BackupNotifications.RUNNING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(BackupNotifications.RUNNING_ID, notification)
        }
    }

    companion object {
        private const val PASS = "backup"
        private const val ON_NEW_PHOTO = "backup-new-photo"
        private const val EVERY_FEW_HOURS = "backup-every-few-hours"
        private const val ENTER_AGAIN_MS = 3_000L
        private const val NOTIFY_EVERY_MS = 1_000L
        private val BACKGROUND_MS = TimeUnit.MINUTES.toMillis(9)
        private const val RETRY_MINUTES = 30L
        private const val HOURS = 6L
        private const val SETTLE_SECONDS = 10L
        private const val SETTLE_AT_MOST_SECONDS = 120L

        /** Safe to call at any time, and needed at every start: a force-stop cancels all of it. */
        suspend fun schedule(context: Context) {
            if (!setup(context).on) return
            keepWatch(context)
            start(context)
        }

        /**
         * For every start of the process. A new photo may be what started it, and WorkManager, busy putting its work back
         * in order, then drops the job that the photo fired.
         */
        suspend fun catchUp(context: Context) {
            val setup = setup(context)
            if (!setup.on) return
            keepWatch(context)
            enqueuePass(context, setup, ExistingWorkPolicy.KEEP)
        }

        private fun keepWatch(context: Context) {
            watchForPhotos(context, ExistingWorkPolicy.KEEP)
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                EVERY_FEW_HOURS,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BackupStarter>(HOURS, TimeUnit.HOURS).build(),
            )
        }

        /** Takes the place of a pass that waits. One that runs is followed by another, which sees what is new. */
        suspend fun start(
            context: Context,
            afterThis: Boolean = false,
        ) {
            val setup = setup(context)
            if (!setup.on) return
            val runs = afterThis || (context.applicationContext as MainApplication).container.backup.isRunning
            enqueuePass(context, setup, if (runs) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE)
        }

        private fun enqueuePass(
            context: Context,
            setup: BackupSetup,
            policy: ExistingWorkPolicy,
        ) {
            val network = if (setup.onMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
            WorkManager.getInstance(context).enqueueUniqueWork(
                PASS,
                policy,
                OneTimeWorkRequestBuilder<BackupWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                    .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                    .build(),
            )
        }

        /** Ends a running pass too, so that what was just chosen holds at once, its network above all. */
        suspend fun restart(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PASS)
            schedule(context)
        }

        fun stop(context: Context) {
            val work = WorkManager.getInstance(context)
            for (name in listOf(PASS, ON_NEW_PHOTO, EVERY_FEW_HOURS)) work.cancelUniqueWork(name)
            BackupNotifications.showStopped(context, null)
        }

        /** Android fires this once, so [BackupStarter] asks for the next one. */
        internal fun watchForPhotos(
            context: Context,
            policy: ExistingWorkPolicy,
        ) {
            val newPhoto =
                Constraints
                    .Builder()
                    .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                    .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                    .setTriggerContentUpdateDelay(SETTLE_SECONDS, TimeUnit.SECONDS)
                    .setTriggerContentMaxDelay(SETTLE_AT_MOST_SECONDS, TimeUnit.SECONDS)
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                ON_NEW_PHOTO,
                policy,
                OneTimeWorkRequestBuilder<BackupStarter>()
                    .addTag(BackupStarter.WATCHES)
                    .setConstraints(newPhoto)
                    .build(),
            )
        }

        private suspend fun setup(context: Context) =
            (context.applicationContext as MainApplication)
                .container.backup.book
                .now()
    }
}

/** Starts a pass, whose own conditions then decide when it runs. */
class BackupStarter(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val backup = (applicationContext as MainApplication).container.backup
        if (!backup.book.now().on) return Result.success()
        BackupWorker.start(applicationContext)
        if (WATCHES in tags) BackupWorker.watchForPhotos(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        const val WATCHES = "watches"
    }
}
