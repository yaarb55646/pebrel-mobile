package io.github.kuddev.pebrel.mobile.connection

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Keep this class non-data: generated toString must not expose the bearer token. */
internal class PiReaderInvitation(val url: HttpUrl, val pin: String, val token: String) {
    companion object {
        fun parse(raw: String): PiReaderInvitation {
            require(raw.length in 1..1024 && raw.startsWith("pebrel-pi:"))
            val encoded = raw.removePrefix("pebrel-pi:")
            require(encoded.matches(Regex("[A-Za-z0-9_-]+")))
            val value = JSONObject(String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8))
            require(value.getInt("version") == 1)
            val url = value.getString("url").toHttpUrl()
            require(url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty() &&
                url.encodedPath == "/" && url.query == null && url.fragment == null)
            val pin = value.getString("pin")
            require(pin.matches(Regex("sha256/[A-Za-z0-9+/]{43}=")))
            val token = value.getString("token")
            require(token.matches(Regex("[A-Za-z0-9_-]{43}")))
            return PiReaderInvitation(url, pin, token)
        }
    }
}

internal data class PiDeliveryReceipt(val id: String, val kind: String)

/** Independent Pi transport. Writes are bound to the live session, generation and question. */
internal class PiReaderConnection(
    private val invitation: PiReaderInvitation,
    private val pane: Long,
    private val session: String,
    baseClient: OkHttpClient = OkHttpClient(),
    private val cache: ConversationCache? = null,
    private val cacheKey: String = session,
    private val available: () -> Boolean,
) : ConversationSource {
    private val client = PinnedDesktopTls.client(TailnetSockets.client(baseClient).newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build(), invitation.pin)
    private val current = MutableStateFlow(cache?.get(cacheKey)?.takeIf { it.identity.session == session }
        ?: ConversationPage(ConversationIdentity("pi", session)))
    override val state: StateFlow<ConversationPage> = current.asStateFlow()
    private val reads = Mutex()
    private var generation: String? = null
    @Volatile private var following = true
    override fun followLatest(value: Boolean) { following = value }
    private var positions = current.value.messages.mapNotNull { message -> message.position?.let { message.id to it } }.toMap()
    @Volatile private var closed = false
    private var cleanup: Job? = null
    private val writes = Mutex()
    private var pending: JSONObject? = null
    private val deliveryState = MutableStateFlow<PiDeliveryReceipt?>(null)
    val delivery = deliveryState.asStateFlow()

    override suspend fun refresh(older: Boolean): Boolean = read(older, false)
    override suspend fun latest(): Boolean = read(false, true)
    private suspend fun read(older: Boolean, latest: Boolean): Boolean = reads.withLock {
        if (closed || !available()) throw DesktopRpcFailure("desktop_session_changed")
        val old = current.value
        if (older && (old.before == null || generation == null)) return@withLock false
        val url = invitation.url.newBuilder().addPathSegments("v1/conversation")
            .addQueryParameter("pane", pane.toString()).addQueryParameter("session", session)
        generation?.let { url.addQueryParameter("generation", it) }
        if (older) url.addQueryParameter("before", old.before.toString())
        val result = request(Request.Builder().url(url.build())
            .header("Authorization", "Bearer ${invitation.token}").build())
        currentCoroutineContext().ensureActive()
        if (closed || !available()) throw DesktopRpcFailure("desktop_session_changed")
        if (result.getString("protocol") != "pebrel.pi.reader" || result.getInt("version") != 1 ||
            result.getString("pane") != pane.toString() || result.getString("session") != session) {
            throw DesktopRpcFailure("conversation_identity_changed")
        }
        val nextGeneration = result.getString("generation")
        if (nextGeneration.length !in 1..128 || (generation != null && generation != nextGeneration)) {
            throw DesktopRpcFailure("conversation_identity_changed")
        }
        val rows = result.getJSONArray("messages")
        require(rows.length() <= 160)
        val receivedPositions = mutableMapOf<String, Long>()
        val received = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val id = row.getString("id")
            require(id.length in 1..256)
            receivedPositions[id] = row.getLong("position")
            ConversationMessage(id, row.getString("role"), row.getString("text"),
                if (row.isNull("name")) null else row.getString("name"),
                if (row.isNull("detail")) null else row.getString("detail"), row.getBoolean("complete"),
                row.getBoolean("truncated"), row.optBoolean("error"), row.optBoolean("final_reply"),
                row.optString("source").takeIf { it.isNotEmpty() && it.length <= 256 }, row.getLong("position"))
        }
        val start = result.getLong("range_start")
        val reset = !old.loaded || old.nativeGeneration != null && old.nativeGeneration != nextGeneration
        val gap = !latest && !older && !reset && received.isNotEmpty() &&
            old.messages.lastOrNull()?.position?.let { start > it } == true
        val merged = when {
            latest || reset -> received
            older -> (received + old.messages).distinctBy { it.id }
            old.hasNewer || gap -> old.messages
            else -> old.messages.filter { (positions[it.id] ?: Long.MAX_VALUE) < start } + received
        }
        val bounded = conversationWindow(merged, keepOldest = older || old.hasNewer && !latest && !reset)
        val hold = !latest && !older && !reset && !following && bounded.size < merged.size
        val messages = if (hold) old.messages else bounded
        val replyBefore = if (result.isNull("before")) null else result.getLong("before")
        if (older && replyBefore != null && replyBefore >= checkNotNull(old.before)) throw DesktopRpcFailure("conversation_history_stalled")
        val next = old.copy(messages = messages, revision = result.getString("revision"), nativeGeneration = nextGeneration,
            hasNewer = !latest && !reset && (old.hasNewer || gap || hold || older && messages.size < merged.size),
            before = when {
                older || latest || reset -> replyBefore
                hold || gap -> old.before
                messages.size < merged.size -> messages.firstOrNull()?.position
                else -> old.before
            },
            cwd = result.optString("cwd"), loaded = true, canSend = result.optBoolean("can_send"), state = result.getString("state"),
            truncated = (!latest && !reset && old.truncated) || result.optBoolean("truncated"), pi = parsePiReaderState(result),
            elapsedSeconds = if (result.isNull("elapsed_seconds")) null else result.optLong("elapsed_seconds", -1).takeIf { it >= 0 })
        generation = nextGeneration
        positions = (positions + receivedPositions).filterKeys { key -> messages.any { it.id == key } }
        current.value = next
        cache?.put(cacheKey, next)
        next != old
    }

    private suspend fun request(request: Request): JSONObject {
        TailnetSockets.awaitReady(request.url.host)
        try { return requestOnce(request) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) {
            val kind = classifyDesktopFailure(error)
            Log.w("PiReader", "${request.method} $kind: ${transportFailureTypes(error)}")
            if (closed || request.method != "GET" || error is DesktopRpcFailure ||
                kind !in setOf(DesktopFailureKind.NETWORK, DesktopFailureKind.TIMEOUT, DesktopFailureKind.REFUSED)) throw error
            // Reading is idempotent. A stale keep-alive socket or route change may
            // be retried once; sends, stop and question answers are never replayed.
            delay(500)
            currentCoroutineContext().ensureActive()
            if (closed || !available()) throw DesktopRpcFailure("desktop_session_changed")
            TailnetSockets.awaitReady(request.url.host)
            return requestOnce(request)
        }
    }

    private suspend fun requestOnce(request: Request): JSONObject = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(
                    DesktopConnectionFailure(classifyDesktopFailure(e), e)))
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        val body = it.body ?: throw DesktopRpcFailure("conversation_unavailable")
                        val source = body.source()
                        if (source.request(512 * 1024L + 1)) throw DesktopRpcFailure("pi_reader_limit")
                        val value = JSONObject(source.readUtf8())
                        if (!it.isSuccessful) {
                            val code = value.optString("error")
                            throw DesktopRpcFailure(if (code in setOf("pi_reader_auth", "conversation_ended",
                                "conversation_identity_changed", "conversation_changed", "pi_reader_limit", "pi_reader_read_only",
                                "action_failed", "invalid_params", "prompt_changed", "delivery_unknown")) code else "conversation_unavailable")
                        }
                        value
                    }
                }
                if (continuation.isActive) continuation.resumeWith(result)
            }
        })
    }

    private suspend fun act(action: String, text: String = "", extra: JSONObject = JSONObject()) = writes.withLock {
        if (closed || !available()) throw DesktopRpcFailure("desktop_session_changed")
        if (!current.value.canSend) throw DesktopRpcFailure("pi_reader_read_only")
        if (action == "send" && (text.isBlank() || text.toByteArray().size > 8192)) throw DesktopRpcFailure("pi_reader_limit")
        val epoch = generation ?: throw DesktopRpcFailure("conversation_unavailable")
        val payload = JSONObject(extra.toString()).put("action", action).put("text", text)
        val body = pending?.takeIf { JSONObject(it.toString()).apply { remove("id") }.toString() == payload.toString() }
            ?: payload.put("id", UUID.randomUUID().toString())
        pending = body
        val url = invitation.url.newBuilder().addPathSegments("v1/actions").addQueryParameter("pane", pane.toString())
            .addQueryParameter("session", session).addQueryParameter("generation", epoch).build()
        val result = try {
            request(Request.Builder().url(url).header("Authorization", "Bearer ${invitation.token}")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build())
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: DesktopRpcFailure) { throw error }
        catch (_: Exception) { throw DesktopRpcFailure("delivery_unknown") }
        if (result.optString("id") != body.getString("id") || result.optString("generation") != epoch || !result.optBoolean("ok")) {
            throw DesktopRpcFailure("delivery_unknown")
        }
        pending = null
        deliveryState.value = PiDeliveryReceipt(body.getString("id"), result.optString("delivery"))
    }
    override suspend fun send(text: String) { act("send", text) }
    override suspend fun answer(question: PiQuestionnaire, answers: List<PiAnswer>) {
        if (current.value.pi?.question?.id != question.id) throw DesktopRpcFailure("prompt_changed")
        act("answer", extra = JSONObject().put("question_id", question.id)
            .put("answers", org.json.JSONArray().apply { answers.forEach { put(it.json()) } }))
    }
    override suspend fun choose(prompt: ConversationPrompt, index: Int): Unit = throw DesktopRpcFailure("pi_reader_read_only")
    override suspend fun key(key: String) { if (key != "Esc") throw DesktopRpcFailure("pi_reader_read_only"); act("stop") }
    @Synchronized
    fun close(): Job {
        cleanup?.let { return it }
        closed = true
        // Disposal runs on the UI thread. TLS socket shutdown may block or throw there.
        // This finite cleanup must outlive the disappearing screen's cancelled scope.
        return CoroutineScope(Dispatchers.IO).launch {
            val releases = listOf<() -> Unit>(client.dispatcher::cancelAll, client.connectionPool::evictAll,
                client.dispatcher.executorService::shutdown)
            for (release in releases) {
                try { release() }
                catch (_: Exception) { Log.w("PiReader", "Connection cleanup failed") }
            }
        }.also { cleanup = it }
    }
}
