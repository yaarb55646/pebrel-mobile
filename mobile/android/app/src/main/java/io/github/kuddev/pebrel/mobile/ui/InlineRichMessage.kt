package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Same guarded offline renderer as the full reader, sized inside the conversation instead of a sheet. */
@Composable
internal fun InlineRichMessage(item: ChatItem.Assistant, actions: ChatActions) {
    val colors = MaterialTheme.colorScheme.readerColors()
    val copyLabel = stringResource(R.string.reader_copy)
    val copiedLabel = stringResource(R.string.reader_copied)
    val imageLabel = stringResource(R.string.reader_open_image)
    val uri = LocalUriHandler.current
    val document by produceState<ReaderDocument?>(null, item.source, colors, copyLabel, imageLabel) {
        value = withContext(Dispatchers.Default) {
            embeddedReaderDocument(prepareReader(item.source, "message.md", true, colors, copyLabel, imageLabel))
        }
    }
    var height by remember(item.key, document?.token) { mutableIntStateOf(120) }
    val prepared = document
    if (prepared == null) {
        ChatBlocks(item.document.blocks, "${item.key}/", actions)
    } else {
        ReaderWebView(prepared, colors, actions.clipboard.copied, copyLabel, copiedLabel, null,
            onCopy = { index -> actions.clipboard.copy(prepared.code[index], index) },
            onLink = { uri.openUri(it) }, modifier = Modifier.fillMaxWidth().height(height.coerceIn(32, 1800).dp),
            onContentHeight = { height = it })
        // Large messages retain bounded WebView height; the full reader remains an accessible escape.
        TextButton({ actions.onReader(item.source) }) {
            Text(stringResource(if (height > 1800) R.string.chat_rich_full else R.string.chat_rich_reader))
        }
    }
}

internal fun embeddedReaderDocument(document: ReaderDocument): ReaderDocument = document.copy(
    html = document.html.replace("<head>", "<head><meta name=\"pebrel-document\" content=\"${document.token}\">")
        .replace("</style>", """
        main{max-width:none;padding:2px 0 4px;margin:0;display:flow-root}
        main>:first-child{margin-top:0}main>:last-child{margin-bottom:0}
        body{font-size:16px;line-height:1.6875}html,body{overflow-wrap:anywhere}
        </style>
    """.trimIndent()).replace("</body>",
            "<script src=\"https://reader.pebrel.local/reader/embedded.js\"></script></body>"))
