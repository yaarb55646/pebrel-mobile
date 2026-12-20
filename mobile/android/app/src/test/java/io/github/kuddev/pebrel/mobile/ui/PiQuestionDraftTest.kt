package io.github.kuddev.pebrel.mobile.ui

import io.github.kuddev.pebrel.mobile.connection.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PiQuestionDraftTest {
    private val question = PiQuestionnaire("q", listOf(
        PiQuestion("one", "Choose", listOf(PiQuestionOption("A", ""), PiQuestionOption("B", "")), false),
        PiQuestion("two", "Which", listOf(PiQuestionOption("X", ""), PiQuestionOption("Y", "")), true)))

    @Test fun backNavigationAndReopeningPreserveOptionsAndCustomText() {
        val draft = PiQuestionDraft.restore(null, question)
            .change(0, PiAnswerDraft(selected = listOf("B")))
            .change(1, PiAnswerDraft(custom = true, text = "中文\nSecond line"))
            .copy(index = 1)
        val restored = PiQuestionDraft.restore(draft.encode(), question)
        assertEquals(draft, restored)
        val back = restored.copy(index = 0).change(0, PiAnswerDraft(selected = listOf("A")))
        assertEquals("中文\nSecond line", back.answers(question)!![1].answer)
        assertEquals("A", back.answers(question)!![0].answer)
    }

    @Test fun incompleteInvalidAndOversizedAnswersCannotBeSubmitted() {
        val blank = PiQuestionDraft.restore(null, question)
        assertNull(blank.answers(question))
        val selected = blank.change(0, PiAnswerDraft(selected = listOf("B")))
            .change(1, PiAnswerDraft(selected = listOf("X", "Y")))
        assertEquals("multi", selected.answers(question)!![1].kind)
        assertNull(selected.change(0, PiAnswerDraft(custom = true, text = "  ")).answers(question))
        assertNull(selected.change(0, PiAnswerDraft(custom = true, text = "中".repeat(3000))).answers(question))
        assertNull(selected.change(0, PiAnswerDraft(selected = listOf("Unknown"))).answers(question))
    }
}
