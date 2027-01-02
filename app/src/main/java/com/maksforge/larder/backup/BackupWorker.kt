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
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.maksforge.larder.MainApplication
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.work.endLateNotification
import com.maksforge.larder.work.endLeftoverForeground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** One pass of [PhotoBackup], which ends itself before Android does (ADR-0010). */
class BackupWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    private val container = (context.applicationContext as MainApplication).container
    private val backup = container.backup

    /** From before the service is asked for: stopping it before it has shown its notification crashes the app. */
    @Volatile private var needsService = false

    override suspend fun doWork(): Result =
        try {
            // In place before the pass looks (ADR-0010).
            if (backup.book.now().on) watchForPhotos(applicationContext, ExistingWorkPolicy.REPLACE).await()
            pass()
        } catch (e: CancellationException) {
            container.applicationScope.launch { startAfreshIfCut() }
            throw e
        } finally {
            applicationContext.endLateNotification(BackupNotifications.RUNNING_ID)
        }

    /**
     * Android makes a pass that it cut, for the lost Wi-Fi above all, wait out the retry delay. A new one waits only for
     * its network. Work that this app cancelled itself is no longer enqueued.
     */
    private suspend fun startAfreshIfCut() {
        delay(CUT_SETTLES_MS)
        val mine = WorkManager.getInstance(applicationContext).getWorkInfoByIdFlow(id).first()
        if (mine?.state == WorkInfo.State.ENQUEUED) enqueue(applicationContext, ExistingWorkPolicy.REPLACE)
    }

    private suspend fun pass(): Result {
        var trouble: BackupTrouble? = null
        var outOfTime = false
        var networks = 0
        coroutineScope {
            val pass = launch { trouble = backup.run() }
            val watcher = launch { applicationContext.networkKinds().collect { networks++ } }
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
            // The upload can lose its connection a moment before Android says that the network is gone.
            if (trouble == BackupTrouble.LostServer) delay(NETWORK_SETTLES_MS)
            notifier.cancel()
            watcher.cancel()
        }
        if (!needsService) applicationContext.endLeftoverForeground(caller = id)
        val lostNetwork = trouble == BackupTrouble.LostServer && networks > 1
        if (outOfTime || lostNetwork) {
            start(applicationContext, afterThis = true)
            return Result.success()
        }
        val stopped = trouble?.takeIf { it.needsUser }
        tell(stopped)
        return if (trouble == null || stopped != null) Result.success() else Result.retry()
    }

    /** Once for each trouble, and not to someone who has the app open. */
    private suspend fun tell(stopped: BackupTrouble?) {
        if (stopped != null && (isOpen() || stopped == backup.book.now().told)) return
        BackupNotifications.showStopped(applicationContext, stopped)
        backup.book.update { it.copy(told = stopped) }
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
            val info = foregroundInfo()
            needsService = true
            setForeground(info)
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            needsService = false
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
        internal const val ON_NEW_PHOTO = "backup-new-photo"
        private const val HOURS_LATER = "backup-hours-later"
        private const val ENTER_AGAIN_MS = 3_000L
        private const val NOTIFY_EVERY_MS = 1_000L
        private val BACKGROUND_MS = TimeUnit.MINUTES.toMillis(9)
        private const val NETWORK_SETTLES_MS = 2_000L
        private const val CUT_SETTLES_MS = 1_000L
        private const val RETRY_MINUTES = 30L
        private const val HOURS = 6L
        private const val SETTLE_SECONDS = 10L
        private const val SETTLE_AT_MOST_SECONDS = 120L

        /** For every start of the process (ADR-0010) and every return to the app. */
        suspend fun schedule(context: Context) {
            if (!setup(context).on) return
            watchForPhotos(context, ExistingWorkPolicy.KEEP)
            start(context)
        }

        /** Takes the place of a pass that waits. One that runs is followed by another, which sees what is new. */
        suspend fun start(
            context: Context,
            afterThis: Boolean = false,
        ) {
            val runs = afterThis || (context.applicationContext as MainApplication).container.backup.isRunning
            enqueue(context, if (runs) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE)
        }

        private suspend fun enqueue(
            context: Context,
            policy: ExistingWorkPolicy,
        ) {
            val setup = setup(context)
            if (!setup.on) return
            val network =
                when {
                    setup.serverId == DEMO_ID -> NetworkType.NOT_REQUIRED
                    setup.onMobileData -> NetworkType.CONNECTED
                    else -> NetworkType.UNMETERED
                }
            val work = WorkManager.getInstance(context)
            work.enqueueUniqueWork(
                PASS,
                policy,
                OneTimeWorkRequestBuilder<BackupWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                    .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                    .build(),
            )
            work.enqueueUniqueWork(
                HOURS_LATER,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<BackupStarter>().setInitialDelay(HOURS, TimeUnit.HOURS).build(),
            )
        }

        /** Ends a running pass too, so that what was just chosen holds at once, its network above all. */
        suspend fun restart(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PASS)
            schedule(context)
        }

        fun stop(context: Context) {
            val work = WorkManager.getInstance(context)
            for (name in listOf(PASS, ON_NEW_PHOTO, HOURS_LATER)) work.cancelUniqueWork(name)
            BackupNotifications.showStopped(context, null)
        }

        /** Android fires this once, so [BackupStarter] asks for the next one, and so does every pass. */
        internal fun watchForPhotos(
            context: Context,
            policy: ExistingWorkPolicy,
        ): Operation {
            val newPhoto =
                Constraints
                    .Builder()
                    .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                    .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                    .setTriggerContentUpdateDelay(SETTLE_SECONDS, TimeUnit.SECONDS)
                    .setTriggerContentMaxDelay(SETTLE_AT_MOST_SECONDS, TimeUnit.SECONDS)
                    .build()
            return WorkManager.getInstance(context).enqueueUniqueWork(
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

/**
 * Starts a pass, whose own conditions then decide when it runs. What it enqueues last takes its own place, so nothing may
 * come after that.
 */
class BackupStarter(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val backup = (applicationContext as MainApplication).container.backup
        if (!backup.book.now().on) return Result.success()
        BackupWorker.start(applicationContext)
        if (WATCHES in tags) BackupWorker.watchForPhotos(applicationContext, ExistingWorkPolicy.REPLACE)
        return Result.success()
    }

    companion object {
        const val WATCHES = "watches"
    }
}
