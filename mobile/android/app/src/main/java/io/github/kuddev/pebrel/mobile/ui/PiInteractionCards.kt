package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository

@Composable
internal fun piActivityLabel(state: String, pi: PiReaderState?): String = when {
    state == "waiting_input" -> stringResource(R.string.pi_status_question)
    pi?.phase == "thinking" && state == "running" -> stringResource(R.string.pi_status_thinking)
    pi?.phase == "responding" && state == "running" -> stringResource(R.string.pi_status_responding)
    pi?.phase == "tool" && state == "running" -> stringResource(R.string.pi_status_tool, pi.tool)
    pi?.phase == "stopped" -> stringResource(R.string.pi_status_stopped)
    else -> statusLabel(state)
}

@Composable
internal fun PiTodoCard(todos: List<PiTodo>, draftKey: String, partial: Boolean = false) {
    if (todos.isEmpty()) return
    var expanded by rememberSaveable(draftKey) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val summary = stringResource(R.string.pi_todos_progress, todos.count { it.status == "completed" }, todos.size)
    val active = todos.firstOrNull { it.status == "in_progress" }
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp), GlassTier.Heavy, GlassLift.Raised)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
            Text(listOfNotNull(summary, active?.let { it.activeForm.ifBlank { it.subject } }).joinToString(" · "),
                Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            val toggleLabel = stringResource(if (expanded) R.string.pi_collapse else R.string.pi_expand)
            Text(if (expanded) "⌃" else "⌄", Modifier.padding(start = 10.dp).semantics { contentDescription = toggleLabel })
        }
        if (expanded) Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (partial) Text(stringResource(R.string.chat_tasks_partial), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            todos.forEach { task ->
                val label = stringResource(when (task.status) {
                        "completed" -> R.string.pi_todo_completed
                        "in_progress" -> R.string.pi_todo_active
                        else -> R.string.pi_todo_pending
                    })
                val tint = if (task.status == "in_progress") colors.tertiary else colors.onSurfaceVariant
                Row(Modifier.semantics(mergeDescendants = true) { stateDescription = label },
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(when (task.status) { "completed" -> "✓"; "in_progress" -> "●"; else -> "○" }, color = tint,
                        style = MaterialTheme.typography.bodySmall)
                    Text(task.subject, Modifier.weight(1f), color = tint, style = MaterialTheme.typography.bodySmall,
                        textDecoration = if (task.status == "completed") TextDecoration.LineThrough else TextDecoration.None)
                }
            }
        }
    }
}

@Composable
internal fun PiQuestionCard(question: PiQuestionnaire, draftKey: String, repository: SessionRepository,
                            enabled: Boolean, busy: Boolean, onSubmit: (List<PiAnswer>) -> Unit) {
    val draftStoreKey = "$draftKey:question:${question.id}"
    val drafts by repository.drafts.collectAsStateWithLifecycle()
    val draft = remember(drafts[draftStoreKey], question) { PiQuestionDraft.restore(drafts[draftStoreKey], question) }
    fun update(value: PiQuestionDraft) { repository.setDraft(draftStoreKey, value.encode()) }
    val q = question.questions[draft.index]
    val row = draft.rows[draft.index]
    val colors = MaterialTheme.colorScheme
    val previousLabel = stringResource(R.string.pi_question_previous)
    val nextLabel = stringResource(R.string.pi_question_next)
    val answers = draft.answers(question)
    val editable = !busy
    val density = LocalDensity.current
    val keyboardHeight = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    val maxHeight = ((LocalConfiguration.current.screenHeightDp.dp - keyboardHeight) * .48f).coerceAtLeast(100.dp)
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp), GlassTier.Heavy, GlassLift.Floating).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ update(draft.copy(index = draft.index - 1)) }, enabled = draft.index > 0 && !busy,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = previousLabel }) { Text("←") }
            Text(stringResource(R.string.pi_question_position, draft.index + 1, question.questions.size),
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton({ update(draft.copy(index = draft.index + 1)) }, enabled = draft.index < question.questions.lastIndex && !busy,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = nextLabel }) { Text("→") }
        }
        key(question.id, draft.index) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(q.text, style = MaterialTheme.typography.titleSmall)
                if (q.multiple) Text(stringResource(R.string.chat_multiple_choice), style = MaterialTheme.typography.labelMedium)
                q.options.forEach { option ->
                    val selected = !row.custom && option.label in row.selected
                    Row(Modifier.fillMaxWidth().background(if (selected) colors.primary.copy(alpha = .1f) else colors.surfaceVariant,
                        RoundedCornerShape(12.dp)).pressClickable(enabled = editable, role = Role.Button) {
                        val selection = if (!q.multiple) listOf(option.label)
                            else if (option.label in row.selected) row.selected - option.label else row.selected + option.label
                        update(draft.change(draft.index, row.copy(custom = false, selected = selection)))
                    }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (q.multiple) Checkbox(selected, onCheckedChange = null, enabled = editable)
                        else RadioButton(selected, onClick = null, enabled = editable)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(option.label, style = MaterialTheme.typography.bodyMedium)
                            if (option.description.isNotBlank()) Text(option.description, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).pressClickable(enabled = editable, role = Role.Button) {
                    update(draft.change(draft.index, row.copy(custom = true)))
                }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(row.custom, onClick = null, enabled = editable)
                    Text(stringResource(R.string.pi_question_custom))
                }
                if (row.custom) OutlinedTextField(row.text, { text ->
                    if (text.toByteArray().size <= 8192) update(draft.change(draft.index, row.copy(text = text)))
                }, enabled = editable, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5,
                    label = { Text(stringResource(R.string.pi_question_custom_hint)) })
            }
        }
        if (draft.index == question.questions.lastIndex) {
            Button(onClick = { answers?.let(onSubmit) }, enabled = enabled && editable && answers != null, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (busy) R.string.pi_question_submitting else R.string.pi_question_submit))
            }
            if (answers == null) Text(stringResource(R.string.pi_question_incomplete), style = MaterialTheme.typography.bodySmall)
        } else TextButton({ update(draft.copy(index = draft.index + 1)) }, enabled = !busy, modifier = Modifier.align(Alignment.End)) {
            Text(nextLabel)
        }
    }
}
