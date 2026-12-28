package com.maksforge.larder.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.maksforge.larder.R
import com.maksforge.larder.theme.Spacing

@Composable
internal fun MobileDataGate(
    body: String,
    button: String,
    onAgree: () -> Unit,
) = Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().belowBar()) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier
                .widthIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = Spacing.block, end = Spacing.block, bottom = STEPPER_HEIGHT),
    ) {
        Text(
            stringResource(R.string.file_metered),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.tertiary,
            textAlign = TextAlign.Center,
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.hair),
        )
        Button(onClick = onAgree, modifier = Modifier.padding(top = Spacing.base)) { Text(button) }
    }
}

private val STEPPER_HEIGHT = 48.dp + Spacing.base

/** Which large files the user has agreed to fetch on mobile data. */
internal class MobileDataAgreements(
    private val costsMobileData: (Long) -> Boolean,
) {
    private val agreed = mutableSetOf<String>()

    fun asksFirst(
        name: String,
        size: Long,
    ) = name !in agreed && costsMobileData(size)

    fun agree(name: String) {
        agreed += name
    }
}
