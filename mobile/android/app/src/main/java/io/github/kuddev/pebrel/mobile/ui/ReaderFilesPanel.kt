package io.github.kuddev.pebrel.mobile.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.HostCredentialStore
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.IOException

private suspend fun readAttachment(resolver: ContentResolver, uri: Uri): Pair<String, ByteArray> {
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: throw DesktopRpcFailure("file_invalid")
    val output = ByteArrayOutputStream()
    checkNotNull(resolver.openInputStream(uri)).use { input ->
        val buffer = ByteArray(32768)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (count + output.size() > TRANSFER_LIMIT) throw DesktopRpcFailure("file_limit")
            output.write(buffer, 0, count)
        }
    }
    return name to output.toByteArray()
}

internal fun appendFilePath(draft: String, path: String): String? {
    val next = draft + (if (draft.isEmpty() || draft.last().isWhitespace()) "" else " ") + "\"" + path + "\" "
    return next.takeIf { it.toByteArray().size <= 8192 }
}

@Composable
internal fun ReaderFilesPanel(target: ReaderTerminalTarget, draftKey: String, repository: SessionRepository, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val desktops by repository.desktops.collectAsStateWithLifecycle()
    val desktop = desktops.find { it.id == target.desktop }
    val key = remember(target) { piStoreKey(target.desktop) }
    val store = remember { HostCredentialStore(context) }
    var job by remember { mutableStateOf<Job?>(null) }
    var listing by remember { mutableStateOf<FileListing?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var path by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<SharedFile?>(null) }
    var picking by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var upload by remember { mutableStateOf<PendingUpload?>(null) }
    var confirmed by remember { mutableIntStateOf(0) }
    var retry by remember { mutableStateOf(false) }

    fun checkOwner(write: Boolean) {
        val current = repository.desktops.value.find { it.id == target.desktop }
        if (!target.matches(current) || write && !target.canInput(current)) throw DesktopRpcFailure("desktop_session_changed")
    }
    suspend fun <T> exchange(write: Boolean, action: suspend (PiFiles) -> T): T {
        val invitation = repository.piInvitations[key] ?: loadPiInvitation(store, key)
            ?: throw DesktopRpcFailure("pair")
        checkOwner(write)
        val result = withContext(Dispatchers.IO) {
            val client = PiFiles(invitation)
            try { action(client) } finally { client.close() }
        }
        if (!write) checkOwner(false)
        return result
    }
    fun runTransfer(block: suspend () -> Unit) {
        if (job != null) return
        notice = null
        error = null
        path = null
        job = scope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                retry = upload != null && failure is IOException && failure !is DesktopRpcFailure
                error = when ((failure as? DesktopRpcFailure)?.code) {
                    "pair" -> R.string.pi_reader_pair_help
                    "pi_reader_auth" -> R.string.pi_reader_auth_error
                    "file_limit" -> R.string.transfer_limit
                    "file_invalid" -> R.string.transfer_invalid
                    "file_changed" -> R.string.transfer_changed
                    "pi_update" -> R.string.transfer_update
                    "desktop_session_changed" -> R.string.reader_controls_replaced
                    else -> when {
                        retry -> R.string.transfer_interrupted
                        failure is SecurityException -> R.string.transfer_denied
                        else -> R.string.transfer_unavailable
                    }
                }
            } finally { job = null }
        }
        job?.start()
    }
    fun refresh() = runTransfer { listing = exchange(false) { it.list() } }
    LaunchedEffect(Unit) { refresh() }
    suspend fun sendFile(file: PendingUpload) {
        retry = false
        if (file.bytes.size > UPLOAD_BLOCK && listing?.blocks != true) throw DesktopRpcFailure("pi_update")
        upload = file
        confirmed = file.confirmed
        val uploaded = exchange(true) { it.upload(file) { count -> confirmed = count } }
        upload = null
        path = uploaded
        // A file belongs to the paired computer. Revalidate the exact session before editing its draft.
        val current = repository.desktops.value.find { it.id == target.desktop }
        if (!target.canAttachFile(current)) {
            notice = R.string.transfer_detached
            return
        }
        val draft = appendFilePath(repository.drafts.value[draftKey].orEmpty(), uploaded)
        if (draft == null) notice = R.string.transfer_full
        else {
            repository.setDraft(draftKey, draft)
            notice = R.string.transfer_added
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val valid = picking
        picking = false
        if (uri != null && valid) runTransfer {
            retry = false
            upload = null
            checkOwner(true)
            val (name, bytes) = withContext(Dispatchers.IO) { readAttachment(context.contentResolver, uri) }
            sendFile(PendingUpload(name, bytes))
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = pending
        pending = null
        if (uri != null && file != null) runTransfer {
            val data = exchange(false) { it.download(file) }
            withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(data) }
            }
            notice = R.string.transfer_saved
        }
    }
    val canWrite = target.canInput(desktop)
    val busy = job != null || pending != null || picking
    val pane = desktop?.panes?.find { it.id == target.pane && it.window == target.window }
    ReaderDialog(close) {
        if (job != null && upload != null) {
            val view = LocalView.current
            DisposableEffect(view) {
                val previous = view.keepScreenOn
                view.keepScreenOn = true
                onDispose { view.keepScreenOn = previous }
            }
        }
        PageHeader(stringResource(R.string.transfer_title), close) {
            TextButton({ refresh() }, enabled = !busy) { Text(stringResource(R.string.chat_refresh)) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(desktop?.host?.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                HelperText(stringResource(R.string.transfer_limit))
                if (!canWrite) HelperText(stringResource(R.string.composer_pc_read_only_short))
            }
            if (job != null) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val size = upload?.bytes?.size ?: 0
                    if (size > 0) {
                        LinearProgressIndicator(progress = { confirmed.toFloat() / size }, modifier = Modifier.weight(1f))
                        Text("${confirmed * 100 / size}%", Modifier.padding(start = 8.dp))
                    } else LinearProgressIndicator(Modifier.weight(1f))
                    TextButton({ job?.cancel(); upload = null; retry = false }) { Text(stringResource(R.string.cancel)) }
                }
            }
            error?.let { code -> item { Text(stringResource(code), color = MaterialTheme.colorScheme.error) } }
            if (retry && !busy) item {
                TextButton(onClick = { upload?.let { runTransfer { sendFile(it) } } }, enabled = canWrite) {
                    Text(stringResource(R.string.transfer_retry, confirmed / 1024))
                }
            }
            if (listing == null && canWrite && !started && !pane?.cwd.isNullOrBlank() &&
                desktop?.panes?.none { it.agent?.kind == "pi" } == true) item {
                Button(onClick = {
                    runTransfer {
                        checkOwner(true)
                        started = true
                        repository.agentLauncher(target.desktop).launch(AgentLaunchChoice(checkNotNull(pane).cwd, "pi"), target.window)
                        notice = R.string.transfer_started
                        delay(3000)
                        listing = exchange(false) { it.list() }
                    }
                }, enabled = !busy) { Text(stringResource(R.string.transfer_start)) }
            }
            notice?.let { code -> item { Text(stringResource(code), color = MaterialTheme.colorScheme.primary) } }
            path?.let { uploaded -> item { SelectionContainer { Text(uploaded) } } }
            listing?.let { directory ->
                item {
                    Button(onClick = {
                        picking = true
                        try { picker.launch(arrayOf("*/*")) }
                        catch (_: Exception) { picking = false; error = R.string.transfer_unavailable }
                    }, modifier = Modifier.fillMaxWidth(), enabled = canWrite && !busy) {
                        Glyph(R.drawable.ic_up, Modifier.size(18.dp), MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.transfer_upload))
                    }
                }
                item {
                    Text(stringResource(R.string.transfer_outbox), style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(directory.outbox, style = MaterialTheme.typography.bodyMedium) }
                    if (directory.files.isEmpty()) HelperText(stringResource(R.string.transfer_empty))
                }
                items(directory.files, key = { it.id }) { file ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(file.name)
                            HelperText(Formatter.formatFileSize(context, file.size))
                        }
                        GlyphButton(R.drawable.ic_down, stringResource(R.string.transfer_download), {
                            pending = file
                            try { save.launch(file.name) }
                            catch (_: Exception) { pending = null; error = R.string.transfer_unavailable }
                        }, enabled = !busy)
                    }
                }
            }
        }
    }
}
