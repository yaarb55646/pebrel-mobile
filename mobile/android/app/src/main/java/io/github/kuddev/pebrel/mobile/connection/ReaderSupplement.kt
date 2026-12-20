package io.github.kuddev.pebrel.mobile.connection

import org.json.JSONObject
import kotlinx.coroutines.CancellationException

/** Existing terminal input, bound to the reader's live identity and checked at dispatch. */
internal suspend fun sendReaderSupplement(
    identity: ConversationIdentity,
    text: String,
    active: () -> Boolean,
    request: suspend (String, JSONObject) -> JSONObject,
    dispatch: suspend (String, JSONObject, () -> Boolean) -> Unit,
) {
    if (text.isBlank() || text.toByteArray().size > 8192) throw DesktopRpcFailure("invalid_params")
    // The established mobile terminal channel accepts a single plain line. Do not turn line breaks into Enter.
    if (text.any(Char::isISOControl)) throw DesktopRpcFailure("reader_supplement_multiline")
    fun verify() { if (!active()) throw DesktopRpcFailure("conversation_identity_changed") }
    verify()
    val status = request("conversation.read", JSONObject().put("identity", identity.json()))
    verify()
    val seen = status.getJSONObject("identity")
    if (seen.getString("kind") != identity.kind || seen.getString("session_id") != identity.session ||
        seen.getLong("epoch") != identity.epoch) throw DesktopRpcFailure("conversation_identity_changed")
    if (!status.isNull("prompt") || status.getString("state") !in setOf("running", "idle", "finished")) {
        throw DesktopRpcFailure("agent_busy")
    }
    val screen = request("pane.read", JSONObject().put("lines", 40)).optString("text")
    verify()
    if (screen.isBlank() || TerminalPrompt.parse(screen) != null) throw DesktopRpcFailure("agent_busy")
    try {
        dispatch("pane.prompt", JSONObject().put("text", text).put("submit", true), active)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: DesktopRpcFailure) {
        throw error
    } catch (_: Exception) {
        throw DesktopRpcFailure("delivery_unknown")
    }
}
