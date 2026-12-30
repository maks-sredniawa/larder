package com.maksforge.larder

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.core.view.ViewCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.maksforge.larder.transfer.TransferState
import com.maksforge.larder.transfer.isPending
import com.maksforge.larder.ui.backup.BackupAlbumsScreen
import com.maksforge.larder.ui.backup.PhotoBackupScreen
import com.maksforge.larder.ui.demo.PairFromDemoScreen
import com.maksforge.larder.ui.files.FilesScreen
import com.maksforge.larder.ui.pair.PairScreen
import com.maksforge.larder.ui.servers.ServerDetailsScreen
import com.maksforge.larder.ui.settings.SettingsScreen
import com.maksforge.larder.ui.support.LicenceTextScreen
import com.maksforge.larder.ui.support.LicencesScreen
import com.maksforge.larder.ui.support.SupportScreen
import com.maksforge.larder.ui.support.TipSection
import com.maksforge.larder.ui.transfers.TransfersScreen
import com.maksforge.larder.ui.transfers.transfersNews
import com.maksforge.larder.ui.viewer.ViewerScreen

/**
 * What every back-stack entry is wrapped in — above all, **one `ViewModelStore` per entry**.
 *
 * Nav3 does not do this on its own. The ViewModel decorator ships in a separate artifact
 * (`lifecycle-viewmodel-navigation3`), which `navigation3-ui` does not depend on, so `NavDisplay`'s
 * default list cannot contain it. Without it every `viewModel()` resolves to the **Activity's**
 * store and outlives the screen that created it — an editor comes back with its `saved` flag still
 * set and bounces straight out of the second "Add" of a session, and only killing the process
 * clears it. It is a genuinely confusing bug, because the screen is correct and its state is not.
 *
 * `rememberSaveableStateHolderNavEntryDecorator` is Nav3's own default, restated because passing a list
 * replaces the defaults rather than adding to them.
 *
 * Extracted from [MainNavigation] so a test can assert the scoping directly.
 */
@Composable
internal fun appEntryDecorators(): List<NavEntryDecorator<NavKey>> =
    listOf(
        rememberSaveableStateHolderNavEntryDecorator(),
        rememberViewModelStoreNavEntryDecorator(),
    )

private const val EDGE_TO_EDGE = "edge-to-edge"

/** No fade: a video cuts a hole in what is drawn, and through a half-faded screen the pale one below shows. */
private val viewerMetadata =
    mapOf(EDGE_TO_EDGE to true) +
        NavDisplay.transitionSpec { EnterTransition.None togetherWith ExitTransition.None } +
        NavDisplay.popTransitionSpec { EnterTransition.None togetherWith ExitTransition.None } +
        NavDisplay.predictivePopTransitionSpec { EnterTransition.None togetherWith ExitTransition.None }

/** Keeps every screen off the bars and the keyboard, except one that is marked [EDGE_TO_EDGE] and does so itself. */
@Composable
private fun rememberInsetsDecorator(insets: PaddingValues): NavEntryDecorator<NavKey> {
    val current by rememberUpdatedState(insets)
    return remember {
        NavEntryDecorator { entry ->
            // `consumeWindowInsets` before `imePadding` is what stops it double-counting: the
            // keyboard's inset is measured from the bottom of the *screen*, so it already contains
            // the navigation-bar height that `padding(insets)` just applied. Consuming says "that
            // part is handled", leaving `imePadding` to add only the rest.
            val modifier =
                if (entry.metadata[EDGE_TO_EDGE] == true) {
                    Modifier
                } else {
                    Modifier.padding(current).consumeWindowInsets(current).imePadding()
                }
            Box(modifier) { entry.Content() }
        }
    }
}

/**
 * The app shell: a bottom bar over a [NavDisplay].
 *
 * The back stack is rooted at [Files], so Back from any top-level destination returns there and
 * Back from there exits. That is one rule rather than per-screen behaviour, and it is why
 * [showTopLevel] rewrites the stack instead of pushing onto it — pushing would let a user walk
 * Files → Settings → Files → Settings and need four Backs to leave.
 */
@Composable
fun MainNavigation(
    pairingLink: String?,
    onPairingLinkOpened: () -> Unit,
    openTransfers: Boolean,
    onTransfersOpened: () -> Unit,
    openBackup: Boolean,
    onBackupOpened: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backStack = rememberNavBackStack(Files)
    val activity = LocalActivity.current

    LaunchedEffect(pairingLink) {
        if (pairingLink != null) {
            backStack.showTopLevel(TopLevelDestination.FilesTab)
            backStack.add(PairServer(pairingLink, askFirst = true))
            onPairingLinkOpened()
        }
    }

    LaunchedEffect(openTransfers) {
        if (openTransfers) {
            backStack.showTopLevel(TopLevelDestination.TransfersTab)
            onTransfersOpened()
        }
    }

    LaunchedEffect(openBackup) {
        if (openBackup) {
            backStack.showTopLevel(TopLevelDestination.SettingsTab)
            backStack.add(PhotoBackup)
            onBackupOpened()
        }
    }

    // Which top-level destination the bar should show as selected. Derived from the *bottom* of the
    // stack rather than the top, so a detail screen pushed on top does not deselect its own tab.
    val current =
        remember(backStack.firstOrNull()) {
            TopLevelDestination.entries.firstOrNull { it.key == backStack.firstOrNull() }
                ?: TopLevelDestination.FilesTab
        }
    val onDetailScreen = backStack.size > 1

    // Android 8 can leave the height of another app's keyboard in the insets after a download from the player.
    val view = LocalView.current
    LaunchedEffect(backStack.size) { ViewCompat.requestApplyInsets(view) }

    Scaffold(
        modifier = modifier,
        bottomBar = {
            // Hidden on a detail screen: a detail screen has its own back affordance, and a bar
            // that stays visible invites a tab tap that silently discards an unsaved form.
            if (!onDetailScreen) {
                AppNavigationBar(
                    current = current,
                    onSelect = { destination -> backStack.showTopLevel(destination) },
                )
            }
        },
    ) { insets ->
        NavDisplay(
            backStack = backStack,
            entryDecorators = appEntryDecorators() + rememberInsetsDecorator(insets),
            onBack = {
                if (backStack.size > 1) backStack.removeLastOrNull() else activity?.finish()
            },
            // Kotlin note: this is a builder DSL, not a map literal — `entry<Files> { … }` registers
            // the composable that renders that key, and the lambda receives the key itself, which is
            // how a key carrying arguments passes them in.
            entryProvider =
                entryProvider {
                    entry<Files> {
                        FilesScreen(
                            onPair = { link -> backStack.add(PairServer(link)) },
                            onOpenServer = { id -> backStack.add(ServerDetails(id)) },
                            onView = { file -> backStack.add(Viewer(file)) },
                            onOpenTransfers = { backStack.showTopLevel(TopLevelDestination.TransfersTab) },
                            onOpenSupport = { backStack.add(Support) },
                            onOpenBackup = { backStack.add(PhotoBackup) },
                            onPairFromDemo = { backStack.add(PairFromDemo) },
                        )
                    }
                    entry<PairFromDemo> {
                        PairFromDemoScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onPair = { link -> backStack.add(PairServer(link)) },
                        )
                    }
                    entry<PairServer> { key ->
                        PairScreen(
                            link = key.link,
                            askFirst = key.askFirst,
                            onPaired = { backStack.showTopLevel(TopLevelDestination.FilesTab) },
                            onClose = { backStack.removeLastOrNull() },
                        )
                    }
                    entry<ServerDetails> { key ->
                        ServerDetailsScreen(
                            serverId = key.serverId,
                            onBack = { backStack.removeLastOrNull() },
                            onOpenBackup = { backStack.add(PhotoBackup) },
                        )
                    }
                    entry<Viewer>(metadata = viewerMetadata) { key ->
                        ViewerScreen(
                            file = key.file,
                            onBack = { backStack.remove(key) },
                            onOpenTransfers = { backStack.showTopLevel(TopLevelDestination.TransfersTab) },
                        )
                    }
                    entry<Transfers> { TransfersScreen(onOpenBackup = { backStack.add(PhotoBackup) }) }
                    entry<PhotoBackup> {
                        PhotoBackupScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onOpenAlbums = { backStack.add(PhotoBackupAlbums) },
                            onPair = { link -> backStack.add(PairServer(link)) },
                        )
                    }
                    entry<PhotoBackupAlbums> { BackupAlbumsScreen(onBack = { backStack.removeLastOrNull() }) }
                    entry<Settings> {
                        SettingsScreen(
                            onOpenBackup = { backStack.add(PhotoBackup) },
                            onOpenLicences = { backStack.add(Licences) },
                            onOpenSupport = { backStack.add(Support) },
                        )
                    }
                    entry<Support> {
                        SupportScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onOpenCredits = { backStack.add(Licences) },
                            tip = { TipSection() },
                        )
                    }
                    entry<Licences> {
                        LicencesScreen(
                            onBack = { backStack.removeLastOrNull() },
                            onOpenLicenceText = { spdxId, title -> backStack.add(LicenceText(spdxId, title)) },
                        )
                    }
                    entry<LicenceText> { key ->
                        LicenceTextScreen(
                            spdxId = key.spdxId,
                            title = key.title,
                            onBack = { backStack.removeLastOrNull() },
                        )
                    }
                },
        )
    }
}

@Composable
private fun AppNavigationBar(
    current: TopLevelDestination,
    onSelect: (TopLevelDestination) -> Unit,
) {
    val application = LocalContext.current.applicationContext as MainApplication
    val transfers by application.container.transfers.transfers
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val pending = transfers.count { it.isPending }
    val backup by application.container.backup.status
        .collectAsStateWithLifecycle(initialValue = null)
    val backupStopped = backup?.state?.needsUser == true
    val stopped = backupStopped || transfers.any { it.state == TransferState.Stopped }
    val news = transfersNews(transfers, backupStopped)
    NavigationBar {
        for (destination in TopLevelDestination.entries) {
            val label = stringResource(destination.label)
            val selected = destination == current
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(destination) },
                icon = { TabIcon(destination, selected, pending, stopped) },
                // On the item, because it clears the semantics of an icon that has a label.
                modifier =
                    if (destination == TopLevelDestination.TransfersTab && news != null) {
                        Modifier.semantics { stateDescription = news }
                    } else {
                        Modifier
                    },
                // `contentDescription = null` on the icon is correct **because** the label is
                // present: a screen reader would otherwise announce the same word twice.
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun TabIcon(
    destination: TopLevelDestination,
    selected: Boolean,
    pending: Int,
    stopped: Boolean,
) {
    val icon = painterResource(if (selected) destination.selectedIcon else destination.icon)
    if (destination != TopLevelDestination.TransfersTab) {
        Icon(icon, contentDescription = null)
        return
    }
    BadgedBox(
        badge = {
            if (pending > 0 || stopped) {
                val color = if (stopped) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                Badge(containerColor = color, contentColor = contentColorFor(color)) {
                    Text(listOfNotNull(pending.takeIf { it > 0 }, "!".takeIf { stopped }).joinToString(" "))
                }
            }
        },
    ) { Icon(icon, contentDescription = null) }
}

/**
 * Replace the stack with just this destination.
 *
 * Not `add`: a bottom bar is a switch between roots, not a path to walk deeper into. Pushing would
 * let a user tap between two tabs a dozen times and need a dozen Backs to leave the app.
 */
private fun NavBackStack<NavKey>.showTopLevel(destination: TopLevelDestination) {
    clear()
    add(destination.key)
}
