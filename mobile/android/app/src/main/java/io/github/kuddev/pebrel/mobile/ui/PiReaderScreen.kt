package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace
import io.github.kuddev.pebrel.mobile.session.HostCredentialStore
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

internal fun piStoreKey(desktop: String) = MessageDigest.getInstance("SHA-256")
    .digest("pi-reader-v1:$desktop".toByteArray()).joinToString("") { "%02x".format(it) }

internal suspend fun loadPiInvitation(store: HostCredentialStore, key: String) = withContext(Dispatchers.IO) {
    store.load(key)?.let { secret ->
        try { PiReaderInvitation.parse(String(secret)) } finally { secret.fill('\u0000') }
    }
}

@Composable
fun PiReaderScreen(desktop: DesktopWorkspace, pane: DesktopPane, repository: SessionRepository,
                   onTerminal: () -> Unit, onTabs: () -> Unit) {
    val context = LocalContext.current
    val store = remember { HostCredentialStore(context) }
    val storeKey = remember(desktop.id) { piStoreKey(desktop.id) }
    var invitation by remember(storeKey) { mutableStateOf(repository.piInvitations[storeKey]) }
    var loading by remember(storeKey) { mutableStateOf(invitation == null) }
    var text by remember(storeKey) { mutableStateOf("") }
    var failed by remember(storeKey) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(storeKey) {
        if (invitation == null) invitation = runCatching { loadPiInvitation(store, storeKey) }.getOrNull()
        invitation?.let { repository.piInvitations[storeKey] = it }
        loading = false
    }
    val saved = invitation
    val session = pane.agent?.session
    if (saved == null || session.isNullOrEmpty()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            PageHeader(stringResource(R.string.pi_reader_title), onTerminal)
            HelperText(stringResource(R.string.pi_reader_pair_help))
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (session.isNullOrEmpty()) HelperText(stringResource(R.string.pi_reader_wait_session))
            if (saved == null && !loading) {
                OutlinedTextField(text, { if (it.length <= 1024) { text = it.trim(); failed = false } },
                    label = { Text(stringResource(R.string.pi_reader_invitation)) },
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    enabled = !busy, isError = failed)
                if (failed) HelperText(stringResource(R.string.pi_reader_pair_error))
                Button(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val parsed = PiReaderInvitation.parse(text)
                            val secret = text.toCharArray()
                            try { withContext(Dispatchers.IO) { store.save(storeKey, secret) } }
                            finally { secret.fill('\u0000') }
                            invitation = parsed; repository.piInvitations[storeKey] = parsed; text = ""
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }, enabled = text.isNotBlank() && !busy) { Text(stringResource(R.string.pi_reader_connect)) }
            }
        }
        return
    }
    val currentDesktop by rememberUpdatedState(desktop)
    val currentPane by rememberUpdatedState(pane)
    val client = remember(saved, desktop.id, desktop.runtimeProcess, pane.id, session) {
        val process = desktop.runtimeProcess
        PiReaderConnection(saved, pane.id, session, cache = repository.piConversationCache,
            cacheKey = "${desktop.id}:${desktop.runtimeProcess}:${pane.window}:${pane.id}:$session") {
            currentDesktop.runtimeProcess == process && currentPane.agent?.kind == "pi" &&
                currentPane.agent?.session == session
        }
    }
    DisposableEffect(client) { onDispose { client.close() } }
    val delivery by client.delivery.collectAsStateWithLifecycle()
    val page by client.state.collectAsStateWithLifecycle()
    val receipt = rememberPiDeliveryNotice(delivery)
    val host = ConversationHost(title = pane.displayTitle, agentName = "Pi", ready = desktop.status == "ready",
        allowInput = desktop.allowInput, signal = "${pane.state}:${pane.sequence}",
        draftKey = "${desktop.id}:${pane.id}:pi-reader:$session", notice = when {
            !desktop.allowInput -> R.string.composer_pc_read_only_short
            page.revision != null && !page.canSend -> R.string.pi_reader_update_extension
            else -> receipt
        }, desktopActions = readerDesktopActions(desktop, pane, ConversationIdentity("pi", session)),
        onSessions = onTabs,
        onRepairPairing = {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { store.clear(storeKey) }
                    repository.piInvitations.remove(storeKey)
                    repository.piConversationCache.clear()
                    invitation = null; text = ""
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { repository.error.value = "credential_load_failed" }
            }
        })
    ConversationView(client, host, repository, onTerminal) { onImmersive ->
        val subtitle = if (page.loaded && page.state in setOf("finished", "idle"))
            "Pi · ${piActivityLabel(page.state, page.pi)}" else stringResource(R.string.pi_reader_title)
        TerminalHeader(pane.displayTitle, subtitle, desktop.status,
            onTerminal, onTabs, conversationActive = true, standalone = false, onImmersive = onImmersive,
            onRepairPairing = {
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { store.clear(storeKey) }
                        repository.piInvitations.remove(storeKey)
                        repository.piConversationCache.clear()
                        invitation = null; text = ""
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { repository.error.value = "credential_load_failed" }
                }
            })
    }
}

/** Only acknowledgements expire. Queue/error state belongs to the current page, not this timer. */
@Composable
internal fun rememberPiDeliveryNotice(receipt: PiDeliveryReceipt?): Int? {
    var visible by remember(receipt?.id) { mutableStateOf(receipt != null) }
    LaunchedEffect(receipt?.id) {
        if (receipt != null) { delay(2000); visible = false }
    }
    if (!visible) return null
    return when (receipt?.kind) {
        "choice" -> R.string.chat_choice_sent
        "message" -> R.string.chat_message_sent
        "answered" -> R.string.pi_question_answered
        "sent", "queued" -> R.string.pi_reader_sent
        "stopping" -> R.string.pi_reader_stopped
        else -> null
    }
}
