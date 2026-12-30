package com.maksforge.larder.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.maksforge.larder.theme.Spacing

/** In landscape a sheet is lower than its rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScrollingSheet(
    onDismiss: () -> Unit,
    opensFully: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = opensFully),
) {
    Column(Modifier.verticalScroll(rememberScrollState()), content = content)
}

@Composable
fun SheetRow(
    text: String,
    onClick: () -> Unit,
    hint: String? = null,
) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(Spacing.base),
    verticalArrangement = Arrangement.spacedBy(Spacing.hair),
) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
    if (hint != null) {
        Text(
            hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
