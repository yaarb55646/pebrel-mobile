package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R

@Composable
internal fun TerminalScrollMenuItems(
    remote: Boolean, canControl: Boolean, applicationScroll: Boolean, historyAvailable: Boolean,
    onRemote: (Boolean) -> Unit, onDismiss: () -> Unit, failed: Boolean, onRetry: () -> Unit,
    onGuide: (() -> Unit)? = null,
) {
    if (failed) {
        HelperText(stringResource(R.string.terminal_history_failed), Modifier.widthIn(max = 280.dp).padding(16.dp))
        DropdownMenuItem(text = { Text(stringResource(R.string.retry)) },
            modifier = Modifier.testTag("terminal-history-retry-menu"),
            onClick = { onDismiss(); onRetry() })
    }
    DropdownMenuItem(text = { Text(stringResource(R.string.terminal_browse_local)) },
        trailingIcon = { RadioButton(selected = !remote, onClick = null) },
        modifier = Modifier.testTag("terminal-browse").semantics { selected = !remote },
        onClick = { onDismiss(); onRemote(false) })
    if (applicationScroll || !historyAvailable || remote) DropdownMenuItem(
        text = { Text(stringResource(R.string.terminal_scroll_remote)) },
        trailingIcon = { RadioButton(selected = remote, onClick = null, enabled = canControl) },
        enabled = canControl,
        modifier = Modifier.testTag("terminal-control").semantics { selected = remote },
        onClick = { onDismiss(); onRemote(true) })
    val hint = when {
        remote -> R.string.terminal_scroll_remote_hint
        applicationScroll -> R.string.terminal_browse_application_hint
        !historyAvailable -> R.string.terminal_browse_unavailable
        else -> null
    }
    hint?.let { HelperText(stringResource(it), Modifier.widthIn(max = 280.dp).padding(horizontal = 16.dp, vertical = 8.dp)) }
    onGuide?.let { open -> DropdownMenuItem(text = { Text(stringResource(R.string.terminal_mode_guide)) },
        modifier = Modifier.testTag("terminal-mode-guide"), onClick = { onDismiss(); open() }) }
}

@Composable
internal fun TerminalScrollMenuButton(
    modifier: Modifier = Modifier,
    menuItems: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        GlyphButton(R.drawable.ic_more, stringResource(R.string.terminal_scroll_options), { expanded = true })
        DropdownMenu(expanded, { expanded = false }) { menuItems { expanded = false } }
    }
}

/** Feedback overlays the grid, so loading and remote control never resize the viewport. */
@Composable
internal fun TerminalHistoryFeedback(
    remote: Boolean, loading: Boolean, failed: Boolean,
    onLocal: () -> Unit, onRetry: () -> Unit, onDismissFailure: () -> Unit, modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.End) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        if (failed) Surface(Modifier.widthIn(max = 280.dp), shape = MaterialTheme.shapes.small, tonalElevation = 3.dp) {
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.terminal_history_failed), Modifier.padding(top = 8.dp, end = 12.dp),
                    style = MaterialTheme.typography.bodySmall)
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onRetry, Modifier.testTag("terminal-history-retry")) { Text(stringResource(R.string.retry)) }
                    GlyphButton(R.drawable.ic_close, stringResource(R.string.close), onDismissFailure,
                        modifier = Modifier.testTag("terminal-history-dismiss"))
                }
            }
        }
        if (remote) Surface(shape = MaterialTheme.shapes.small, tonalElevation = 3.dp) {
            TextButton(onLocal, Modifier.testTag("terminal-remote-active")) {
                Text(stringResource(R.string.terminal_remote_active), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
