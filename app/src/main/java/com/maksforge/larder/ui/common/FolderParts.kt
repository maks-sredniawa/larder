package com.maksforge.larder.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.maksforge.larder.R
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.theme.Spacing

enum class Mark { Dot, Ring, Square }

/** The shape says the state too, for anyone who cannot tell the colours apart. */
private data class Status(
    val text: String,
    val color: Color,
    val mark: Mark,
    val textColor: Color = color,
)

@Composable
fun StatusLine(
    pane: Pane,
    status: ServerStatus?,
    inDemo: Boolean,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val free =
        if (inDemo) {
            stringResource(R.string.demo_status)
        } else {
            status?.let { stringResource(R.string.files_free, context.sizeText(it.freeBytes)) }
        }
    StatusLine(
        when (pane) {
            Pane.Unreachable -> Status(stringResource(R.string.files_cant_reach), colors.tertiary, Mark.Ring)
            is Pane.Problem -> Status(stringResource(R.string.files_problem), colors.tertiary, Mark.Ring)
            Pane.Revoked -> Status(stringResource(R.string.files_revoked), colors.error, Mark.Square)
            Pane.OtherKey -> Status(stringResource(R.string.files_other_key), colors.error, Mark.Square)
            else -> {
                val text = free ?: stringResource(R.string.files_connecting)
                Status(text, colors.primary, Mark.Dot, colors.onSurfaceVariant)
            }
        },
    )
}

/** Called from one place, so the node stays and TalkBack announces the new text. */
@Composable
private fun StatusLine(status: Status) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.hair),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusMark(status.mark, status.color)
        Text(
            status.text,
            style = MaterialTheme.typography.bodySmall,
            color = status.textColor,
            modifier = Modifier.announcedWhen(true),
        )
    }
}

@Composable
fun StatusMark(
    mark: Mark,
    color: Color,
) {
    val shape =
        when (mark) {
            Mark.Dot -> Modifier.background(color, CircleShape)
            Mark.Ring -> Modifier.border(2.dp, color, CircleShape)
            Mark.Square -> Modifier.background(color, RectangleShape)
        }
    Box(Modifier.size(8.dp).then(shape))
}

@Composable
fun Breadcrumb(
    folder: List<String>,
    onOpen: (List<String>) -> Unit,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(folder, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = Spacing.tight),
    ) {
        val colors = MaterialTheme.colorScheme
        for (depth in 0..folder.size) {
            val last = depth == folder.size
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .then(
                            if (last) {
                                Modifier.semantics(mergeDescendants = true) { heading() }
                            } else {
                                Modifier.clickable(role = Role.Button) { onOpen(folder.take(depth)) }
                            },
                        ).padding(horizontal = Spacing.tight),
            ) {
                Text(
                    if (depth == 0) stringResource(R.string.files_all) else folder[depth - 1],
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) colors.onSurface else colors.onSurfaceVariant,
                )
            }
            if (!last) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun NewFolderDialog(
    parent: String,
    onDismiss: () -> Unit,
    onCreate: (String, (FolderProblem?) -> Unit) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<FolderProblem?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun create() {
        val wanted = name.trim()
        if (wanted.isEmpty() || busy) return
        if ('/' in wanted || wanted == "." || wanted == "..") {
            problem = FolderProblem.NotAllowed
        } else {
            busy = true
            onCreate(wanted) {
                // The dialog can still take a press while it closes, and the new folder may be the open one by then.
                busy = it == null
                problem = it
                if (it == null) onDismiss()
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_folder)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    problem = null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { create() }),
                label = { Text(stringResource(R.string.folder_name)) },
                isError = problem != null,
                supportingText = {
                    Text(
                        when (problem) {
                            null -> stringResource(R.string.folder_goes_in, parent)
                            FolderProblem.Taken -> stringResource(R.string.folder_taken)
                            FolderProblem.NotAllowed -> stringResource(R.string.folder_bad)
                            FolderProblem.Failed -> stringResource(R.string.folder_failed)
                        },
                        modifier = Modifier.announcedWhen(problem != null),
                    )
                },
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = ::create,
            ) { Text(stringResource(R.string.action_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
