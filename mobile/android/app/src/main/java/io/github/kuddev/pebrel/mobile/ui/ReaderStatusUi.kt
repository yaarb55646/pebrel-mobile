package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.Locale

internal data class ReaderObservations(val status: ReaderStatus = ReaderStatus(),
                                       val summaries: Map<String, ReaderCompletion> = emptyMap())

@Composable
internal fun rememberReaderObservations(repository: SessionRepository, target: ReaderTerminalTarget?,
                                         enabled: Boolean, signal: String, page: ConversationPage): ReaderObservations {
    val identity = target to page.identity
    var observations by remember(identity) { mutableStateOf(ReaderObservations()) }
    val clock = remember(identity) { ReaderTurnClock() }
    val latestPage by rememberUpdatedState(page)
    val wake = remember(identity) { Channel<Unit>(Channel.CONFLATED) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(signal) { wake.trySend(Unit) }
    LaunchedEffect(identity, enabled) {
        if (!enabled) { observations = observations.copy(status = ReaderStatus()); return@LaunchedEffect }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                while (isActive) {
                    wake.tryReceive()
                    val before = latestPage
                    val status = if (target == null) ReaderStatus() else try {
                        repository.readerStatus(target)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { ReaderStatus() }
                    ensureActive()
                    val after = latestPage
                    val sameTurn = before.identity == after.identity && before.state == after.state &&
                        before.messages.lastOrNull { it.role == "user" }?.id == after.messages.lastOrNull { it.role == "user" }?.id
                    observations = ReaderObservations(status, if (sameTurn) clock.observe(after, status) else observations.summaries)
                    val active = latestPage.state in setOf("running", "waiting_input", "attention")
                    withTimeoutOrNull(if (active) 4_000L else 15_000L) { wake.receive() }
                }
            } finally { observations = observations.copy(status = ReaderStatus()) }
        }
    }
    return observations
}

@Composable
internal fun ReaderObservationLine(status: ReaderStatus, onTerminal: () -> Unit,
                                   sessionIdentity: ReaderTerminalTarget? = null) {
    status.hint?.let { hint ->
        var expanded by remember(sessionIdentity, hint) { mutableStateOf(false) }
        val colors = MaterialTheme.colorScheme
        val tone = if (hint.retrying) colors.tertiary else colors.error
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            TextButton({ expanded = !expanded }, contentPadding = PaddingValues(horizontal = 2.dp)) {
                Text(stringResource(when {
                    expanded -> R.string.reader_terminal_hide_details
                    hint.retrying -> R.string.reader_terminal_retry
                    else -> R.string.reader_terminal_error
                }), color = tone)
            }
            if (expanded) {
                Text(hint.text, color = tone, style = MaterialTheme.typography.bodySmall,
                    maxLines = 12, overflow = TextOverflow.Ellipsis)
                TextButton(onTerminal) { Text(stringResource(R.string.reader_remote_terminal)) }
            }
        }
    }
}

@Composable
internal fun ContextGauge(percent: Double?) {
    var expanded by remember { mutableStateOf(false) }
    val used = percent?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
    val label = used?.let {
        stringResource(R.string.reader_context_used, String.format(Locale.getDefault(), "%.0f", it))
    } ?: stringResource(R.string.reader_context_unknown)
    val colors = MaterialTheme.colorScheme
    val track = colors.onSurfaceVariant.copy(alpha = if (used == null) .35f else .20f)
    val ink = if ((used ?: 0.0) >= 90) colors.error else colors.primary
    Box {
        IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(48.dp)
            .testTag("reader-context").semantics { contentDescription = label }) {
            Canvas(Modifier.size(24.dp, 14.dp)) {
                val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                val diameter = size.width - stroke.width
                val origin = Offset(stroke.width / 2, stroke.width / 2)
                val arc = Size(diameter, diameter)
                drawArc(track, 180f, 180f, false, origin, arc, style = stroke)
                if (used != null && used > 0) {
                    drawArc(ink, 180f, used.toFloat() * 1.8f, false, origin, arc, style = stroke)
                }
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            Text(label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun ReaderCompletionLine(completion: ReaderCompletion) {
    val seconds = completion.seconds
    val duration = if (seconds < 60) stringResource(R.string.chat_elapsed_seconds, seconds)
        else stringResource(R.string.chat_elapsed_minutes, seconds / 60, seconds % 60)
    Text(listOfNotNull(stringResource(R.string.reader_completed_duration, duration), completion.clock).joinToString(" · "),
        Modifier.fillMaxWidth().padding(vertical = 12.dp), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
