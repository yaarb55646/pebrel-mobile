package io.github.kuddev.pebrel.mobile

import android.app.Application
import io.github.kuddev.pebrel.mobile.session.AgentAvatars
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import io.github.kuddev.pebrel.mobile.session.TerminalFonts
import java.io.File

data class HostIconSpec(val id: String, val glyph: String, val zh: String, val en: String)

class PebrelApplication : Application() {
    internal val tailnet by lazy { io.github.kuddev.pebrel.mobile.connection.EmbeddedTailnet(this) }
    override fun onCreate() {
        super.onCreate()
        android.util.Log.i("PebrelSession", "process_created pid=${android.os.Process.myPid()}")
        io.github.kuddev.pebrel.mobile.connection.TailnetSockets.owner = tailnet
    }
    val sessions by lazy { SessionRepository(this) }
    internal val agentAvatars by lazy { AgentAvatars { File(noBackupFilesDir, "agent-avatars") } }
    /** Called only by a visible user control; Application creation alone cannot start an FGS. */
    internal fun setTailnetEnabled(enabled: Boolean) {
        tailnet.setEnabled(enabled)
        if (enabled) io.github.kuddev.pebrel.mobile.session.SessionService.ensureStarted(this)
    }
    val terminalTypeface by lazy {
        TerminalFonts.typeface(this, "maple")
    }
    fun terminalTypeface(family: String): android.graphics.Typeface = TerminalFonts.typeface(this, family)
    val themes by lazy {
        org.json.JSONObject(assets.open("themes.json").bufferedReader().use { it.readText() })
    }
    val hostIcons by lazy {
        val rows = org.json.JSONArray(assets.open("host-icons.json").bufferedReader().use { it.readText() })
        (0 until rows.length()).map { rows.getJSONObject(it).let { row ->
            HostIconSpec(row.getString("id"), row.getString("glyph"), row.getString("zh"), row.getString("en"))
        } }
    }
}
