package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NewAgentSheet(desktops: List<DesktopWorkspace>, repository: SessionRepository,
    onDismiss: () -> Unit, onConnect: () -> Unit, onCreated: (String, DesktopPane) -> Unit) {
    val choices = desktops.filter { it.hasConnected }
    var hostId by remember { mutableStateOf(choices.firstOrNull { it.status == "ready" }?.id ?: choices.firstOrNull()?.id) }
    LaunchedEffect(choices.map { it.id }) {
        if (choices.none { it.id == hostId }) hostId = choices.firstOrNull { it.status == "ready" }?.id ?: choices.firstOrNull()?.id
    }
    val desktop = choices.find { it.id == hostId }
    val directoryHost = desktop?.host?.id.orEmpty()
    var cwd by remember(directoryHost) { mutableStateOf(repository.agentDirectories.recent(directoryHost).firstOrNull().orEmpty()) }
    var favorites by remember(directoryHost) { mutableStateOf(repository.agentDirectories.favorites(directoryHost)) }
    var kind by remember { mutableStateOf("pi") }
    var layout by remember { mutableStateOf("tab") }
    var targetId by remember(hostId) { mutableStateOf<Pair<Long, Long>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var hostMenu by remember { mutableStateOf(false) }
    var targetMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val target = desktop?.panes?.find { targetId == (it.window to it.id) }
    val enabled = desktop?.status == "ready" && desktop.allowInput && cwd.isNotBlank() && !busy && (layout == "tab" || target != null)
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.agent_create), style = MaterialTheme.typography.titleLarge)
            if (choices.isEmpty()) {
                HelperText(stringResource(R.string.agent_connect_first))
                Button(onClick = onConnect) { Text(stringResource(R.string.computers)) }
            } else {
                if (choices.size > 1) Box {
                    OutlinedButton({ hostMenu = true }, enabled = !busy) { Text(desktop?.host?.name.orEmpty()) }
                    DropdownMenu(hostMenu, { hostMenu = false }) {
                        choices.forEach { host -> DropdownMenuItem({ Text(host.host.name) }, {
                            hostId = host.id; hostMenu = false; failure = null
                        }) }
                    }
                } else Text(desktop?.host?.name.orEmpty(), style = MaterialTheme.typography.labelLarge)
                if (desktop?.status != "ready" || desktop.allowInput != true) {
                    HelperText(stringResource(R.string.agent_connection_required))
                    TextButton(onConnect, enabled = !busy) { Text(stringResource(R.string.computers)) }
                }
                OutlinedTextField(cwd, { cwd = it.take(2048); failure = null }, enabled = !busy, singleLine = true,
                    label = { Text(stringResource(R.string.agent_directory)) }, modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        TextButton({ repository.agentDirectories.favorite(directoryHost, cwd.trim()); favorites = repository.agentDirectories.favorites(directoryHost) },
                            enabled = cwd.isNotBlank() && !busy) {
                            Text(stringResource(if (cwd.trim() in favorites) R.string.agent_favorited else R.string.agent_favorite))
                        }
                    })
                val recent = (repository.agentDirectories.recent(directoryHost) + desktop?.panes.orEmpty().map { it.cwd })
                    .filter(String::isNotBlank).distinct().filterNot { it in favorites }.take(5)
                if (favorites.isNotEmpty()) DirectorySuggestions(stringResource(R.string.agent_favorites), favorites.take(8), !busy) { cwd = it }
                if (recent.isNotEmpty()) DirectorySuggestions(stringResource(R.string.agent_recent), recent, !busy) { cwd = it }
                Text(stringResource(R.string.agent_choose), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("claude", "codex", "pi").forEach { value ->
                        FilterChip(kind == value, { kind = value }, enabled = !busy && cwd.isNotBlank(),
                            label = { Text(if (value == "claude") "Claude" else agentLabel(value)) },
                            leadingIcon = { AgentBrand(value, Modifier.size(20.dp)) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(layout == "tab", { layout = "tab" }, enabled = !busy, label = { Text(stringResource(R.string.agent_new_tab)) })
                    FilterChip(layout != "tab", { layout = "left_right" }, enabled = !busy, label = { Text(stringResource(R.string.agent_split)) })
                }
                if (layout != "tab") {
                    Box {
                        OutlinedButton({ targetMenu = true }, enabled = !busy) {
                            Text(target?.let { "${it.id} · ${it.agent?.kind ?: it.title}" } ?: stringResource(R.string.agent_split_target))
                        }
                        DropdownMenu(targetMenu, { targetMenu = false }) {
                            desktop?.panes.orEmpty().forEach { pane ->
                                DropdownMenuItem({ Text("${pane.id} · ${pane.agent?.kind ?: pane.title}") }, {
                                    targetId = pane.window to pane.id; targetMenu = false
                                })
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(layout == "left_right", { layout = "left_right" }, enabled = !busy, label = { Text(stringResource(R.string.agent_split_right)) })
                        FilterChip(layout == "top_bottom", { layout = "top_bottom" }, enabled = !busy, label = { Text(stringResource(R.string.agent_split_below)) })
                    }
                    HelperText(stringResource(R.string.agent_split_help))
                }
                failure?.let { Text(stringResource(when (it) {
                    "agent_launch_unknown", "delivery_unknown" -> R.string.agent_launch_unknown
                    "agent_launch_failed" -> R.string.agent_launch_failed
                    else -> R.string.agent_launch_failed
                }), color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(onClick = {
                    val host = desktop ?: return@Button
                    busy = true; failure = null
                    scope.launch {
                        try {
                            val pane = repository.agentLauncher(host.id).launch(AgentLaunchChoice(cwd.trim(), kind,
                                if (layout == "tab") null else target, if (layout == "tab") "left_right" else layout),
                                target?.window ?: host.tabs.firstOrNull { it.active }?.window ?: host.windows.firstOrNull())
                            repository.agentDirectories.used(directoryHost, cwd.trim())
                            onCreated(host.id, pane)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { failure = (error as? DesktopRpcFailure)?.code ?: "agent_launch_failed" }
                        finally { busy = false }
                    }
                }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.agent_start)) }
            }
        }
    }
}

@Composable private fun DirectorySuggestions(title: String, paths: List<String>, enabled: Boolean, onSelect: (String) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        paths.forEach { path -> TextButton({ onSelect(path) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(path, Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } }
    }
}
