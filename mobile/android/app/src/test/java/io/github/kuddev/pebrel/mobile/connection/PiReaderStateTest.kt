package io.github.kuddev.pebrel.mobile.connection

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PiReaderStateTest {
    @Test fun legacyPagesRemainReadableAndActivityDoesNotNeedMessages() {
        val old = parsePiReaderState(JSONObject())
        assertNull(old.question); assertTrue(old.todos.isEmpty())
        val working = parsePiReaderState(JSONObject("""{"phase":"thinking","queued":true}"""))
        assertEquals("thinking", working.phase); assertTrue(working.queued)
    }
    @Test fun structuredTodosAndQuestionsRetainAllOptionsAndStatuses() {
        val value = JSONObject("""{"todos":[{"id":1,"subject":"Done","status":"completed"},
          {"id":2,"subject":"Working","status":"in_progress"},{"id":3,"subject":"Later","status":"pending"}],
          "question":{"id":"q","questions":[{"question":"Choose","header":"Title","multiSelect":true,
          "options":[{"label":"A","description":"long description"},{"label":"B"},{"label":"C"},{"label":"D"}]}]}}""")
        val state = parsePiReaderState(value)
        assertEquals(listOf("completed", "in_progress", "pending"), state.todos.map { it.status })
        assertEquals(4, state.question!!.questions.single().options.size)
        assertTrue(state.question.questions.single().multiple)
        value.getJSONArray("todos").getJSONObject(1).put("id", 1)
        assertTrue(runCatching { parsePiReaderState(value) }.isFailure)
    }
}
