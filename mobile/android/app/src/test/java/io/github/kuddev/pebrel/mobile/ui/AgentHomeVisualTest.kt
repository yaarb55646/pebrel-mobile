package io.github.kuddev.pebrel.mobile.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentHomeVisualTest {
    @get:Rule val compose = createComposeRule()
    @Test fun separateAgentCardsAndTopNetworkControlRemainReadable() {
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        val panes = listOf("codex", "claude", "pi").mapIndexed { i, kind ->
            DesktopPane(1, i.toLong() + 1, "${agentLabel(kind)} · 项目", "D:/Projects/mobile", kind, "running", 1,
                agent = DesktopAgent(kind, agentLabel(kind), "session-$i"))
        }
        val desktop = DesktopWorkspace("pc", HostProfile("pc", "我的电脑", "localhost", 22, "user"),
            panes = panes, status = "ready", hasConnected = true, allowInput = true, transport = "LAN")
        var view: View? = null
        var created = false
        compose.setContent { PebrelTheme {
            view = LocalView.current
            TestHomeScreen(desktops = listOf(desktop), onNewAgent = { created = true })
        } }
        for (theme in listOf("Nord", "MintLight")) {
            compose.runOnIdle { app.sessions.selectTheme(theme) }
            compose.onNodeWithText("Codex", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("已连接").assertIsDisplayed()
            compose.runOnIdle {
                val surface = checkNotNull(view)
                val bitmap = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
                surface.draw(Canvas(bitmap))
                val file = File("build/reports/mobile-next/home-$theme.png")
                file.parentFile!!.mkdirs()
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
        compose.onNodeWithContentDescription("新建 Agent").assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(created) }
    }
}
