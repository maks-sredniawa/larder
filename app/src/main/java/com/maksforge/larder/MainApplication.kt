package com.maksforge.larder

import android.app.Application
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.Configuration
import com.maksforge.larder.backup.BackupWorker
import com.maksforge.larder.data.AppPreferences
import com.maksforge.larder.data.ThemeMode
import com.maksforge.larder.picker.FilesProvider
import com.maksforge.larder.theme.applyThemeMode
import com.maksforge.larder.work.endLeftoverForegroundAfterStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private const val ASK_AGAIN_MS = 15_000L

class MainApplication :
    Application(),
    Configuration.Provider {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Complete once [preferences] is there. A content provider can be asked before that. */
    val ready = CompletableDeferred<Unit>()

    lateinit var preferences: AppPreferences
        private set

    /** Read before the first frame, so a dark-theme user never sees a white flash. */
    var startupThemeMode: ThemeMode = ThemeMode.SYSTEM
        private set

    val container: AppContainer by lazy { AppContainer(this, preferences, applicationScope) }

    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.DEBUG else Log.INFO)
                .build()

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(preferencesStore)
        ready.complete(Unit)
        startupThemeMode = runBlocking { preferences.themeModeNow() }
        applyThemeMode(startupThemeMode)
        applicationScope.launch { BackupWorker.schedule(this@MainApplication) }
        applicationScope.launch { endLeftoverForegroundAfterStart() }
        applicationScope.launch { container.endLeftoverDemo() }
        applicationScope.launch { tellPickerOfChanges() }
        catchUpOnEveryForeground()
        askWaitedForServersInForeground()
    }

    private suspend fun tellPickerOfChanges() {
        val named =
            container.servers.book.servers
                .map { servers -> servers.map { it.id to it.name } }
        combine(preferences.inFilePicker, named, ::Pair).distinctUntilChanged().drop(1).collect {
            contentResolver.notifyChange(FilesProvider.rootsUri(this), null)
        }
    }

    private fun askWaitedForServersInForeground() {
        val process = ProcessLifecycleOwner.get()
        process.lifecycleScope.launch {
            process.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(ASK_AGAIN_MS)
                    withContext(Dispatchers.Default) {
                        container.transfers.askWaitedFor()
                        container.backup.askWaitedFor()
                    }
                }
            }
        }
    }

    /** A tip paid while the app was away is acknowledged here, or Play refunds it (ADR-0007). */
    private fun catchUpOnEveryForeground() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    applicationScope.launch { container.tipJar.settlePending() }
                    applicationScope.launch { container.transfers.resume() }
                    applicationScope.launch {
                        if (container.backup.book
                                .now()
                                .on
                        ) {
                            container.backup.look()
                        }
                        BackupWorker.schedule(this@MainApplication)
                    }
                }
            },
        )
    }
}
