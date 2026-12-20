package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.PiDeliveryReceipt
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w360dp-h800dp")
class PiReaderChromeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pairingLivesInMenuEvenWhenDisconnected() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        var repaired = false
        compose.setContent { MaterialTheme {
            TerminalHeader("Pi", "Reader", "disconnected", {}, {}, conversationActive = true,
                onImmersive = {}, onRepairPairing = { repaired = true })
        } }
        compose.onNodeWithText(context.getString(R.string.pi_reader_repair)).assertDoesNotExist()
        compose.onNodeWithContentDescription(context.getString(R.string.more_actions)).performClick()
        compose.onNodeWithText(context.getString(R.string.pi_reader_repair)).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(repaired) }
    }

    @Test fun successExpiresAndNewReceiptRestartsItsOwnTimer() {
        val receipt = mutableStateOf<PiDeliveryReceipt?>(PiDeliveryReceipt("one", "sent"))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        compose.setContent { MaterialTheme {
            rememberPiDeliveryNotice(receipt.value)?.let { Text(stringResource(it)) }
        } }
        compose.onNodeWithText(context.getString(R.string.pi_reader_sent)).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(1200)
        compose.runOnIdle { receipt.value = PiDeliveryReceipt("two", "sent") }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText(context.getString(R.string.pi_reader_sent)).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1200)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(context.getString(R.string.pi_reader_sent)).assertDoesNotExist()
    }

    @Test fun conversationComposerRemainsCompactAndGrowsForText() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        val compact = mutableStateOf(false)
        val text = "First line\nSecond line\nThird line"
        compose.setContent { MaterialTheme {
            CommandComposer("pi-chrome", repository, true, false, null, null,
                conversation = true, compactEditor = compact.value) { true }
        } }
        try {
            // Conversation mode already uses the compact editor in both reader layouts.
            val before = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            compose.onNodeWithContentDescription(context.getString(R.string.composer_expand_editor)).assertDoesNotExist()
            compose.onNodeWithContentDescription(context.getString(R.string.send)).assertIsNotEnabled()
            compose.runOnIdle { compact.value = true }
            val empty = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            assertEquals("Reader layout must not add editor chrome", before, empty, 0.5f)
            compose.onNode(hasSetTextAction()).performTextInput(text)
            compose.waitForIdle()
            val grown = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            assertTrue("Multiline input must grow", grown > empty)
            compose.onNodeWithContentDescription(context.getString(R.string.send)).assertIsEnabled().assertHeightIsAtLeast(48.dp)
            compose.runOnIdle { compact.value = false }
            compose.onNode(hasSetTextAction()).assertTextEquals(text)
            compose.onNodeWithContentDescription(context.getString(R.string.composer_expand_editor)).assertDoesNotExist()
            compose.onNode(hasSetTextAction()).performTextClearance()
            val cleared = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            assertEquals("Clearing the draft must restore the compact height", empty, cleared, 0.5f)
            compose.onNodeWithContentDescription(context.getString(R.string.send)).assertIsNotEnabled()
        } finally { repository.closeAll() }
    }

    @Test fun terminalCompactComposerSavesHeightAndStillGrowsForText() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = SessionRepository(context)
        val compact = mutableStateOf(false)
        compose.setContent { MaterialTheme {
            CommandComposer("terminal-chrome", repository, true, false, null, null,
                compactEditor = compact.value) { true }
        } }
        try {
            val before = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            compose.runOnIdle { compact.value = true }
            compose.waitForIdle()
            val after = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            assertTrue("Compact empty composer must free vertical space", after < before)
            compose.onNode(hasSetTextAction()).performTextInput("First line\nSecond line\nThird line")
            compose.waitForIdle()
            val grown = compose.onNodeWithTag("composer-editor").fetchSemanticsNode().boundsInRoot.height
            assertTrue("Multiline input must grow", grown > after)
            compose.onNodeWithContentDescription(context.getString(R.string.send)).assertIsEnabled()
            compose.onNodeWithContentDescription(context.getString(R.string.composer_expand_editor)).performClick()
            compose.onNode(hasSetTextAction()).assertTextContains("First line\nSecond line\nThird line")
        } finally { repository.closeAll() }
    }
}
