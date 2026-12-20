package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InlineRichMessageTest {
    private val style = ChatMarkdownStyle(Color.Blue, Color.Gray, FontFamily.Monospace, "Image")
    private val colors = ReaderColors("#ffffff", "#111111", "#555555", "#f5f5f5", "#dddddd", "#226633")
    @Test fun longCalculusReplyPreservesClosingChecklistAndCodeExamples() {
        val source = checkNotNull(javaClass.getResource("/reader/calculus-with-code.md")).readText()
        val parsed = parseChatMarkdown(source, style)
        assertTrue(parsed.rich)
        val document = embeddedReaderDocument(prepareReader(source, "message.md", true, colors, "Copy", "Image"))
        assertTrue(document.body.contains("现在重点看手机端这几个地方"))
        assertTrue(document.body.contains("告诉我实际长什么样"))
        assertTrue(document.body.contains("<code>\\dfrac</code>"))
        assertTrue(document.body.contains("<code>\\mathrm{d}x</code>"))
        assertTrue(document.code.size > 12)
        val output = File("build/reports/inline-reader/calculus.html")
        output.parentFile!!.mkdirs(); output.writeText(document.html)
    }
    @Test fun inlineBlockAndFencedMathKeepLocalAssetsGuardedLinksAndSource() {
        val source = """
            # 公式验证
            Inline ${'$'}x^2 + y^2 = z^2${'$'} and \(a_1 + b_2\).

            ${'$'}${'$'}
            \frac{1}{2} + \sqrt{x}
            ${'$'}${'$'}

            ```math
            \sum_{i=1}^{n} i = \frac{n(n+1)}{2}
            ```

            [Documentation](https://example.com)
            <script>window.untrusted=true</script>
        """.trimIndent()
        assertTrue(parseChatMarkdown(source, style).rich)
        val plain = prepareReader(source, "message.md", true, colors, "Copy", "Image")
        val embedded = embeddedReaderDocument(plain)
        assertEquals(plain.code, embedded.code)
        assertEquals(4, embedded.code.size)
        assertTrue(embedded.html.contains("reader/katex/katex.min.js"))
        assertTrue(embedded.html.contains("pebrel-link:${embedded.token}:0"))
        assertFalse(embedded.html.contains("<script>window.untrusted"))
        assertTrue(embedded.html.contains("max-width:none"))
        assertTrue(embedded.html.contains("name=\"pebrel-document\""))
        val output = File("build/reports/inline-reader/message.html")
        output.parentFile!!.mkdirs(); output.writeText(embedded.html)
    }
    @Test fun geometryBridgeRejectsUnboundedOrNonNumericInput() {
        val values = mutableListOf<Pair<String, Int>>()
        val bridge = ReaderHeightBridge { token, value -> values += token to value }
        bridge.report("t", Double.NaN); bridge.report("t", Double.POSITIVE_INFINITY)
        bridge.report("t", -1.0); bridge.report("t", 1_000_001.0); bridge.report("x".repeat(33), 100.0)
        assertTrue(values.isEmpty())
        bridge.report("t", 100.2)
        assertEquals(listOf("t" to 101), values)
    }
    @Test fun everyBundledMathFontIsAllowedButFilePathsAndOtherAssetsAreNot() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val fonts = context.assets.list("reader/katex/fonts")!!
        assertTrue(fonts.any { it.startsWith("KaTeX_Size2") })
        fonts.forEach { assertTrue(it, isReaderAsset("reader/katex/fonts/$it")) }
        assertFalse(isReaderAsset("reader/katex/fonts/../../private.woff2"))
        assertFalse(isReaderAsset("reader/katex/fonts/arbitrary.woff2"))
        assertFalse(isReaderAsset("reader/unknown.js"))
    }
}
