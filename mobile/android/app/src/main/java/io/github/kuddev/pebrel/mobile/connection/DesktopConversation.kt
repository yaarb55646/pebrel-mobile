package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

data class ConversationIdentity(val kind: String, val session: String, val epoch: Long? = null) {
    fun json() = JSONObject().put("kind", kind).put("session_id", session).apply { epoch?.let { put("epoch", it) } }
}

/** [error] is set only when the provider marked a tool result as failed; older computers omit it. */
data class ConversationMessage(val id: String, val role: String, val text: String, val name: String?,
                               val detail: String?, val complete: Boolean, val truncated: Boolean,
                               val error: Boolean = false, val finalReply: Boolean = false, val source: String? = null,
                               val position: Long? = null)
data class ConversationPrompt(val id: String, val text: String, val options: List<String>, val selected: Int, val binary: Boolean = false)
data class ConversationPage(val identity: ConversationIdentity, val messages: List<ConversationMessage> = emptyList(),
                            val revision: String? = null, val before: Long? = null, val cwd: String = "",
                            val prompt: ConversationPrompt? = null, val canSend: Boolean = false,
                            val state: String = "unknown", val loaded: Boolean = false, val truncated: Boolean = false,
                            /** The Agent's own status line, such as "Thinking… (12s)", while it runs. */
                            val activity: String = "", val pi: PiReaderState? = null,
                            val tasks: ConversationTasks? = null,
                            val elapsedSeconds: Long? = null,
                            val hasNewer: Boolean = false, val nativeGeneration: String? = null,
                            val terminalSupplement: Boolean = false)

/** Only recent, in-memory views survive navigation. Native transcripts stay on the computer. */
class ConversationCache {
    private val pages = LinkedHashMap<String, ConversationPage>()
    @Synchronized fun get(key: String): ConversationPage? = pages[key]?.let {
        it.copy(identity = it.identity.copy(epoch = null), revision = null, canSend = false, prompt = null, terminalSupplement = false,
            state = "unknown", activity = "", pi = it.pi?.copy(question = null, queued = false, phase = "", tool = "", delivery = ""))
    }
    @Synchronized fun put(key: String, page: ConversationPage) {
        pages.remove(key)
        pages[key] = page
        while (pages.size > 4) pages.remove(pages.keys.first())
    }
    @Synchronized fun clear() { pages.clear() }
}

class DesktopConversation internal constructor(
    initial: ConversationIdentity,
    private val key: String,
    private val cache: ConversationCache,
    private val request: suspend (String, JSONObject) -> JSONObject,
    private val availability: (Boolean) -> String?,
    private val readActivity: Boolean = true,
    private val supplement: (suspend (ConversationIdentity, String) -> Unit)? = null,
) : ConversationSource {
    private val current = MutableStateFlow(cache.get(key) ?: ConversationPage(initial))
    override val state: StateFlow<ConversationPage> = current.asStateFlow()
    private val reads = Mutex()
    private val mutations = Mutex()
    private val mutationVersion = AtomicLong()
    private var activityAt = 0L
    @Volatile private var following = true
    override fun followLatest(value: Boolean) { following = value }
    private fun available(write: Boolean) { availability(write)?.let { throw DesktopRpcFailure(it) } }

    /** Returns whether the page changed, so the caller can poll sooner while output is arriving. */
    override suspend fun refresh(older: Boolean): Boolean = read(older, false)
    override suspend fun latest(): Boolean = read(false, true)
    private suspend fun read(older: Boolean, latest: Boolean): Boolean = reads.withLock {
        available(false)
        val version = mutationVersion.get()
        if (version % 2L != 0L) return@withLock false
        val old = current.value
        if (older && old.identity.epoch == null) return@withLock false
        if (older && old.before == null) return@withLock false
        val params = JSONObject().put("identity", old.identity.json())
        if (older) params.put("before", old.before) else if (!latest) old.revision?.let { params.put("revision", it) }
        val response = request("conversation.read", params)
        currentCoroutineContext().ensureActive()
        available(false)
        // 发送前开始的慢读取不可重新启用旧选项/发送按钮；提交中的轮询也只等下一轮。
        if (version != mutationVersion.get()) return@withLock false
        val native = response.getJSONObject("identity")
        val identity = ConversationIdentity(native.getString("kind"), native.getString("session_id"), native.getLong("epoch"))
        check(identity.kind == old.identity.kind && identity.session == old.identity.session)
        if (old.identity.epoch != null && old.identity.epoch != identity.epoch) {
            current.value = old.copy(canSend = false, prompt = null)
            throw DesktopRpcFailure("conversation_identity_changed")
        }
        val unchanged = response.getBoolean("unchanged")
        val received = if (unchanged) emptyList() else response.getJSONArray("messages").let { rows ->
            (0 until rows.length()).map { i -> rows.getJSONObject(i).let { row ->
                ConversationMessage(row.getString("id"), row.getString("role"), row.getString("text"),
                    if (row.isNull("name")) null else row.getString("name"),
                    if (row.isNull("detail")) null else row.getString("detail"), row.getBoolean("complete"), row.getBoolean("truncated"),
                    row.optBoolean("error"))
            } }
        }
        val resetPi = identity.kind == "pi" && old.identity.epoch == null
        val replyBefore = if (response.isNull("before")) null else response.getLong("before")
        val gap = !latest && !older && !resetPi && old.loaded && received.isNotEmpty() &&
            replyBefore != null && old.messages.lastOrNull()?.let { replyBefore > offset(it.id) } == true
        val merged = when {
            latest -> received
            unchanged -> old.messages
            resetPi -> received
            older -> (received + old.messages).distinctBy { it.id }
            old.hasNewer || gap -> old.messages
            received.isEmpty() -> old.messages
            else -> old.messages.takeWhile { offset(it.id) < offset(received.first().id) } + received
        }
        val bounded = conversationWindow(merged, keepOldest = older || old.hasNewer && !latest)
        val hold = !latest && !older && !following && bounded.size < merged.size
        val messages = if (hold) old.messages else bounded
        val windowed = !latest && (old.hasNewer || gap || hold || older && messages.size < merged.size)
        if (older && replyBefore != null && replyBefore >= checkNotNull(old.before)) {
            throw DesktopRpcFailure("conversation_history_stalled")
        }
        val prompt = response.optJSONObject("prompt")?.let { p ->
            val options = p.getJSONArray("options")
            ConversationPrompt(p.getString("id"), p.getString("text"), (0 until options.length()).map(options::getString), p.getInt("selected"), p.optBoolean("binary"))
        }
        val taskState = if (identity.kind in setOf("codex", "claude")) conversationTasks(messages,
            windowed || !response.isNull("before") || old.before != null && !older) else null
        var activity = old.activity
        val now = android.os.SystemClock.elapsedRealtime()
        if (response.getString("state") != "running") activity = ""
        else if (readActivity && !older && now - activityAt >= 3000) {
            activityAt = now
            activity = try {
                readerActivity(request("pane.read", JSONObject().put("lines", 24)).optString("text"))
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { "" }
            available(false)
            if (version != mutationVersion.get()) return@withLock false
        }
        val terminalSupplement = supplement != null && response.getString("state") == "running" && prompt == null &&
            !response.getBoolean("can_send")
        val next = old.copy(identity = identity, messages = messages, hasNewer = windowed,
            revision = if (older) old.revision else response.getString("revision"),
            before = when {
                latest || resetPi || older -> replyBefore
                hold || gap -> old.before
                messages.size < merged.size -> messages.firstOrNull()?.let { offset(it.id) }
                unchanged || old.loaded && old.messages.firstOrNull()?.id != received.firstOrNull()?.id -> old.before
                else -> replyBefore
            },
            cwd = response.optString("cwd", old.cwd), loaded = true,
            prompt = prompt, canSend = response.getBoolean("can_send") || terminalSupplement,
            terminalSupplement = terminalSupplement, state = response.getString("state"),
            truncated = (!latest && !resetPi && old.truncated) || response.optBoolean("truncated"), tasks = taskState, activity = activity)
        current.value = next
        cache.put(key, next)
        next != old
    }

    override suspend fun send(text: String) = mutations.withLock {
        available(true)
        val page = current.value
        if (!page.canSend || page.identity.epoch == null) throw DesktopRpcFailure("agent_busy")
        if (page.terminalSupplement) {
            mutationVersion.incrementAndGet()
            current.value = page.copy(canSend = false, terminalSupplement = false)
            try { checkNotNull(supplement).invoke(page.identity, text) }
            finally { mutationVersion.incrementAndGet() }
        } else mutate("conversation.send", JSONObject().put("identity", page.identity.json()).put("text", text))
    }

    override suspend fun choose(prompt: ConversationPrompt, index: Int) = mutations.withLock {
        available(true)
        val page = current.value
        if (page.prompt?.id != prompt.id || page.identity.epoch == null) throw DesktopRpcFailure("prompt_changed")
        mutate("conversation.choose", JSONObject().put("identity", page.identity.json())
            .put("prompt_id", prompt.id).put("option", index))
    }

    override suspend fun key(key: String) = mutations.withLock {
        available(true)
        val page = current.value
        if (page.identity.epoch == null) throw DesktopRpcFailure("conversation_unavailable")
        mutate("conversation.key", JSONObject().put("identity", page.identity.json()).put("key", key))
    }

    private suspend fun mutate(method: String, params: JSONObject) {
        mutationVersion.incrementAndGet()
        current.value = current.value.copy(canSend = false, prompt = null)
        try {
            val result = request(method, params)
            available(false)
            check(result.getBoolean("accepted"))
        } finally {
            // 即使结果不确定，也先重新读取；输入不会被重试或自动重放。
            mutationVersion.incrementAndGet()
        }
    }

    private fun offset(id: String): Long = id.substringBefore(':').toLong()
}
