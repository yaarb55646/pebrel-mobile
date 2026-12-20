package io.github.kuddev.pebrel.mobile.connection

import android.util.Base64
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AgentCreationTest {
    @Test fun splitNamesTheExactPaneAndKeepsHostilePathsInsideLiteralStrings() {
        val pane = DesktopPane(7, 19, "Agent", "D:/old", "", "idle", 1)
        val path = "D:/a'b/\$special"
        val command = splitCommand(AgentLaunchChoice(path, "codex", pane))
        val script = String(Base64.decode(command.substringAfter("-EncodedCommand "), Base64.DEFAULT), Charsets.UTF_16LE)
        val spec = script.substringAfter("WriteAllText(\$specFile, '").substringBefore("', [Text.UTF8Encoding]").replace("''", "'")
        val steps = JSONObject(spec).getJSONArray("steps")
        assertEquals(19, steps.getJSONObject(0).getJSONObject("target").getInt("pane_id"))
        assertEquals(7, steps.getJSONObject(0).getJSONObject("target").getInt("window_id"))
        assertEquals("Set-Location -LiteralPath 'D:/a''b/\$special' -ErrorAction Stop; codex --no-daemon", steps.getJSONObject(1).getString("command"))
        assertFalse(steps.getJSONObject(1).getBoolean("wait"))
    }

    @Test fun wrappedReceiptIsDecodedWithoutReadingTheShellPromptAsPayload() {
        val raw = Base64.encodeToString("""{"ok":true,"window_id":7,"pane_id":19}""".toByteArray(), Base64.NO_WRAP)
        val text = "PEBREL_AGENT_RESULT " + raw.take(25) + "\n" + raw.drop(25) + "\n\nPS D:>"
        assertEquals(19, launchReceipt(text)!!.getInt("pane_id"))
        assertNull(launchReceipt("no receipt"))
    }

    @Test fun durationUsesOnlyShortTerminalActivityLines() {
        assertEquals("✻ Checking repository (6m08s)", readerActivity("Answer\n✻ Checking repository (6m08s · esc to interrupt)"))
        assertEquals("", readerActivity("The example says (6m08s)"))
        assertEquals("", readerActivity("✻ Checking repository"))
    }
}
