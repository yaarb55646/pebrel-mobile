package io.github.kuddev.pebrel.mobile.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.ReaderCompletion

/** What timeline rows may do; the screen owns transport, clipboard and navigation. */
@Stable
internal class ChatActions(
    val clipboard: ReaderClipboard,
    val onReader: (String) -> Unit,
    val onTerminal: () -> Unit,
)

private const val PREVIEW_LINES = 40

@Composable
internal fun ChatTimeline(
    items: List<ChatItem>,
    working: Boolean,
    activity: String,
    agentName: String,
    listState: LazyListState,
    contentPadding: PaddingValues,
    hasOlder: Boolean,
    olderEnabled: Boolean,
    onOlder: () -> Unit,
    actions: ChatActions,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    questionInComposer: Boolean = false,
    runState: String = "unknown",
    focusedMessage: String? = null,
    focusRequest: Int = 0,
    agentKind: String = agentName.lowercase(),
    summaries: Map<String, ReaderCompletion> = emptyMap(),
    olderLoading: Boolean = false,
    historyNotice: String? = null,
    hasNewer: Boolean = false,
    restoreKey: String? = null,
    restoreOffset: Int = 0,
    onRestored: () -> Unit = {},
) {
    val displayed = remember(items, compact, runState, focusedMessage) {
        revealConversationItem(if (compact) groupPiTools(groupPiProcesses(items, runState)) else items, focusedMessage)
    }
    LaunchedEffect(restoreKey, displayed) {
        if (restoreKey != null && displayed.isNotEmpty()) {
            val extra = (if (hasOlder) 1 else 0) + (if (hasNewer) 1 else 0)
            val position = displayed.indexOfFirst { item -> item.key == restoreKey ||
                item is ChatItem.Process && item.items.any { it.key == restoreKey } ||
                item is ChatItem.Tools && item.tools.any { it.key == restoreKey } }
            val index = when {
                restoreKey == "older" && hasOlder -> 0
                restoreKey == "history-window" && hasNewer -> if (hasOlder) 1 else 0
                position >= 0 -> position + extra
                else -> extra
            }
            listState.scrollToItem(index, restoreOffset)
            onRestored()
        }
    }
    LaunchedEffect(focusRequest) {
        if (focusRequest > 0) {
            val index = displayed.indexOfFirst { it.key == focusedMessage }
            if (index >= 0) listState.scrollToItem(index + (if (hasOlder) 1 else 0) + (if (hasNewer) 1 else 0))
        }
    }
    // Android's edge stretch records the list into a RenderNode. Like backdrop
    // capture, that can crash HWUI when replaying an embedded WebView GL functor.
    val overscroll = if (conversationCanSampleBackdrop(items)) rememberOverscrollEffect() else null
    LazyColumn(modifier.testTag("conversation-timeline"), state = listState, contentPadding = contentPadding,
        overscrollEffect = overscroll,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
        if (hasOlder) item("older", contentType = "older") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TextButton(onOlder, enabled = olderEnabled) {
                    if (olderLoading) CircularProgressIndicator(Modifier.size(16.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                    Text(stringResource(if (olderLoading) R.string.reader_history_loading else R.string.chat_older))
                }
                historyNotice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (hasNewer) item("history-window", contentType = "notice") {
            Text(stringResource(R.string.reader_history_window), style = MaterialTheme.typography.labelSmall)
        }
        itemsIndexed(displayed, key = { _, item -> item.key }, contentType = { _, item -> item::class }) { index, item ->
            Column(Modifier.fillMaxWidth().padding(top = if (compact && item is ChatItem.User && item != items.firstOrNull()) 18.dp else 0.dp)
                .testTag("chat-row:${item.key}")) {
                if (item !is ChatItem.User && (index == 0 || displayed[index - 1] is ChatItem.User)) {
                    Row(Modifier.padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        AgentAvatar(agentKind, Modifier.size(30.dp))
                        Text(agentName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ChatTimelineItem(item, agentName, actions, compact, questionInComposer,
                    if (item.key == focusedMessage) focusRequest else 0)
                val keys = when (item) {
                    is ChatItem.Process -> item.items.map { it.key }
                    is ChatItem.Tools -> item.tools.map { it.key }
                    else -> listOf(item.key)
                }
                keys.asReversed().firstNotNullOfOrNull { summaries[it] }?.let { ReaderCompletionLine(it) }
            }
        }
        if (working) item("working", contentType = "working") { WorkingRow(activity) }
    }
}

@Composable
internal fun ChatTimelineItem(item: ChatItem, agentName: String, actions: ChatActions, compact: Boolean,
                              questionInComposer: Boolean = false, reveal: Int = 0) {
    when (item) {
        is ChatItem.User -> UserMessage(item, actions)
        is ChatItem.Assistant -> AssistantMessage(item, agentName, actions)
        is ChatItem.Thinking -> ThinkingMessage(item, actions, compact, reveal)
        is ChatItem.Tool -> ToolCard(item, actions, compact, reveal)
        is ChatItem.Tools -> PiToolsGroup(item, actions)
        is ChatItem.Process -> PiProcessGroup(item, agentName, actions)
        is ChatItem.Changes -> ChangesRow(item)
        is ChatItem.Question -> AskedQuestionCard(item, actions.onTerminal, questionInComposer)
    }
}

@Composable
private fun ThinkingMessage(item: ChatItem.Thinking, actions: ChatActions, compact: Boolean, reveal: Int = 0) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    LaunchedEffect(reveal) { if (reveal > 0) expanded = true }
    Column(Modifier.fillMaxWidth()) {
        if (compact) PiFoldLine(stringResource(if (expanded) R.string.chat_thinking_hide else R.string.chat_thinking_show),
            expanded, { expanded = !expanded }) else TextButton({ expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.chat_thinking_hide else R.string.chat_thinking_show))
        }
        if (expanded) {
            SelectionContainer {
                if (compact) Text(item.source.trim('\r', '\n'), Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else CodeBox(item.source, stringResource(R.string.chat_thinking), item.key.hashCode(), actions.clipboard, preview = true)
            }
            if (compact) TextButton({ actions.clipboard.copy(item.source, item.key.hashCode()) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(stringResource(if (actions.clipboard.copied == item.key.hashCode()) R.string.reader_copied else R.string.reader_copy))
            }
            if (item.truncated) ClippedNotice()
        }
    }
}

@Composable
private fun UserMessage(item: ChatItem.User, actions: ChatActions) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
    Row(Modifier.fillMaxWidth().padding(start = 40.dp), horizontalArrangement = Arrangement.End) {
        Column(Modifier.clip(shape).background(colors.primary.copy(alpha = .09f).compositeOver(colors.background))
            .padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(stringResource(R.string.reader_me), Modifier.padding(bottom = 5.dp), style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant)
            SelectionContainer { ChatBlocks(item.document.blocks, "${item.key}/", actions) }
            item.rawSource?.let { raw ->
                var show by rememberSaveable(item.key) { mutableStateOf(false) }
                TextButton({ show = !show }) { Text(stringResource(R.string.reader_raw_reply)) }
                if (show) CodeBox(raw, null, "${item.key}/raw".hashCode(), actions.clipboard, preview = true)
            }
            if (item.truncated) ClippedNotice()
        }
    }
}

@Composable
private fun AssistantMessage(item: ChatItem.Assistant, agentName: String, actions: ChatActions) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.document.rich) InlineRichMessage(item, actions)
        else SelectionContainer { ChatBlocks(item.document.blocks, "${item.key}/", actions) }
        if (item.truncated) ClippedNotice()
    }
}

@Composable
private fun ClippedNotice() {
    Text(stringResource(R.string.chat_content_clipped), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val ChatBody: TextStyle @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 27.sp)

@Composable
internal fun ChatBlocks(blocks: List<ChatBlock>, path: String, actions: ChatActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEachIndexed { index, block -> ChatBlockView(block, "$path$index", actions) }
    }
}

@Composable
private fun ChatBlockView(block: ChatBlock, path: String, actions: ChatActions) {
    val colors = MaterialTheme.colorScheme
    when (block) {
        is ChatBlock.Paragraph -> Text(block.text, style = ChatBody, color = colors.onSurface)
        is ChatBlock.Heading -> Text(block.text, Modifier.padding(top = 4.dp), color = colors.onSurface, style = when (block.level) {
            1 -> MaterialTheme.typography.titleLarge
            2 -> MaterialTheme.typography.titleMedium
            else -> MaterialTheme.typography.titleSmall
        })
        is ChatBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(colors.outlineVariant))
            Column(Modifier.padding(start = 10.dp)) {
                CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides colors.onSurfaceVariant) {
                    ChatBlocks(block.blocks, "$path/", actions)
                }
            }
        }
        is ChatBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEachIndexed { index, item ->
                Row {
                    val marker = when {
                        item.checked == true -> "☑"
                        item.checked == false -> "☐"
                        block.ordered -> "${block.start + index}."
                        else -> "•"
                    }
                    Text(marker, Modifier.widthIn(min = 22.dp).padding(end = 6.dp), style = ChatBody,
                        color = colors.onSurfaceVariant, textAlign = TextAlign.End)
                    Box(Modifier.weight(1f)) { ChatBlocks(item.blocks, "$path/$index/", actions) }
                }
            }
        }
        is ChatBlock.Code -> CodeBox(block.text, block.language.ifBlank { null }, path.hashCode(), actions.clipboard)
        is ChatBlock.Math -> CodeBox(block.source, "LaTeX", path.hashCode(), actions.clipboard)
        is ChatBlock.Table -> ChatTable(block)
        ChatBlock.Rule -> HorizontalDivider(thickness = GlassHairline, color = glassPalette().hairline)
    }
}

/** Raw text with its own copy action. Long output starts collapsed so layout stays bounded. */
@Composable
internal fun CodeBox(text: String, label: String?, copyKey: Int, clipboard: ReaderClipboard, preview: Boolean = false,
                     showHeader: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val palette = glassPalette()
    val shape = RoundedCornerShape(12.dp)
    val lines = remember(text) { text.count { it == '\n' } + 1 }
    var all by rememberSaveable(copyKey) { mutableStateOf(false) }
    val shown = remember(text, all) {
        if (!preview || all || lines <= PREVIEW_LINES) text else text.lineSequence().take(PREVIEW_LINES).joinToString("\n")
    }
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHighest.copy(alpha = .7f))
        .border(GlassHairline, palette.hairline, shape)) {
        // Selecting a message copies its words, not the controls' labels.
        if (showHeader) DisableSelection {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = palette.textTertiary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val copied = clipboard.copied == copyKey
                TextButton({ clipboard.copy(text, copyKey) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(stringResource(if (copied) R.string.reader_copied else R.string.reader_copy),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Text(shown, Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            style = TextStyle(fontFamily = LocalTerminalFont.current, fontSize = 13.sp, lineHeight = 19.sp),
            color = colors.onSurface, softWrap = false)
        if (preview && lines > PREVIEW_LINES) DisableSelection {
            TextButton({ all = !all }, Modifier.padding(start = 4.dp)) {
                Text(if (all) stringResource(R.string.chat_show_less) else stringResource(R.string.chat_show_all, lines),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Columns size to their widest cell, so header and body stay aligned while the table scrolls. */
@Composable
private fun ChatTable(table: ChatBlock.Table) {
    val colors = MaterialTheme.colorScheme
    val palette = glassPalette()
    val shape = RoundedCornerShape(10.dp)
    val columns = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (columns == 0) return
    val rows = listOf(table.header) + table.rows
    // Row edges measured in this frame's layout, read by the same frame's draw.
    val edges = remember(table) { IntArray(rows.size + 1) }
    val headerFill = colors.onSurface.copy(alpha = .05f)
    val rule = palette.hairline
    Box(Modifier.clip(shape).border(GlassHairline, rule, shape).horizontalScroll(rememberScrollState())) {
        Layout(content = {
            rows.forEachIndexed { rowIndex, row ->
                for (column in 0 until columns) {
                    val header = rowIndex == 0 && table.header.isNotEmpty()
                    Text(row.getOrNull(column) ?: AnnotatedString(""), Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (header) FontWeight.SemiBold else null),
                        color = colors.onSurface, textAlign = table.alignments.getOrNull(column) ?: TextAlign.Start)
                }
            }
        }, modifier = Modifier.drawBehind {
            if (table.header.isNotEmpty()) drawRect(headerFill, size = Size(size.width, edges[1].toFloat()))
            val stroke = GlassHairline.toPx()
            for (row in 1 until rows.size) drawRect(rule, Offset(0f, edges[row] - stroke / 2), Size(size.width, stroke))
        }) { measurables, _ ->
            val maxCell = 280.dp.roundToPx()
            val widths = IntArray(columns) { column ->
                rows.indices.maxOf { row -> measurables[row * columns + column].maxIntrinsicWidth(Constraints.Infinity) }
                    .coerceAtMost(maxCell)
            }
            val placeables = measurables.mapIndexed { index, cell -> cell.measure(Constraints.fixedWidth(widths[index % columns])) }
            for (row in rows.indices) {
                edges[row + 1] = edges[row] + (0 until columns).maxOf { placeables[row * columns + it].height }
            }
            layout(widths.sum(), edges[rows.size]) {
                for (row in rows.indices) {
                    var x = 0
                    for (column in 0 until columns) {
                        placeables[row * columns + column].place(x, edges[row])
                        x += widths[column]
                    }
                }
            }
        }
    }
}

@DrawableRes
private fun toolIcon(kind: ToolKind): Int = when (kind) {
    ToolKind.Shell -> R.drawable.ic_terminal
    ToolKind.Read -> R.drawable.ic_file_text
    ToolKind.Edit -> R.drawable.ic_edit
    ToolKind.Search -> R.drawable.ic_search
    ToolKind.Web -> R.drawable.ic_cloud
    ToolKind.Task -> R.drawable.ic_brackets_curly
    ToolKind.Todo -> R.drawable.ic_list_dashes
    ToolKind.Question -> R.drawable.ic_chat
    ToolKind.Other -> R.drawable.ic_command
}

@Composable
private fun toolStateLabel(state: ToolState): String = stringResource(when (state) {
    ToolState.Running -> R.string.chat_tool_running
    ToolState.Waiting -> R.string.chat_tool_waiting
    ToolState.Pending -> R.string.chat_tool_pending
    ToolState.Done -> R.string.chat_tool_done
    ToolState.Failed -> R.string.chat_tool_failed
})

@Composable
internal fun ToolCard(item: ChatItem.Tool, actions: ChatActions, compact: Boolean = false, reveal: Int = 0) {
    val colors = MaterialTheme.colorScheme
    val palette = glassPalette()
    val motion = rememberPebrelMotion()
    val shape = RoundedCornerShape(14.dp)
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    LaunchedEffect(reveal) { if (reveal > 0) expanded = true }
    val failed = item.state == ToolState.Failed
    val stateLabel = toolStateLabel(item.state)
    val name = toolDisplayName(item.name) ?: stringResource(R.string.chat_tool_result)
    val rotation by animateFloatAsState(if (expanded) 90f else 0f, motion.toggleSpring(), label = "tool-chevron")
    Column(Modifier.fillMaxWidth().animateContentSize(motion.expandSpring()).then(if (compact) Modifier.toolFrame(failed) else Modifier.clip(shape)
        .background(if (failed) colors.error.copy(alpha = .08f) else colors.onSurface.copy(alpha = .035f))
        .border(GlassHairline, if (failed) colors.error.copy(alpha = .4f) else palette.hairline, shape))) {
        Row(Modifier.fillMaxWidth().pressClickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = stateLabel }
            .heightIn(min = if (compact) 40.dp else 48.dp).padding(horizontal = if (compact) 10.dp else 12.dp,
                vertical = if (compact) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 10.dp)) {
            Glyph(toolIcon(item.kind), Modifier.size(if (compact) 15.dp else 18.dp), if (failed) colors.error else colors.onSurfaceVariant)
            if (compact) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, Modifier.widthIn(max = 124.dp), style = MaterialTheme.typography.labelMedium,
                    color = if (failed) colors.error else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.summary.isNotEmpty()) Text(item.summary, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (failed) colors.error else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.summary.isNotEmpty()) Text(item.summary, style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = LocalTerminalFont.current), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ToolStateMark(item.state, stateLabel)
            Glyph(R.drawable.ic_chevron, Modifier.size(14.dp).graphicsLayer { rotationZ = rotation })
        }
        if (expanded) Column(Modifier.fillMaxWidth().padding(start = if (compact) 34.dp else 40.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item.input.isNotBlank()) CodeBox(item.input, stringResource(R.string.chat_tool_input),
                "${item.key}/input".hashCode(), actions.clipboard, preview = true)
            item.output?.takeIf(String::isNotEmpty)?.let { output ->
                CodeBox(output, stringResource(R.string.chat_tool_output), "${item.key}/output".hashCode(), actions.clipboard, preview = true)
            }
            if (item.truncated) ClippedNotice()
        }
    }
}

@Composable
private fun ToolStateMark(state: ToolState, label: String) {
    val colors = MaterialTheme.colorScheme
    when (state) {
        ToolState.Running -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = colors.primary)
        ToolState.Done -> Glyph(R.drawable.ic_check, Modifier.size(16.dp), colors.onSurfaceVariant)
        // Words, not hue alone, for the states that ask for attention.
        ToolState.Failed -> Text(label, style = MaterialTheme.typography.labelMedium, color = colors.error)
        ToolState.Waiting -> Text(label, style = MaterialTheme.typography.labelMedium, color = colors.primary)
        ToolState.Pending -> Box(Modifier.size(8.dp).border(1.dp, colors.onSurfaceVariant, CircleShape))
    }
}

/** Display-only: answering goes through the desktop's prompt identity, or the terminal. */
@Composable
internal fun AskedQuestionCard(item: ChatItem.Question, onTerminal: () -> Unit, inComposer: Boolean) {
    val colors = MaterialTheme.colorScheme
    val palette = glassPalette()
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.primary.copy(alpha = .06f))
        .border(GlassHairline, palette.hairline, shape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Glyph(R.drawable.ic_chat, Modifier.size(16.dp), colors.primary)
            Text(stringResource(if (item.async) R.string.codex_questions else R.string.chat_question), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                color = colors.primary)
            if (item.answered) Text(stringResource(R.string.chat_question_answered), style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant)
        }
        item.questions.forEach { question ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (question.header.isNotEmpty()) Text(question.header, style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary)
                Text(question.question, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
                if (question.multiple) Text(stringResource(R.string.chat_multiple_choice), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant)
                question.options.forEachIndexed { index, option -> OptionRow(index + 1, option.label, option.description) }
            }
        }
        if (item.answered && !item.result.isNullOrBlank()) {
            var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
            SelectionContainer { Text(item.result, style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis) }
            TextButton({ expanded = !expanded }) { Text(stringResource(if (expanded) R.string.pi_collapse else R.string.pi_expand)) }
        }
        if (!item.answered) {
            if (item.async) TextButton(onTerminal, Modifier.align(Alignment.End)) { Text(stringResource(R.string.codex_check_terminal)) }
            else if (inComposer) Text(stringResource(R.string.pi_question_below), style = MaterialTheme.typography.labelMedium)
            else TextButton(onTerminal, Modifier.align(Alignment.End)) { Text(stringResource(R.string.chat_question_terminal)) }
        }
    }
}

@Composable
internal fun OptionNumber(number: Int, selected: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(24.dp).clip(CircleShape).background(if (selected) colors.primary else colors.onSurface.copy(alpha = .08f)),
        contentAlignment = Alignment.Center) {
        Text("$number", style = MaterialTheme.typography.labelMedium, color = if (selected) colors.onPrimary else colors.onSurface)
    }
}

@Composable
private fun OptionRow(number: Int, label: String, description: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OptionNumber(number)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            if (description.isNotEmpty()) Text(description, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WorkingRow(activity: String) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = MaterialTheme.colorScheme.primary)
        Text(activity.ifEmpty { stringResource(R.string.chat_working) }, style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
