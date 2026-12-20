package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R

/** Copyable instructions only: opening this guide never changes a running Agent. */
@Composable
internal fun TerminalModeGuide(agentKind: String?, applicationScroll: Boolean?, onDismiss: () -> Unit) {
    var copyFailed by remember(agentKind) { mutableStateOf(false) }
    val clipboard = rememberReaderClipboard("Pebrel ${agentKind.orEmpty()}") { copyFailed = true }
    val command = when (agentKind) {
        "pi" -> "pi --tui-mode regular"
        "codex" -> "codex --no-alt-screen"
        "claude" -> "/tui classic"
        else -> null
    }
    val agentHelp = when (agentKind) {
        "pi" -> R.string.terminal_mode_pi
        "codex" -> R.string.terminal_mode_codex
        "claude" -> R.string.terminal_mode_claude
        else -> R.string.terminal_mode_other
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.terminal_mode_guide)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(when (applicationScroll) {
                    false -> R.string.terminal_mode_local_ready
                    true -> R.string.terminal_mode_fullscreen
                    null -> R.string.terminal_mode_unknown
                }))
                Text(stringResource(agentHelp))
                if (command != null) {
                    SelectionContainer { Text(command, fontFamily = LocalTerminalFont.current) }
                    TextButton({ copyFailed = false; clipboard.copy(command, 0) }, Modifier.testTag("terminal-mode-command-copy")) {
                        Text(stringResource(if (clipboard.copied == 0) R.string.reader_copied else R.string.reader_copy))
                    }
                }
                if (copyFailed) Text(stringResource(R.string.reader_copy_failed), color = MaterialTheme.colorScheme.error)
                HelperText(stringResource(R.string.terminal_mode_limits))
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } })
}
