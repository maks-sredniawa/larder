package com.maksforge.larder

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maksforge.larder.server.PairingLink
import com.maksforge.larder.theme.AppTheme

/**
 * AppCompatActivity rather than ComponentActivity, and for one reason only: it is where
 * `AppCompatDelegate` lives, and `AppCompatDelegate` is what applies a per-app language on the
 * pre-13 half of the supported range (ADR-0004) and what moves the night mode (ADR-0006). Nothing
 * else here uses AppCompat — no views, no action bar, no AppCompat widgets — and AppCompatActivity
 * is a ComponentActivity subclass, so `setContent`, the window itself and the activity-result APIs
 * all still work unchanged.
 */
class MainActivity : AppCompatActivity() {
    private var pairingLink by mutableStateOf<String?>(null)
    private var openTransfers by mutableStateOf(false)
    private var openBackup by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent) {
        if (intent.getBooleanExtra(OPEN_TRANSFERS, false)) openTransfers = true
        if (intent.getBooleanExtra(OPEN_BACKUP, false)) openBackup = true
        val link = intent.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        if (PairingLink.parse(link) != null) pairingLink = link
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // From Recents, Android delivers the intent that first opened the app once more.
        val isRepeat = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !isRepeat) take(intent)

        val app = application as MainApplication

        // Edge-to-edge, and **not** `enableEdgeToEdge()`. Every path in androidx.activity's version
        // of that call — `EdgeToEdgeApi35` included — reaches `Window.setStatusBarColor` and
        // `setNavigationBarColor`, both deprecated in Android 15, and Play flags apps that call
        // them. There is no version of the call that avoids it, so what it did is split in two:
        // this line, which is all Compose actually depends on, and the bar colours, which live in
        // `themes.xml` where an attribute is not a deprecated method. `values/colors.xml` carries
        // the reasoning and `AppTheme` writes the icon appearance at runtime.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // Nobody pans this window; `imePadding()` in `Navigation.kt` pads the content. Below API 30
        // the activity's manifest `adjustResize` is what makes the keyboard arrive as an inset at
        // all; from 30 it arrives anyway and the system is told to do nothing. Android ignores
        // `adjustResize` on `<application>`, and below 30 Compose then never sees the keyboard.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }

        setContent {
            // Kotlin note: a plain `Flow` has no current value the way a `StateFlow` does, so
            // collecting one as state needs an initial. `false` is also the stored default, which is
            // what keeps the first frame from being the wrong palette and then repainting.
            val materialYou by app.preferences.materialYou.collectAsStateWithLifecycle(initialValue = false)
            // The initial value is the one `onCreate` already read off disk, not `SYSTEM`: this
            // flow's first emission arrives after the first composition, so a stored `DARK` would
            // otherwise light-flash on every cold start. `MainApplication` paid for that read before
            // any Activity existed; spending it again here is free.
            val themeMode by
                app.preferences.themeMode.collectAsStateWithLifecycle(initialValue = app.startupThemeMode)

            AppTheme(themeMode = themeMode, dynamicColor = materialYou) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    MainNavigation(
                        pairingLink = pairingLink,
                        onPairingLinkOpened = { pairingLink = null },
                        openTransfers = openTransfers,
                        onTransfersOpened = { openTransfers = false },
                        openBackup = openBackup,
                        onBackupOpened = { openBackup = false },
                    )
                }
            }
        }
    }

    companion object {
        const val OPEN_TRANSFERS = "com.maksforge.larder.OPEN_TRANSFERS"
        const val OPEN_BACKUP = "com.maksforge.larder.OPEN_BACKUP"
    }
}
