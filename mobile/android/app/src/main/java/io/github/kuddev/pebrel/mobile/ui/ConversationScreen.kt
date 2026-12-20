package io.github.kuddev.pebrel.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.git.DesktopGitTarget
import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest

private val replacedCodes = setOf("conversation_identity_changed", "conversation_ended", "desktop_session_changed", "method_not_found")

@Composable
fun ConversationScreen(desktop: DesktopWorkspace, pane: DesktopPane, identity: ConversationIdentity,
                       repository: SessionRepository, onTerminal: () -> Unit, onTabs: () -> Unit, onFile: (DesktopTab) -> Unit) {
    val client = remember(desktop.id, desktop.connectionGeneration, desktop.runtimeProcess, pane.window, pane.id, identity) {
        repository.desktopConversation(desktop.id, pane, identity)
    }
    val page by client.state.collectAsStateWithLifecycle()
    val host = ConversationHost(
        title = pane.displayTitle, agentName = pane.agent?.name?.ifBlank { identity.kind } ?: identity.kind,
        ready = desktop.status == "ready", allowInput = desktop.allowInput, signal = "${pane.state}:${pane.sequence}",
        draftKey = "${desktop.id}:${pane.window}:${pane.id}:chat:${identity.session}",
        notice = when {
            desktop.status != "ready" -> R.string.reader_offline
            !desktop.allowInput -> R.string.composer_pc_read_only_short
            else -> null
        },
        openFile = { path -> onFile(repository.desktopTabs(desktop.id).openFile(pane.window, path)) },
        desktopActions = readerDesktopActions(desktop, pane, identity),
        onSessions = onTabs,
    )
    ConversationView(client, host, repository, onTerminal) { onImmersive ->
        val subtitle = if (page.loaded && page.state in setOf("idle", "finished"))
            "${desktop.host.name} · ${statusLabel(page.state)}" else "${desktop.host.name} · ${desktop.transport}"
        TerminalHeader(pane.displayTitle, subtitle, desktop.status,
            onTerminal, onTabs, conversationActive = true, standalone = false, onImmersive = onImmersive)
    }
}

/** What a conversation view needs from the connection that owns the Agent. */
internal class ConversationHost(
    val title: String,
    val agentName: String,
    /** Reads run only while the transport is up. */
    val ready: Boolean,
    val allowInput: Boolean,
    /** Changes when the owner observes new Agent activity, so the reader wakes at once. */
    val signal: String,
    val draftKey: String,
    @androidx.annotation.StringRes val notice: Int? = null,
    /** Opens a file the transcript links to; null when the connection cannot open files. */
    val openFile: (suspend (String) -> Unit)? = null,
    val attach: TerminalAttachmentAction? = null,
    val desktopActions: ReaderDesktopActions? = null,
    val onRepairPairing: (() -> Unit)? = null,
    val onSessions: (() -> Unit)? = null,
)

@Composable
internal fun ConversationView(client: ConversationSource, host: ConversationHost, repository: SessionRepository,
                              onTerminal: () -> Unit, header: @Composable (onImmersive: () -> Unit) -> Unit) {
    val page by client.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var failure by remember(client) { mutableStateOf<String?>(null) }
    var readFailed by remember(client) { mutableStateOf(false) }
    var loading by remember(client) { mutableStateOf(!page.loaded) }
    var olderLoading by remember(client) { mutableStateOf(false) }
    var latestLoading by remember(client) { mutableStateOf(false) }
    var historyNotice by remember(client) { mutableStateOf<String?>(null) }
    var validated by remember(client) { mutableStateOf(false) }
    var choosing by remember(client) { mutableStateOf(false) }
    var stopping by remember(client) { mutableStateOf(false) }
    var receipt by remember(client) { mutableStateOf<PiDeliveryReceipt?>(null) }
    val transientNotice = rememberPiDeliveryNotice(receipt)
    val notice = host.notice ?: transientNotice
    var refresh by remember(client) { mutableIntStateOf(0) }
    val searchIdentity = page.identity.kind to page.identity.session
    var searching by remember(client, searchIdentity) { mutableStateOf(false) }
    var showQuestions by remember(client, searchIdentity) { mutableStateOf(false) }
    val transferTarget = host.desktopActions?.terminal?.takeIf { host.desktopActions.git != null }
    val transferOwner = transferTarget?.copy(generation = 0)
    var showFiles by remember(transferOwner, host.draftKey) { mutableStateOf(false) }
    var terminalPanel by remember(client) { mutableStateOf<ReaderTerminalTarget?>(null) }
    var gitPreview by remember(client) { mutableStateOf<DesktopGitTarget?>(null) }
    var focusedMessage by remember(client, searchIdentity) { mutableStateOf<String?>(null) }
    var focusRequest by remember(client, searchIdentity) { mutableIntStateOf(0) }
    val panelOpen = terminalPanel != null || gitPreview != null || showFiles
    var reader by remember(client) { mutableStateOf<String?>(null) }
    val wake = remember(client) { Channel<Unit>(Channel.CONFLATED) }
    val clipboard = rememberReaderClipboard(host.title) { failure = "clipboard_failed" }
    val allowed = host.ready && !readFailed && host.allowInput && failure !in replacedCodes
    val agentName = host.agentName
    var immersive by rememberSaveable(host.draftKey) { mutableStateOf(false) }
    ImmersiveSystemBars(immersive)

    val colors = MaterialTheme.colorScheme
    val terminalFont = LocalTerminalFont.current
    val imageLabel = stringResource(R.string.reader_open_image)
    val style = remember(colors.primary, colors.onSurface, terminalFont, imageLabel) {
        ChatMarkdownStyle(colors.primary, colors.onSurface.copy(alpha = .08f), terminalFont, imageLabel)
    }
    val builder = remember(style) { ConversationTimelineBuilder(style) }
    val compact = page.identity.kind in setOf("pi", "codex", "claude")
    // Parsing runs off the main thread; unchanged messages reuse their parsed documents.
    val items by produceState(emptyList<ChatItem>(), page.messages, page.state, page.before, page.truncated, page.hasNewer, builder, compact) {
        value = withContext(Dispatchers.Default) { builder.build(page.messages, if (page.hasNewer) "unknown" else page.state,
            omitBlankRows = compact, kind = page.identity.kind,
            historyIncomplete = page.before != null || page.truncated || page.hasNewer) }
    }
    val questions = remember(items) { items.filterIsInstance<ChatItem.Question>().filter { it.async }.asReversed() }
    val observations = rememberReaderObservations(repository, host.desktopActions?.terminal,
        host.ready && !readFailed && !panelOpen, "${host.signal}:${page.state}", page)
    val activity = if (page.identity.kind == "pi") piActivityLabel(page.state, page.pi)
        else observations.status.activity.ifBlank { page.activity.ifBlank { statusLabel(page.state) } }
    val working = host.ready && !readFailed && (showsWorking(items, page.state) ||
        (compact && page.state == "running") || page.activity.isNotEmpty())
    var previousQuestion by remember(client) { mutableStateOf<String?>(null) }
    LaunchedEffect(page.pi?.question?.id, page.loaded) {
        if (!page.loaded) return@LaunchedEffect
        val next = page.pi?.question?.id
        previousQuestion?.takeIf { it != next }?.let {
            repository.setDraft("${host.draftKey}:question:$it", "")
        }
        previousQuestion = next
    }

    // Snapshot pushes carry task-state changes; read at once instead of waiting for the next poll.
    val signal = host.signal
    var seenSignal by remember(client) { mutableStateOf(signal) }
    LaunchedEffect(signal) {
        if (signal != seenSignal) {
            seenSignal = signal
            wake.trySend(Unit)
        }
    }
    LaunchedEffect(client, host.ready, refresh, panelOpen) {
        if (!host.ready || panelOpen) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                var changed = false
                try {
                    changed = client.refresh()
                    validated = true
                    if (readFailed) failure = null
                    readFailed = false
                }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    failure = conversationFailureCode(error)
                    readFailed = true
                    if (failure in replacedCodes) break
                } finally { loading = false }
                withTimeoutOrNull(conversationPollDelay(client.state.value.state, changed)) { wake.receive() }
            }
        }
    }
    fun openLink(link: String) {
        val uri = Uri.parse(link)
        if (uri.scheme in setOf("https", "http", "mailto")) {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            catch (_: Exception) { failure = "link_open_failed" }
            return
        }
        val base = DesktopFile("${page.cwd.replace('\\', '/').trimEnd('/')}/conversation.md", false, false, false, true, null)
        val path = resolveReaderLink(base, link)
        val open = host.openFile
        if (path == null || open == null) { failure = "link_open_failed"; return }
        scope.launch {
            try { open(path) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure = conversationFailureCode(error) }
        }
    }
    fun mutate(action: suspend () -> Unit) {
        scope.launch {
            try { action(); failure = null }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure = conversationFailureCode(error) }
            finally { wake.trySend(Unit) }
        }
    }

    val listState = rememberLazyListState()
    val readingIdentity = host.desktopActions?.terminal?.let {
        "${host.draftKey}:${it.process}:${it.window}:${it.kind}:${it.session}"
    } ?: host.draftKey
    var more by remember(client) { mutableStateOf(false) }
    val headerAlpha by animateFloatAsState(if (listState.isScrollInProgress && !more) .14f else 1f, label = "reader-header-fade")
    val platformToolbar = LocalTextToolbar.current
    val toolbar = remember(platformToolbar) { ObservingTextToolbar(platformToolbar) }
    var follow by rememberSaveable(readingIdentity) { mutableStateOf(repository.readerBookmarks.get(readingIdentity)?.following ?: true) }
    var unseen by rememberSaveable(readingIdentity) { mutableStateOf(false) }
    SideEffect { client.followLatest(follow) }
    val browsingOlder by rememberUpdatedState(page.hasNewer || olderLoading)
    val scrollMemory = rememberReaderScrollMemory(readingIdentity, repository.readerBookmarks, listState, follow, items.isNotEmpty())
    val restoringScroll by rememberUpdatedState(scrollMemory.restoring)
    // Only a finished scroll changes whether the list follows; growth below the viewport does not.
    LaunchedEffect(listState) {
        var moved = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) moved = true
            // Empty/restoring layout is not evidence that the reader chose the latest message.
            if (!scrolling && moved && !restoringScroll && listState.layoutInfo.totalItemsCount > 0) {
                follow = !listState.canScrollForward && !browsingOlder
                if (follow) unseen = false
                moved = false
            }
        }
    }
    val linkTarget = rememberUpdatedState<(String) -> Unit> { openLink(it) }
    val openControls: () -> Unit = {
        val target = host.desktopActions?.terminal
        if (target != null) terminalPanel = target
        else if (host.desktopActions != null) failure = "conversation_identity_changed"
        else onTerminal()
    }
    val terminalTarget = rememberUpdatedState(openControls)
    val uriHandler = remember { object : UriHandler { override fun openUri(uri: String) = linkTarget.value(uri) } }
    val actions = remember(clipboard) { ChatActions(clipboard, onReader = { reader = it }, onTerminal = { terminalTarget.value() }) }
    val tail = Triple(items.size, items.lastOrNull(), working)
    // Decide before composing AndroidView, including rich messages inside a collapsed process.
    // Recording WebView's GL functor into Haze caused a native RenderThread crash on Android 15.
    val sampleBackdrop = conversationCanSampleBackdrop(items)

    GlassPage(
        sampleBackdrop = sampleBackdrop,
        topBar = {
            // Immersive reading keeps only a way back; the system bars are hidden too.
            if (immersive) Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
                GlyphButton(R.drawable.ic_focus, stringResource(R.string.chat_exit_immersive), { immersive = false },
                    modifier = Modifier.glass(CircleShape, GlassTier.Light, GlassLift.Raised))
            } else Column(Modifier.fillMaxWidth().graphicsLayer { alpha = headerAlpha }.glassBar()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(R.drawable.ic_back, stringResource(R.string.back), onTerminal)
                    Text(host.title, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (questions.isNotEmpty()) GlyphButton(R.drawable.ic_chat, stringResource(R.string.codex_questions),
                        { showQuestions = true })
                    GlyphButton(R.drawable.ic_search, stringResource(R.string.reader_search), { searching = true }, page.loaded)
                    Box {
                        GlyphButton(R.drawable.ic_more, stringResource(R.string.reader_more), { more = true })
                        DropdownMenu(more, { more = false }) {
                            if (transferTarget != null) DropdownMenuItem(text = { Text(stringResource(R.string.transfer_title)) },
                                enabled = host.ready, onClick = { more = false; showFiles = true })
                            if (questions.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.codex_questions)) },
                                onClick = { more = false; showQuestions = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.reader_remote_terminal)) }, enabled = host.ready,
                                onClick = { more = false; openControls() })
                            host.desktopActions?.git?.let { target ->
                                DropdownMenuItem(text = { Text(stringResource(R.string.reader_changes_preview)) }, enabled = host.ready,
                                    onClick = { more = false; gitPreview = target })
                            }
                            DropdownMenuItem(text = { Text(stringResource(R.string.reader_immersive)) },
                                onClick = { more = false; immersive = true })
                            host.onSessions?.let { action ->
                                DropdownMenuItem(text = { Text(stringResource(R.string.all_sessions)) },
                                    onClick = { more = false; action() })
                            }
                            host.onRepairPairing?.let { action ->
                                DropdownMenuItem(text = { Text(stringResource(R.string.pi_reader_repair)) },
                                    onClick = { more = false; action() })
                            }
                        }
                    }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp)) else Spacer(Modifier.height(2.dp))
            }
        },
        bottomBar = { Column(Modifier.fillMaxWidth().background(colors.background.copy(alpha = 1f))) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = if (compact) 2.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
                if (!follow || page.hasNewer) BackToLatest(unseen || page.hasNewer, {
                    if (!olderLoading && !latestLoading) {
                        latestLoading = true
                        scope.launch {
                            try {
                                if (page.hasNewer) client.latest()
                                follow = true
                                unseen = false
                                listState.scrollToEnd()
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) { failure = conversationFailureCode(error) }
                            finally { latestLoading = false }
                        }
                    }
                }, Modifier.align(Alignment.End), enabled = !olderLoading && !latestLoading)
                if (!compact) notice?.let { ConversationNotice(stringResource(it)) }
                ReaderObservationLine(observations.status, openControls,
                    sessionIdentity = host.desktopActions?.terminal)
                failure?.let { code ->
                    val replaced = code in replacedCodes
                    ConversationNotice(conversationFailureText(code), error = true,
                        action = stringResource(if (replaced) R.string.chat_terminal else R.string.chat_refresh)) {
                        if (replaced) onTerminal() else refresh++
                    }
                }
                page.prompt?.let { prompt ->
                    key(prompt.id) {
                        PromptCard(prompt, allowed && !choosing) { index ->
                            choosing = true
                            scope.launch {
                                try {
                                    client.choose(prompt, index); failure = null
                                    receipt = PiDeliveryReceipt(java.util.UUID.randomUUID().toString(), "choice")
                                }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { failure = conversationFailureCode(error) }
                                finally { choosing = false; wake.trySend(Unit) }
                            }
                        }
                    }
                }
                if (page.prompt == null && page.pi?.question == null && page.state in setOf("waiting_input", "attention")) {
                    ConversationNotice(stringResource(R.string.chat_terminal_question), action = stringResource(R.string.chat_terminal),
                        onAction = openControls)
                }
                val piStatusVisible = page.state in setOf("running", "waiting_input", "attention", "failed") ||
                    !host.ready || readFailed || page.pi?.queued == true || notice != null
                if ((compact && piStatusVisible && failure == null) ||
                    (!compact && page.state in setOf("running", "waiting_input", "attention", "failed"))) {
                    val visibleState = if (!host.ready || readFailed) "disconnected" else page.state
                    val status = if (compact && visibleState != "disconnected") activity.trimStart(' ', '·') else statusLabel(visibleState)
                    val compactNotice = when {
                        !host.allowInput && notice != null -> stringResource(notice)
                        page.pi?.queued == true -> stringResource(R.string.pi_reader_queue_short)
                        notice != null -> stringResource(notice)
                        else -> null
                    }
                    val label = if (compact) listOfNotNull(
                        "$agentName · $status".takeIf { visibleState !in setOf("finished", "idle", "unknown") },
                        compactNotice).joinToString(" · ") else "$agentName · $status"
                    ConversationStatusLine(visibleState, label,
                        page.elapsedSeconds.takeUnless { compact && status.contains(Regex("""\d+[ms]\b""")) },
                        canInterrupt = page.state in setOf("running", "waiting_input", "attention") && allowed && !stopping &&
                            (page.identity.epoch != null || (page.identity.kind == "pi" && page.canSend)),
                        onInterrupt = {
                            stopping = true
                            mutate { try { client.key("Esc") } finally { stopping = false } }
                        }, compact = compact)
                }
                page.pi?.takeIf { it.question == null }?.let { pi -> PiTodoCard(pi.todos, host.draftKey) }
                if (page.prompt == null) page.tasks?.let { tasks ->
                    PiTodoCard(tasks.tasks, host.draftKey, partial = tasks.partial)
                }
                page.pi?.question?.let { question ->
                    PiQuestionCard(question, host.draftKey, repository, allowed && page.canSend, choosing) { answers ->
                        choosing = true
                        scope.launch {
                            try {
                                client.answer(question, answers)
                                repository.setDraft("${host.draftKey}:question:${question.id}", "")
                                failure = null
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) { failure = conversationFailureCode(error) }
                            finally { choosing = false; wake.trySend(Unit) }
                        }
                    }
                }
            }
            if (receipt?.kind == "terminal") HelperText(stringResource(R.string.reader_terminal_delivered),
                Modifier.padding(horizontal = 14.dp))
            if (page.pi?.question == null) CommandComposer(host.draftKey, repository,
                allowed && page.canSend && !choosing, false, null, { label -> mutate { client.key(label) } },
                shortcutsEnabled = allowed && page.identity.epoch != null && !choosing, conversation = true, compactEditor = compact,
                showContext = host.desktopActions?.terminal != null, contextPercent = observations.status.contextUsedPercent,
                onAttach = host.attach?.pick ?: transferTarget?.let { { showFiles = true } },
                attachmentBusy = host.attach?.busy == true, send = { text ->
                    try {
                        client.send(text); failure = null
                        if (page.identity.kind != "pi") receipt = PiDeliveryReceipt(java.util.UUID.randomUUID().toString(),
                            if (page.terminalSupplement) "terminal" else "message")
                        true
                    }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        failure = if (error is DesktopRpcFailure) error.code else "delivery_unknown"
                        false
                    } finally { wake.trySend(Unit) }
                })
        } },
    ) { padding, source ->
        val contentPadding = PaddingValues(start = 16.dp, end = 16.dp,
            top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 12.dp)
        // Follow new output, a growing composer or a resized viewport, unless the user scrolled away or is selecting.
        val following = follow && !toolbar.selecting
        LaunchedEffect(listState, tail) {
            if (items.isEmpty()) return@LaunchedEffect
            if (!follow) unseen = true
            else if (following && !listState.isScrollInProgress) listState.scrollToEnd()
        }
        LaunchedEffect(listState, padding.calculateBottomPadding()) {
            snapshotFlow { listState.layoutInfo.viewportSize.height }.collectLatest {
                if (follow && !toolbar.selecting && !listState.isScrollInProgress) listState.scrollToEnd()
            }
        }
        CompositionLocalProvider(LocalUriHandler provides uriHandler, LocalTextToolbar provides toolbar) {
            Box(Modifier.fillMaxSize()) {
                ChatTimeline(items, working && !(compact && page.state == "running"), activity, agentName, listState, contentPadding,
                    hasOlder = page.before != null, olderEnabled = validated && !olderLoading && !latestLoading && host.ready && !readFailed, onOlder = {
                        if (!olderLoading && !latestLoading) {
                            olderLoading = true
                            follow = false
                            historyNotice = null
                            scope.launch {
                                try {
                                    val original = client.state.value.messages.map { it.id }.toSet()
                                    var attempts = 0
                                    do {
                                        val before = client.state.value.before
                                        client.refresh(older = true)
                                        if (before == client.state.value.before) throw DesktopRpcFailure("conversation_history_stalled")
                                        attempts++
                                    } while (attempts < 4 && client.state.value.before != null &&
                                        client.state.value.messages.none { it.id !in original })
                                    if (client.state.value.messages.none { it.id !in original }) historyNotice = "conversation_history_empty"
                                    failure = null
                                }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { historyNotice = conversationFailureCode(error) }
                                finally { olderLoading = false }
                            }
                        }
                    }, actions = actions, modifier = Modifier.fillMaxSize().then(source), compact = compact,
                    questionInComposer = page.pi?.question != null, runState = if (page.hasNewer) "unknown" else page.state,
                    focusedMessage = focusedMessage, focusRequest = focusRequest,
                    agentKind = page.identity.kind, summaries = observations.summaries,
                    olderLoading = olderLoading, historyNotice = historyNotice?.let { conversationFailureText(it) },
                    hasNewer = page.hasNewer, restoreKey = scrollMemory.key, restoreOffset = scrollMemory.offset,
                    onRestored = scrollMemory.restored)
                if (page.loaded && page.messages.isEmpty()) HelperText(stringResource(R.string.chat_empty),
                    Modifier.align(Alignment.Center).padding(24.dp))
            }
        }
    }
    reader?.let { source -> MessageReaderSheet(source, host.title, clipboard, ::openLink) { reader = null } }
    if (searching) ConversationSearchDialog(page.messages.map { displayConversationMessage(it, page.identity.kind) }, clipboard, onSelect = { id ->
        val latest = client.state.value
        if (searchIdentity != (latest.identity.kind to latest.identity.session)) {
            searching = false
            failure = "conversation_identity_changed"
        } else if (items.none { it.key == id } || latest.messages.none { it.id == id }) failure = "reader_search_missing"
        else {
            follow = false
            focusedMessage = id
            focusRequest++
            searching = false
        }
    }, onFailure = { failure = "link_open_failed" }, onClose = { searching = false })
    if (showQuestions) ReaderDialog({ showQuestions = false }) {
        PageHeader(stringResource(R.string.codex_questions), { showQuestions = false })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(questions, key = { it.key }) { q ->
                AskedQuestionCard(q, { showQuestions = false; openControls() }, false)
            }
        }
    }
    if (showFiles && transferTarget != null) key(transferOwner, host.draftKey) {
        ReaderFilesPanel(transferTarget, host.draftKey, repository) { showFiles = false }
    }
    terminalPanel?.let { target -> ReaderTerminalPanel(target, repository) { terminalPanel = null; refresh++ } }
    gitPreview?.let { target -> ReaderDialog({ gitPreview = null }) {
        GitScreen(target, repository, { gitPreview = null }, previewOnly = true)
    } }
}

/** The rich reader typesets formulas and diagrams the native timeline shows as source. */
@Composable
private fun MessageReaderSheet(source: String, title: String, clipboard: ReaderClipboard, onLink: (String) -> Unit,
                               onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme.readerColors()
    val copyLabel = stringResource(R.string.reader_copy)
    val copiedLabel = stringResource(R.string.reader_copied)
    val imageLabel = stringResource(R.string.reader_open_image)
    val document by produceState<ReaderDocument?>(null, source, colors) {
        value = withContext(Dispatchers.Default) { prepareReader(source, "$title.md", true, colors, copyLabel, imageLabel) }
    }
    val height = LocalConfiguration.current.screenHeightDp.dp * .72f
    GlassSheet(onDismiss) {
        Box(Modifier.fillMaxWidth().height(height)) {
            document?.let { prepared ->
                ReaderWebView(prepared, colors, clipboard.copied, copyLabel, copiedLabel, null,
                    { index -> clipboard.copy(prepared.code[index], index) }, onLink, Modifier.fillMaxSize())
            }
        }
    }
}

private fun conversationFailureCode(error: Exception): String = when (error) {
    is DesktopRpcFailure -> error.code
    is DesktopConnectionFailure -> error.kind.code
    else -> "conversation_unavailable"
}

@Composable
private fun conversationFailureText(code: String): String = when (code) {
    "reader_supplement_multiline" -> stringResource(R.string.reader_supplement_multiline)
    "conversation_history_stalled" -> stringResource(R.string.reader_history_stalled)
    "conversation_history_empty" -> stringResource(R.string.reader_history_empty)
    "reader_search_missing" -> stringResource(R.string.reader_search_missing)
    "method_not_found" -> stringResource(R.string.chat_update_desktop)
    "conversation_identity_changed", "conversation_ended", "desktop_session_changed" -> stringResource(R.string.chat_replaced)
    "conversation_unavailable" -> stringResource(R.string.chat_unavailable)
    "pi_reader_unavailable" -> stringResource(R.string.chat_pi_extension)
    "pi_reader_too_large" -> stringResource(R.string.chat_pi_limit)
    "pi_reader_local_only" -> stringResource(R.string.chat_pi_local)
    "pi_reader_auth" -> stringResource(R.string.pi_reader_auth_error)
    "pi_reader_limit" -> stringResource(R.string.chat_pi_limit)
    "pi_reader_read_only" -> stringResource(R.string.pi_reader_read_only)
    "conversation_changed" -> stringResource(R.string.chat_refreshing)
    "conversation_history_limit" -> stringResource(R.string.chat_history_limit)
    "prompt_changed" -> stringResource(R.string.chat_prompt_changed)
    "agent_busy", "input_in_progress" -> stringResource(R.string.chat_busy)
    "delivery_unknown" -> stringResource(R.string.chat_delivery_unknown)
    "python_missing" -> stringResource(R.string.chat_python_missing)
    "terminal_unknown" -> stringResource(R.string.chat_terminal_unknown)
    else -> DesktopFailureKind.entries.firstOrNull { it.code == code }?.let { desktopFailureText(it) }
        ?: tabFailureText(code)
}
