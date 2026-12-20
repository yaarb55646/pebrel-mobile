package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReaderRenderPolicyTest {
    @get:Rule val compose = createComposeRule()
    @Test fun allReaderRoutesExcludeBackdropIncludingExitTransitionSource() {
        for (route in listOf("conversation", "ssh_chat", "file", "sftp_file")) assertTrue(readerRouteUsesWebView(route))
        for (route in listOf("pane", "home", "settings", "terminal")) assertFalse(readerRouteUsesWebView(route))
    }
    @Test fun richContentInsideCollapsedProcessCannotBeRecorded() {
        val style = ChatMarkdownStyle(Color.Blue, Color.Gray, FontFamily.Monospace, "Image")
        val rich = ChatItem.Assistant("a", "${'$'}x^2${'$'}", parseChatMarkdown("${'$'}x^2${'$'}", style), false, true)
        val plain = ChatItem.Assistant("b", "Answer", parseChatMarkdown("Answer", style), false, true)
        assertTrue(conversationCanSampleBackdrop(listOf(plain)))
        assertFalse(conversationCanSampleBackdrop(listOf(rich)))
        assertFalse(conversationCanSampleBackdrop(listOf(ChatItem.Process("p", listOf(rich, plain), setOf("b")))))
    }
    @Test fun blurCapableHostActuallyOmitsBothRecordingOwnersForReader() {
        var inspected = false
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGlassRendering provides GlassRendering.Blur) {
                    assertNotNull(rememberGlassOverlay())
                    assertNull(rememberGlassOverlay(sampleBackdrop = false))
                    GlassPage(sampleBackdrop = false, topBar = {
                        assertNull(LocalGlassBackdrop.current)
                    }) { _, source ->
                        assertEquals(androidx.compose.ui.Modifier, source)
                        inspected = true
                    }
                }
            }
        }
        compose.runOnIdle { assertTrue(inspected) }
    }
}
