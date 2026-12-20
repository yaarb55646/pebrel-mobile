package io.github.kuddev.pebrel.mobile.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PiReaderLayoutTest {
    @get:Rule val compose = createComposeRule()
    @Test fun normalReadingKeepsMostHeightForContentAndRendersTaskStates() {
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        val repository = SessionRepository(app)
        val source = object : ConversationSource {
            override val state = MutableStateFlow(ConversationPage(ConversationIdentity("pi", "layout"), loaded = true,
                canSend = true, state = "finished", messages = listOf(
                    ConversationMessage("u", "user", "请检查阅读布局", null, null, true, false),
                    ConversationMessage("t", "thinking", "检查布局和交互。", null, null, true, false),
                    ConversationMessage("m", "assistant", "先核对任务，再检查正文。", null, null, true, false),
                    ConversationMessage("tool", "tool", "{}", "read", "fixture", true, false),
                    ConversationMessage("end:0", "assistant", "## 检查完成\n\n普通阅读模式现在可以直接查看完整回复。\n\n- 配对入口已移入菜单。\n- 状态信息不会重复堆叠。\n- 思考与工具过程可以随时展开。\n\n中途正文仍保留在过程记录中。", null, null, true, false,
                        finalReply = true, source = "end")), pi = PiReaderState("finished", "", false, "sent",
                    listOf(PiTodo(1,"检查布局","completed",""), PiTodo(2,"调整工具分组","in_progress","调整工具分组"),
                        PiTodo(3,"手机验收","pending","")), null)))
            override suspend fun refresh(older: Boolean) = false
            override suspend fun send(text: String) {}
            override suspend fun choose(prompt: ConversationPrompt, index: Int) {}
            override suspend fun key(key: String) {}
        }
        var view: View? = null
        compose.setContent { PebrelTheme {
            view = LocalView.current
            ConversationView(source, ConversationHost("π - Pi", "Pi", true, true, "done", "layout"), repository, {}) { immersive ->
                TerminalHeader("π - Pi", "Pi · 已完成", "ready", {}, {}, conversationActive = true,
                    standalone = false, onImmersive = immersive, onRepairPairing = {})
            }
        } }
        fun capture(name: String) = compose.runOnIdle {
            val surface = checkNotNull(view)
            val bitmap = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
            surface.draw(Canvas(bitmap))
            val file = File("build/reports/pi-reader/$name.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        try {
            compose.waitUntil(5000) { compose.onAllNodesWithText("检查完成").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("更换阅读配对").assertDoesNotExist()
            compose.onNodeWithText("消息已提交给 Pi。").assertDoesNotExist()
            compose.onNodeWithText("任务 1/3 · 调整工具分组").assertIsDisplayed()
            val title = compose.onNodeWithText("π - Pi").fetchSemanticsNode().boundsInRoot
            val tasks = compose.onNodeWithText("任务 1/3 · 调整工具分组").fetchSemanticsNode().boundsInRoot
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue("More than half the normal viewport is available between header and dock", tasks.top - title.bottom > root.height * .5f)
            capture("normal-collapsed")
            compose.onNodeWithContentDescription("展开").performClick()
            compose.onNodeWithText("手机验收", substring = true).assertIsDisplayed()
            capture("tasks-expanded")
        } finally { repository.closeAll() }
    }
}
