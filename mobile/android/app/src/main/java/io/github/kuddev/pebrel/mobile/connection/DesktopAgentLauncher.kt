package io.github.kuddev.pebrel.mobile.connection

import android.util.Base64
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

data class AgentLaunchChoice(val cwd: String, val kind: String, val split: DesktopPane? = null, val direction: String = "left_right")

/** Uses a fresh shell owned by this operation. No commands ever go into an
 * existing Agent's input. Split operations use the installed official CLI. */
class DesktopAgentLauncher internal constructor(
    private val request: suspend (String, JSONObject) -> JSONObject,
    private val tabs: DesktopTabs,
) {
    suspend fun launch(choice: AgentLaunchChoice, window: Long?): DesktopPane {
        require(choice.kind in setOf("claude", "codex", "pi"))
        require(choice.cwd.isNotBlank() && choice.cwd.length <= 2048 && choice.cwd.none(Char::isISOControl))
        require(choice.direction in setOf("left_right", "top_bottom"))
        val shell = tabs.newTerminal(window, choice.cwd)
        val bootstrap = checkNotNull(shell.primaryPane)
        val command = if (choice.kind == "codex") "codex --no-daemon" else choice.kind
        if (choice.split == null) {
            request("pane.prompt", target(bootstrap).put("text", command).put("submit", true))
            return bootstrap // The caller opens the terminal for trust/login or Agent startup.
        }
        request("pane.prompt", target(bootstrap).put("text", splitCommand(choice)).put("submit", true))
        // Receipt is emitted by the helper shell, not inferred from Agent text.
        repeat(60) {
            delay(500)
            val text = request("pane.read", target(bootstrap).put("lines", 100)).optString("text")
            val result = launchReceipt(text)
            if (result != null) {
                if (!result.optBoolean("ok")) throw DesktopRpcFailure("agent_launch_failed")
                val snapshot = request("runtime.snapshot", JSONObject())
                val pane = parseDesktopPanes(snapshot).firstOrNull {
                    it.window == result.getLong("window_id") && it.id == result.getLong("pane_id")
                } ?: throw DesktopRpcFailure("target_not_found")
                // Close only our idle helper. If the desktop still considers it busy,
                // keep it visible rather than force-closing a running shell.
                try { tabs.close(shell) } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { /* retained helper is safe to close from the tab list */ }
                return pane
            }
        }
        throw DesktopRpcFailure("agent_launch_unknown")
    }

    private fun target(pane: DesktopPane) = JSONObject().put("window_id", pane.window).put("pane_id", pane.id)
}

internal fun splitCommand(choice: AgentLaunchChoice): String {
    val pane = requireNotNull(choice.split)
    require(choice.kind in setOf("claude", "codex", "pi"))
    require(choice.direction in setOf("left_right", "top_bottom"))
    require(choice.cwd.isNotBlank() && choice.cwd.none(Char::isISOControl))
    val executable = if (choice.kind == "codex") "codex --no-daemon" else choice.kind
    val spec = JSONObject().put("steps", JSONArray()
        .put(JSONObject().put("id", "target").put("op", "split").put("direction", choice.direction)
            .put("target", JSONObject().put("window_id", pane.window).put("pane_id", pane.id)))
        .put(JSONObject().put("id", "launch").put("op", "run").put("wait", false)
            .put("target", JSONObject().put("step", "target").put("field", "pane_id"))
            .put("command", "Set-Location -LiteralPath '${choice.cwd.replace("'", "''")}' -ErrorAction Stop; $executable")))
        .put("on_error", "stop").toString().replace("'", "''")
    val script = "\$specFile = [IO.Path]::GetTempFileName(); try { [IO.File]::WriteAllText(\$specFile, '$spec', [Text.UTF8Encoding]::new(\$false)); " +
        "\$process = New-Object Diagnostics.Process; \$process.StartInfo.FileName = \$env:PEBREL_CLI; " +
        "\$process.StartInfo.Arguments = 'ctl orchestrate --file \"' + \$specFile + '\" --timeout-ms 15000'; " +
        "\$process.StartInfo.UseShellExecute = \$false; \$process.StartInfo.CreateNoWindow = \$true; " +
        "\$process.StartInfo.RedirectStandardOutput = \$true; [void]\$process.Start(); " +
        "\$raw = \$process.StandardOutput.ReadToEnd(); \$process.WaitForExit(); \$process.Dispose(); " +
        "\$r = (\$raw | Out-String) | ConvertFrom-Json; \$a = \$r.result.steps[0].action; " +
        "\$receipt = @{ok=(\$r.ok -and \$r.result.ok);window_id=\$a.window_id;pane_id=\$a.pane_id} | ConvertTo-Json -Compress; " +
        "[Console]::WriteLine('PEBREL_AGENT_RESULT ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(\$receipt))) " +
        "} finally { Remove-Item -LiteralPath \$specFile -ErrorAction SilentlyContinue }"
    return "powershell -NoProfile -NonInteractive -EncodedCommand " + Base64.encodeToString(script.toByteArray(Charsets.UTF_16LE), Base64.NO_WRAP)
}

internal fun launchReceipt(text: String): JSONObject? {
    val lines = text.lines().map(String::trim)
    val start = lines.indexOfLast { it.startsWith("PEBREL_AGENT_RESULT ") }
    if (start < 0) return null
    val base64 = lines[start].removePrefix("PEBREL_AGENT_RESULT ") + lines.drop(start + 1)
        .takeWhile { it.isNotEmpty() && it.matches(Regex("[A-Za-z0-9+/=]+")) }.joinToString("")
    return runCatching { JSONObject(String(Base64.decode(base64, Base64.DEFAULT))) }.getOrNull()
}
