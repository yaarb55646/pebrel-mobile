package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R
import androidx.compose.ui.graphics.graphicsLayer

/** Only adjacent calls are grouped; text, questions and thought blocks are real boundaries. */
internal fun groupPiTools(items: List<ChatItem>): List<ChatItem> {
    val result = mutableListOf<ChatItem>()
    val calls = mutableListOf<ChatItem.Tool>()
    fun flush() {
        if (calls.size == 1) result += calls.single()
        else if (calls.isNotEmpty()) result += ChatItem.Tools("tools:${calls.first().key}", calls.toList())
        calls.clear()
    }
    for (item in items) {
        if (item is ChatItem.Tool) calls += item
        else { flush(); result += item }
    }
    flush()
    return result
}

@Composable
internal fun Modifier.toolFrame(failed: Boolean): Modifier {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val ink = if (failed) colors.error else colors.onSurface
    return clip(shape).background(ink.copy(alpha = if (failed) .075f else .035f))
        .border(1.dp, ink.copy(alpha = if (failed) .45f else .14f), shape)
}

@Composable
internal fun PiFoldLine(label: String, expanded: Boolean, onClick: () -> Unit,
                        failed: Boolean = false, secondary: String? = null) {
    val state = stringResource(if (expanded) R.string.pi_collapse else R.string.pi_expand)
    Row(Modifier.fillMaxWidth().toolFrame(failed).pressClickable(role = Role.Button, onClick = onClick)
        .semantics { stateDescription = state }.heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Glyph(R.drawable.ic_command, Modifier.size(15.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(listOfNotNull(label, secondary).joinToString(" · "), Modifier.weight(1f), maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Glyph(R.drawable.ic_chevron, Modifier.size(14.dp).graphicsLayer { rotationZ = if (expanded) 90f else 0f })
    }
}

/** A known user boundary plus native final-message metadata is required; incomplete pages stay intact. */
internal fun groupPiProcesses(items: List<ChatItem>, state: String): List<ChatItem> {
    val result = mutableListOf<ChatItem>()
    val turn = mutableListOf<ChatItem>()
    var user: String? = null
    fun flush(historical: Boolean) {
        val finalSource = turn.filterIsInstance<ChatItem.Assistant>().lastOrNull()?.finalSource
        val idleSettled = state == "idle" && turn.any { it is ChatItem.Assistant } &&
            turn.none { it is ChatItem.Tool && it.state !in setOf(ToolState.Done, ToolState.Failed) }
        val completed = historical || state in setOf("finished", "failed") || idleSettled
        val answers = turn.filter { (it is ChatItem.Assistant && it.finalSource == finalSource && finalSource != null) ||
            it is ChatItem.Changes }.map { it.key }.toSet()
        // Without a final answer (abort/error/old extension), preserve all text and failure details outside the fold.
        val keep = if (finalSource == null || state == "failed" && !historical) turn.filter {
            it is ChatItem.Assistant || it is ChatItem.Changes || it is ChatItem.Tool && it.state != ToolState.Done || it is ChatItem.Question
        }.map { it.key }.toSet() else answers + turn.filterIsInstance<ChatItem.Tool>()
            .filter { it.state != ToolState.Done }.map { it.key }
        val process = turn.any { it.key !in keep }
        if (user != null && completed && process && turn.none { it is ChatItem.Question && !it.answered }) {
            result += ChatItem.Process("process:$user", turn.toList(), keep)
        } else result += turn
        turn.clear()
    }
    for (item in items) {
        if (item is ChatItem.User) {
            flush(true); result += item; user = item.key
        } else turn += item
    }
    flush(false)
    return result
}

@Composable
internal fun PiProcessGroup(group: ChatItem.Process, agentName: String, actions: ChatActions) {
    var expanded by rememberSaveable(group.key) { mutableStateOf(false) }
    val intermediate = group.items.any { it is ChatItem.Assistant && it.key !in group.answerKeys }
    val tools = group.items.filterIsInstance<ChatItem.Tool>()
    val failed = tools.count { it.state == ToolState.Failed }
    val label = stringResource(if (intermediate) R.string.pi_process_with_text else R.string.pi_process)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PiFoldLine(label, expanded, { expanded = !expanded }, failed > 0,
            if (failed > 0) stringResource(R.string.pi_tools_failed, failed)
            else if (tools.isNotEmpty()) stringResource(R.string.pi_tools_summary, tools.size, tools.count { it.state == ToolState.Done }) else null)
        val visible = if (expanded) groupPiTools(group.items) else group.items.filter { it.key in group.answerKeys }
        visible.forEach { item -> key(item.key) { ChatTimelineItem(item, agentName, actions, compact = true) } }
    }
}

@Composable
internal fun PiToolsGroup(group: ChatItem.Tools, actions: ChatActions) {
    var expanded by rememberSaveable(group.key) { mutableStateOf(false) }
    val failed = group.tools.count { it.state == ToolState.Failed }
    val done = group.tools.count { it.state == ToolState.Done }
    val summary = stringResource(R.string.pi_tools_summary, group.tools.size, done)
    val status = if (failed > 0) stringResource(R.string.pi_tools_failed, failed) else null
    Column(Modifier.fillMaxWidth()) {
        PiFoldLine(listOfNotNull(summary, status).joinToString(" · "), expanded, { expanded = !expanded }, failed > 0,
            group.tools.mapNotNull { it.name }.distinct().joinToString(", "))
        if (expanded) Column(Modifier.fillMaxWidth().padding(top = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            group.tools.forEach { item -> key(item.key) { ToolCard(item, actions, compact = true) } }
        }
    }
}
