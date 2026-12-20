package io.github.kuddev.pebrel.mobile.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.ConversationMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ReaderSearchFilter(val label: Int) {
    All(R.string.reader_search_all), Questions(R.string.reader_search_questions),
    Errors(R.string.reader_search_errors), Changes(R.string.reader_search_changes)
}

internal fun conversationSearch(messages: List<ConversationMessage>, query: String,
                                filter: ReaderSearchFilter): List<ConversationMessage> {
    val needle = query.trim()
    return messages.filter { message ->
        val kind = if (message.role == "tool") toolKind(message.name) else null
        val eligible = when (filter) {
            ReaderSearchFilter.All -> true
            ReaderSearchFilter.Questions -> kind == ToolKind.Question
            ReaderSearchFilter.Errors -> message.error
            ReaderSearchFilter.Changes -> kind == ToolKind.Edit
        }
        eligible && (needle.isEmpty() || listOfNotNull(message.text, message.detail, message.name)
            .any { it.contains(needle, ignoreCase = true) })
    }
}

/** Reveal only the grouping that hides the selected source ID; identical text keeps distinct identity. */
internal fun revealConversationItem(items: List<ChatItem>, selected: String?): List<ChatItem> {
    if (selected == null) return items
    fun children(item: ChatItem): List<ChatItem> = when (item) {
        is ChatItem.Process -> item.items
        is ChatItem.Tools -> item.tools
        else -> emptyList()
    }
    fun contains(item: ChatItem): Boolean = item.key == selected || children(item).any { contains(it) }
    return items.flatMap { item ->
        val nested = children(item)
        if (nested.isNotEmpty() && contains(item)) revealConversationItem(nested, selected) else listOf(item)
    }
}

/** These are loaded transcript excerpts, not a new history scanner or background index. */
@Composable
internal fun ConversationSearchDialog(messages: List<ConversationMessage>, clipboard: ReaderClipboard,
                                      onSelect: (String) -> Unit, onFailure: () -> Unit, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ReaderSearchFilter.All) }
    val context = LocalContext.current
    val hits by produceState(emptyList<ConversationMessage>(), messages, query, filter) {
        value = withContext(Dispatchers.Default) { conversationSearch(messages, query, filter) }
    }
    ReaderDialog(onClose) {
        PageHeader(stringResource(R.string.reader_search), onClose)
        Text(stringResource(R.string.reader_search_scope), Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodySmall)
        val searchLabel = stringResource(R.string.reader_search_input)
        OutlinedTextField(query, { query = it.take(512) }, Modifier.fillMaxWidth().padding(12.dp)
            .semantics { contentDescription = searchLabel }, singleLine = true, label = { Text(searchLabel) })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderSearchFilter.entries.forEach { option ->
                FilterChip(filter == option, { filter = option }, label = { Text(stringResource(option.label)) })
            }
        }
        if (hits.isEmpty()) HelperText(stringResource(R.string.reader_search_empty), Modifier.padding(16.dp))
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
            items(hits, key = { it.id }) { hit ->
                val text = listOfNotNull(hit.name, hit.text, hit.detail).filter(String::isNotBlank).joinToString("\n\n")
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Column(Modifier.fillMaxWidth().testTag("search-result:${hit.id}")
                        .clickable { onSelect(hit.id) }.padding(8.dp)) {
                        Text(hit.name ?: hit.role, style = MaterialTheme.typography.labelMedium)
                        Text(searchExcerpt(text, query), maxLines = 6, overflow = TextOverflow.Ellipsis)
                        if (hit.truncated) HelperText(stringResource(R.string.reader_search_truncated))
                    }
                    Row {
                        TextButton({ clipboard.copy(text, hit.id.hashCode()) }) {
                            Text(stringResource(if (clipboard.copied == hit.id.hashCode()) R.string.reader_copied else R.string.reader_copy))
                        }
                        TextButton({
                            try {
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                                    .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                            } catch (_: Exception) { onFailure() }
                        }) { Text(stringResource(R.string.reader_share_excerpt)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

private fun searchExcerpt(text: String, query: String): String {
    val match = if (query.isBlank()) 0 else text.indexOf(query.trim(), ignoreCase = true).coerceAtLeast(0)
    val start = (match - 80).coerceAtLeast(0)
    return (if (start > 0) "…" else "") + text.substring(start).take(700)
}

@Composable
internal fun ReaderDialog(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), content = content)
        }
    }
}
