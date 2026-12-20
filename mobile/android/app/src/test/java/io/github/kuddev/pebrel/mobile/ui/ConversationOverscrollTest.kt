package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Velocity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp")
class ConversationOverscrollTest {
    @get:Rule val compose = createComposeRule()
    private val style = ChatMarkdownStyle(Color.Blue, Color.Gray, FontFamily.Monospace, "Image")

    @Test fun richTimelineScrollsWithoutSendingContentThroughEdgeEffect() = checkScroll(rich = true)

    @Test fun plainTimelineRetainsItsPlatformEdgeEffect() = checkScroll(rich = false)

    private fun checkScroll(rich: Boolean) {
        val probe = ScrollProbe()
        val factory = ProbeFactory(probe)
        val rows = (0 until 40).map { index ->
            val source = "Message $index\n\n" + "A readable paragraph. ".repeat(12)
            ChatItem.Assistant("plain-$index", source, parseChatMarkdown(source, style), false, true)
        }
        // Keep the WebView outside the viewport. The entire list must be safe before
        // rich content enters it; a visible-row-only policy leaves scrolling races.
        val formula = ChatItem.Assistant("formula", "\$x^2\$", parseChatMarkdown("\$x^2\$", style), false, true)
        val items = if (rich) rows + formula else rows
        lateinit var list: LazyListState
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalOverscrollFactory provides factory) {
                    list = rememberLazyListState()
                    val clipboard = rememberReaderClipboard("overscroll") {}
                    ChatTimeline(items, false, "", "Codex", list, PaddingValues(), false, false, {},
                        ChatActions(clipboard, {}, {}), Modifier.fillMaxSize())
                }
            }
        }
        compose.onNodeWithTag("conversation-timeline").performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertTrue("Normal scrolling remains available", list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)
            if (rich) assertEquals("A rich timeline must bypass the recording edge effect", 0, probe.scrolls)
            else assertTrue("Plain lists still use the platform effect", probe.scrolls > 0)
        }
    }

    private data class ProbeFactory(val probe: ScrollProbe) : OverscrollFactory {
        override fun createOverscrollEffect(): OverscrollEffect = probe
    }

    private class ScrollProbe : OverscrollEffect {
        var scrolls = 0
        override val isInProgress = false
        override val node: DelegatableNode = object : Modifier.Node() {}
        override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
            scrolls++
            return performScroll(delta)
        }
        override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
            performFling(velocity)
        }
    }
}
