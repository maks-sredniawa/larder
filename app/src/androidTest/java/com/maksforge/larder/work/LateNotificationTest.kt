package com.maksforge.larder.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.CoroutineWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupNotifications
import com.maksforge.larder.backup.BackupWorker
import com.maksforge.larder.transfer.TransferWorker
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The late update itself is a race with the system, so each test posts one before the worker ends. */
@RunWith(AndroidJUnit4::class)
class LateNotificationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val manager = context.getSystemService<NotificationManager>()!!

    @Before
    fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, CHANNEL, NotificationManager.IMPORTANCE_LOW))
    }

    @After
    fun clean() {
        manager.deleteNotificationChannel(CHANNEL)
    }

    @Test
    fun aBackupLeavesNoNotificationBehind() = endsWithoutNotification<BackupWorker>(BackupNotifications.RUNNING_ID)

    @Test
    fun aTransferLeavesNoNotificationBehind() = endsWithoutNotification<TransferWorker>(TransferWorker.NOTIFICATION_ID)

    private inline fun <reified W : CoroutineWorker> endsWithoutNotification(id: Int) {
        manager.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).build(),
        )
        assertTrue("the notification never showed", soon { isShown(id) })
        runBlocking { TestListenableWorkerBuilder<W>(context).build().doWork() }
        assertTrue("the notification stayed", soon { !isShown(id) })
    }

    private fun isShown(id: Int) = manager.activeNotifications.any { it.id == id }

    private fun soon(condition: () -> Boolean): Boolean {
        repeat(50) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return false
    }

    private companion object {
        const val CHANNEL = "late-notification-test"
    }
}
