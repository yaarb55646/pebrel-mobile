package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R

private const val INITIAL_FILE_COUNT = 5
private const val PREVIEW_CHAR_LIMIT = 4_000

@Composable
internal fun ChangesRow(item: ChatItem.Changes) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    var selected by remember(item.key) { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceVariant.copy(alpha = .4f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(pluralStringResource(R.plurals.reader_recorded_files_changed, item.files.size, item.files.size),
            style = MaterialTheme.typography.labelLarge)
        if (item.incomplete) Text(stringResource(R.string.reader_changes_partial),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        val visible = if (expanded) item.files else item.files.take(INITIAL_FILE_COUNT)
        visible.forEach { path ->
            val lastEdit = item.edits.getValue(path).last()
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .pressClickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_changes_view),
                    onClick = { selected = path }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(path, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
                Text(stringResource(lastEdit.kind.label), style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant)
                Glyph(R.drawable.ic_chevron, Modifier.size(14.dp), colors.onSurfaceVariant)
            }
        }
        if (item.files.size > INITIAL_FILE_COUNT) TextButton({ expanded = !expanded }) {
            Text(if (expanded) stringResource(R.string.reader_changes_fewer_files)
                else stringResource(R.string.reader_changes_all_files, item.files.size))
        }
    }
    selected?.let { path ->
        val edits = item.edits[path] ?: return@let
        RecordedChangesDialog(path, edits) { selected = null }
    }
}

private val FileEditKind.label: Int
    get() = when (this) {
        FileEditKind.Added -> R.string.reader_change_added
        FileEditKind.Updated -> R.string.reader_change_updated
        FileEditKind.Deleted -> R.string.reader_change_deleted
        FileEditKind.Moved -> R.string.reader_change_moved
        FileEditKind.Written -> R.string.reader_change_written
    }

@Composable
private fun RecordedChangesDialog(path: String, edits: List<RecordedFileEdit>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reader_changes_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp).testTag("recorded-edits"),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    SelectionContainer {
                        Text(path, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                    }
                }
                items(edits) { edit -> RecordedOperation(edit) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun RecordedOperation(edit: RecordedFileEdit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(edit.kind.label), style = MaterialTheme.typography.labelMedium)
        when (val content = edit.content) {
            is RecordedEditContent.Patch -> {
                Text(stringResource(R.string.reader_change_patch), style = MaterialTheme.typography.labelSmall)
                PreviewCode(content.text, isPatch = true)
            }
            is RecordedEditContent.Replacement -> {
                Text(stringResource(R.string.reader_change_before), style = MaterialTheme.typography.labelSmall, color = colors.error)
                PreviewCode(content.old)
                Text(stringResource(R.string.reader_change_after), style = MaterialTheme.typography.labelSmall, color = colors.primary)
                PreviewCode(content.new)
            }
            is RecordedEditContent.Written -> {
                Text(stringResource(R.string.reader_change_new_only), style = MaterialTheme.typography.labelSmall)
                PreviewCode(content.text)
            }
            null -> Text(stringResource(R.string.reader_change_no_preview),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PreviewCode(text: String, isPatch: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val clipped = text.length > PREVIEW_CHAR_LIMIT
    val visible = text.take(PREVIEW_CHAR_LIMIT).let { if (clipped) it.trimEnd(Char::isHighSurrogate) else it }
    val body = remember(visible, isPatch, colors) {
        buildAnnotatedString {
            if (isPatch) {
                visible.lineSequence().forEachIndexed { index, line ->
                    if (index > 0) append('\n')
                    val color = when (line.firstOrNull()) {
                        '-' -> colors.error
                        '+' -> colors.primary
                        else -> colors.onSurface
                    }
                    withStyle(SpanStyle(color = color)) { append(line) }
                }
            } else append(visible)
        }
    }
    if (visible.isEmpty()) Text(stringResource(R.string.reader_change_empty), style = MaterialTheme.typography.bodySmall)
    else SelectionContainer {
        Text(body, Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(colors.surfaceVariant.copy(alpha = .5f))
            .padding(8.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
    if (clipped) Text(stringResource(R.string.reader_change_preview_limited),
        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
}
