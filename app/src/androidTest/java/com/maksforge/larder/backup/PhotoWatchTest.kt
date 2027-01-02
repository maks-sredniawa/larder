package com.maksforge.larder.backup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.testing.TestListenableWorkerBuilder
import com.maksforge.larder.MainApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Losing the watch is a race inside Android, so this only holds that every pass sets a new one (ADR-0010). */
@RunWith(AndroidJUnit4::class)
class PhotoWatchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val work = WorkManager.getInstance(context)
    private val book = (context.applicationContext as MainApplication).container.backup.book

    @Before
    @After
    fun clean() =
        runBlocking {
            book.update { BackupSetup() }
            work.cancelUniqueWork(BackupWorker.ON_NEW_PHOTO).await()
            Unit
        }

    @Test
    fun everyPassSetsTheWatchAgain() =
        runBlocking {
            book.update { it.copy(on = true, albums = emptySet()) }
            BackupWorker.watchForPhotos(context, ExistingWorkPolicy.REPLACE).await()
            val before = waiting().single()

            pass()

            assertNotEquals(before, waiting().single())
        }

    @Test
    fun aPassSetsNoWatchOnceBackupIsOff() =
        runBlocking {
            pass()

            assertEquals(emptyList<Any>(), waiting())
        }

    private suspend fun pass() = TestListenableWorkerBuilder<BackupWorker>(context).build().doWork()

    private suspend fun waiting() =
        work
            .getWorkInfosForUniqueWorkFlow(BackupWorker.ON_NEW_PHOTO)
            .first()
            .filter { it.state == WorkInfo.State.ENQUEUED }
            .map { it.id }
}
