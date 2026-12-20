package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.ReaderTerminalTarget
import io.github.kuddev.pebrel.mobile.connection.DesktopPane
import io.github.kuddev.pebrel.mobile.connection.ConversationIdentity
import io.github.kuddev.pebrel.mobile.git.DesktopGitTarget
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace

internal data class ReaderDesktopActions(val terminal: ReaderTerminalTarget?, val git: DesktopGitTarget?)

internal fun readerDesktopActions(desktop: DesktopWorkspace, pane: DesktopPane, expected: ConversationIdentity): ReaderDesktopActions {
    if (pane.agent?.kind != expected.kind || pane.agent.session != expected.session) return ReaderDesktopActions(null, null)
    return ReaderDesktopActions(ReaderTerminalTarget.capture(desktop, pane),
    if (pane.sshDestination == null && pane.cwd.isNotBlank()) DesktopGitTarget(desktop.id, pane.window, pane.id,
        pane.cwd, desktop.connectionGeneration, desktop.runtimeProcess) else null,
    )
}

/** This is the live terminal, not a simulated native approval or a second Agent process. */
@Composable
internal fun ReaderTerminalPanel(target: ReaderTerminalTarget, repository: SessionRepository, onClose: () -> Unit) {
    val desktops by repository.desktops.collectAsStateWithLifecycle()
    val current = desktops.find { it.id == target.desktop }
    var invalidated by remember(target) { mutableStateOf(false) }
    val valid = !invalidated && target.matches(current)
    LaunchedEffect(valid) { if (!valid) invalidated = true }
    var mode by rememberSaveable(target) { mutableIntStateOf(0) }
    val titles = listOf(R.string.reader_controls_questions, R.string.reader_controls_messages, R.string.reader_controls_advanced)
    val hints = listOf(R.string.reader_controls_question_help, R.string.reader_controls_message_help, R.string.reader_controls_advanced_help)
    val header: @Composable (@Composable () -> Unit) -> Unit = { scrollMenu ->
        PageHeader(stringResource(R.string.reader_controls), onClose) { scrollMenu() }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            titles.forEachIndexed { index, label ->
                FilterChip(mode == index, { mode = index }, label = { Text(stringResource(label)) })
            }
        }
        HelperText(stringResource(hints[mode]), Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
    }
    ReaderDialog(onClose) {
        if (valid && current != null) {
            val pane = current.panes.first { it.window == target.window && it.id == target.pane }
            Box(Modifier.weight(1f)) {
                DesktopTerminalScreen(current, pane, repository, onClose, onClose, readerTarget = target, readerHeader = header)
            }
        } else {
            header {}
            HelperText(stringResource(R.string.reader_controls_replaced), Modifier.padding(20.dp))
        }
    }
}
