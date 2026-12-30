package com.maksforge.larder.ui.pair

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.demo.DemoNote
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairScreen(
    link: String,
    askFirst: Boolean,
    onPaired: () -> Unit,
    onClose: () -> Unit,
    viewModel: PairViewModel =
        viewModel(factory = PairViewModel.factory(link, askFirst), extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(state.step) {
        if (state.step != PairStep.Paired) return@LaunchedEffect
        if (context.usesTalkBack()) delay(TIME_TO_SAY_PAIRED_MS)
        onPaired()
    }

    val container = (context.applicationContext as MainApplication).container
    val servers by container.servers.book.servers
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val endsDemo = servers.any { it.isDemo }

    val news = state.step.news()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pair_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.action_close)) }
                },
            )
        },
    ) { insets ->
        Column(
            Modifier
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.base)
                .semantics { paneTitle = news },
        ) {
            Text(
                stringResource(if (state.step == PairStep.Confirm) R.string.pair_link_asks else R.string.pair_with),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                state.serverName,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            when (val step = state.step) {
                PairStep.Confirm -> Confirm(state.addresses, endsDemo, onPair = viewModel::start, onClose = onClose)
                PairStep.Finding, PairStep.Paired -> Progress(news, null)
                is PairStep.Waiting -> Waiting(step.number, state.phoneName)
                is PairStep.Failed -> Failed(step.why, onRetry = viewModel::start, onClose = onClose)
            }
        }
    }
}

private const val TIME_TO_SAY_PAIRED_MS = 2_000L

private fun Context.usesTalkBack() = getSystemService<AccessibilityManager>()?.isTouchExplorationEnabled == true

/** TalkBack reads a pane's title each time it changes, and skips a live region that has only just appeared. */
@Composable
private fun PairStep.news(): String =
    when (this) {
        PairStep.Confirm -> stringResource(R.string.pair_title)
        PairStep.Finding -> stringResource(R.string.pair_finding)
        PairStep.Paired -> stringResource(R.string.pair_done)
        is PairStep.Waiting -> stringResource(R.string.pair_check) + " " + number
        is PairStep.Failed -> stringResource(why.message)
    }

private val PairFailure.message
    get() =
        when (this) {
            PairFailure.BadCode -> R.string.pair_bad_code
            PairFailure.Refused -> R.string.pair_refused
            PairFailure.Unreachable -> R.string.pair_unreachable
        }

@Composable
private fun Confirm(
    addresses: List<String>,
    endsDemo: Boolean,
    onPair: () -> Unit,
    onClose: () -> Unit,
) {
    Text(
        stringResource(R.string.pair_link_warning),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(top = Spacing.section),
    )
    Text(
        stringResource(R.string.pair_link_addresses),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.section),
    )
    Text(addresses.joinToString("\n"), style = MaterialTheme.typography.bodyLarge)
    if (endsDemo) DemoNote(stringResource(R.string.demo_pair_ends), Modifier.padding(top = Spacing.section))
    Button(onClick = onPair, modifier = Modifier.fillMaxWidth().padding(top = Spacing.section)) {
        Text(stringResource(R.string.paste_pair))
    }
    TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth().padding(top = Spacing.tight)) {
        Text(stringResource(R.string.action_cancel))
    }
}

@Composable
private fun Waiting(
    number: String,
    phoneName: String,
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.section),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(Spacing.section)) {
            Text(stringResource(R.string.pair_check), style = MaterialTheme.typography.titleSmall)
            Text(
                number,
                style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.padding(top = Spacing.tight),
            )
        }
    }
    Text(
        stringResource(R.string.pair_check_body),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.section),
    )
    Progress(stringResource(R.string.pair_waiting), stringResource(R.string.pair_shows_as, phoneName))
    Text(
        stringResource(R.string.pair_lasts),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.section),
    )
}

@Composable
private fun Progress(
    title: String,
    detail: String?,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = Spacing.section),
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Failed(
    why: PairFailure,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    Text(
        stringResource(why.message),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(vertical = Spacing.section),
    )
    if (why == PairFailure.Unreachable) {
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_retry)) }
    } else {
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_close)) }
    }
}
