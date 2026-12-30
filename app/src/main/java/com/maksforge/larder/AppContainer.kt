package com.maksforge.larder

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.maksforge.larder.backup.AndroidPhotoLibrary
import com.maksforge.larder.backup.BackedUp
import com.maksforge.larder.backup.BackupBook
import com.maksforge.larder.backup.BackupWorker
import com.maksforge.larder.backup.PhotoBackup
import com.maksforge.larder.backup.networkKinds
import com.maksforge.larder.data.AppPreferences
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.demo.DemoServer
import com.maksforge.larder.demo.copySamples
import com.maksforge.larder.demo.demoEntry
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.media.ViewedCopies
import com.maksforge.larder.server.KeystoreIdentities
import com.maksforge.larder.server.ServerBook
import com.maksforge.larder.server.Servers
import com.maksforge.larder.server.phoneName
import com.maksforge.larder.tip.TipJar
import com.maksforge.larder.transfer.AndroidPhoneFiles
import com.maksforge.larder.transfer.SharedCopies
import com.maksforge.larder.transfer.TransferBook
import com.maksforge.larder.transfer.TransferRunner
import com.maksforge.larder.transfer.TransferState
import com.maksforge.larder.transfer.TransferWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

internal val Context.preferencesStore: DataStore<Preferences> by preferencesDataStore(name = "app_preferences")

// All three stay out of backups (res/xml/data_extraction_rules.xml): another phone has neither the keys nor the files.
private val Context.serversStore: DataStore<Preferences> by preferencesDataStore(name = "servers")
private val Context.transfersStore: DataStore<Preferences> by preferencesDataStore(name = "transfers")
private val Context.backupStore: DataStore<Preferences> by preferencesDataStore(name = "photo_backup")

/** Manual dependency injection: nothing else constructs its own dependencies. */
class AppContainer(
    context: Context,
    val preferences: AppPreferences,
    val applicationScope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    private val demo =
        DemoServer(
            home = File(appContext.noBackupFilesDir, "demo"),
            name = appContext.getString(R.string.demo_name),
            seed = { copySamples(appContext.assets, it) },
        )

    val servers: Servers by lazy {
        Servers(
            book = ServerBook(appContext.serversStore),
            identities = KeystoreIdentities(),
            scope = applicationScope,
            onReplaced = { old, new ->
                transfers.moveToServer(old, new)
                backup.moveToServer(old, new)
            },
            demo = demo,
            endDemo = ::leaveDemo,
        )
    }

    val phoneFiles = AndroidPhoneFiles(appContext)

    private val transferBook = TransferBook(appContext.transfersStore)

    /** Not the cache: Android may empty that before an upload has run. */
    val sharedCopies =
        SharedCopies(File(appContext.noBackupFilesDir, "shared"), applicationScope) {
            transferBook.now().filter { it.state != TransferState.Done }.mapNotNull { it.localUri }
        }

    val transfers: TransferRunner by lazy {
        TransferRunner(
            book = transferBook,
            files = phoneFiles,
            connect = { servers.connect(it) },
            onFinished = { serverId -> if (serverId != DEMO_ID) preferences.countTransfer() },
            discardCopy = { sharedCopies.discard(it) },
            abandon = { upload -> servers.forgetUpload(upload.serverId, upload.id) },
            wake = { TransferWorker.start(appContext) },
            wakeAfresh = { TransferWorker.startAfresh(appContext) },
            onFewerHeldUp = { TransferWorker.showHeldUp(appContext, it) },
        )
    }

    val photoLibrary = AndroidPhotoLibrary(appContext)

    private val backedUp = ConcurrentHashMap<String, BackedUp>()

    val backup: PhotoBackup by lazy {
        PhotoBackup(
            book = BackupBook(appContext.backupStore),
            library = photoLibrary,
            backedUp = { serverId ->
                servers.book.servers.first().firstOrNull { it.id == serverId }?.let { server ->
                    val name = server.keyHash
                    backedUp.getOrPut(name) { BackedUp(File(appContext.noBackupFilesDir, "backed-up/$name")) }
                }
            },
            connect = { servers.connect(it) },
            transfersRunning = { transfers.isDraining },
            abandon = servers::forgetUpload,
            network = appContext.networkKinds(),
            schedule = { BackupWorker.restart(appContext) },
            unschedule = { BackupWorker.stop(appContext) },
            nudge = { BackupWorker.start(appContext) },
        )
    }

    private val demoChanges = Mutex()

    /** False when the phone has no room for the samples. */
    suspend fun startDemo(): Boolean =
        demoChanges.withLock {
            val paired = servers.book.servers.first()
            if (paired.isNotEmpty()) return@withLock true
            try {
                servers.startDemo(demoEntry(appContext.getString(R.string.demo_name), appContext.phoneName()))
                true
            } catch (e: IOException) {
                demo.wipe()
                false
            }
        }

    suspend fun leaveDemo() = demoChanges.withLock { removeServer(DEMO_ID) }

    /** The app can be killed on the way out of the demo, or between pairing a server and the end of it. */
    suspend fun endLeftoverDemo() =
        demoChanges.withLock {
            val all = servers.book.servers.first()
            if (all.none { it.isDemo }) {
                demo.wipe()
            } else if (all.size > 1) {
                removeServer(DEMO_ID)
            }
        }

    suspend fun removeServer(id: String) {
        backup.forgetServer(id)
        transfers.forgetServer(id)
        servers.remove(id)
    }

    val viewedCopies = ViewedCopies(appContext.cacheDir, applicationScope)

    val tipJar = TipJar(appContext, applicationScope)

    val installedAt: Instant by lazy {
        val packageManager = appContext.packageManager
        val info =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(appContext.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(appContext.packageName, 0)
            }
        Instant.ofEpochMilli(info.firstInstallTime)
    }
}
