package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.connection.*
import io.github.kuddev.pebrel.mobile.session.SessionRepository
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w360dp-h800dp")
class PiInteractionCardsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectTypeGoBackReopenAndSubmitOnSmallScreen() {
        val repository = SessionRepository(ApplicationProvider.getApplicationContext())
        val question = PiQuestionnaire("q", listOf(
            PiQuestion("First", "Choose a format", listOf(PiQuestionOption("Markdown", "Readable"), PiQuestionOption("Text", "Plain")), false),
            PiQuestion("Second", "Choose a check", listOf(PiQuestionOption("Unit", "Offline"), PiQuestionOption("Device", "Phone")), false)))
        var sent: List<PiAnswer>? = null
        val visible = mutableStateOf(true)
        val enabled = mutableStateOf(true)
        compose.setContent { MaterialTheme {
            if (visible.value) PiQuestionCard(question, "session", repository, enabled.value, false) { sent = it }
        } }
        try {
            compose.onNodeWithText("Markdown").performClick()
            compose.onNodeWithContentDescription("Next question").performClick()
            compose.onNodeWithText("Type your own answer").performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("Keep drafts\nTest offline")
            compose.onNodeWithContentDescription("Previous question").performClick()
            compose.onNodeWithText("Text").performClick()
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            compose.runOnIdle { visible.value = true; enabled.value = false }
            compose.onNodeWithContentDescription("Next question").performClick()
            compose.onNode(hasSetTextAction()).assertTextContains("Keep drafts\nTest offline")
            compose.onNodeWithText("Submit all answers").assertIsNotEnabled()
            compose.runOnIdle { enabled.value = true }
            compose.onNodeWithText("Submit all answers").performClick()
            compose.runOnIdle {
                assertEquals("Text", sent!![0].answer)
                assertEquals("custom", sent!![1].kind)
                assertEquals("Keep drafts\nTest offline", sent!![1].answer)
            }
        } finally { repository.closeAll() }
    }

    @Test fun todoSummaryExpandsToAllStatuses() {
        compose.setContent { MaterialTheme { PiTodoCard(listOf(
            PiTodo(1, "Read", "completed", ""), PiTodo(2, "Build", "in_progress", "Building"),
            PiTodo(3, "Verify", "pending", "")), "session") } }
        compose.onNodeWithText("Tasks 1/3 · Building").assertIsDisplayed()
        compose.onNodeWithContentDescription("Expand").performClick()
        compose.onNodeWithText("✓ Done").assertDoesNotExist()
        compose.onNodeWithText("● Active").assertDoesNotExist()
        compose.onNodeWithText("○ Pending").assertDoesNotExist()
        compose.onNodeWithText("Read", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Build", substring = false).assertIsDisplayed()
        compose.onNodeWithText("Verify", substring = true).assertIsDisplayed()
        val completedLayout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Read", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(completedLayout) }
        assertEquals(TextDecoration.LineThrough, completedLayout.single().layoutInput.style.textDecoration)
    }
}
