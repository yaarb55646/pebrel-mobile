package io.github.kuddev.pebrel.mobile.connection

import org.json.JSONArray
import org.json.JSONObject

data class PiTodo(val id: Long, val subject: String, val status: String, val activeForm: String)
data class PiQuestionOption(val label: String, val description: String)
data class PiQuestion(val header: String, val text: String, val options: List<PiQuestionOption>, val multiple: Boolean)
data class PiQuestionnaire(val id: String, val questions: List<PiQuestion>)
data class PiAnswer(val questionIndex: Int, val kind: String, val answer: String? = null, val selected: List<String> = emptyList()) {
    fun json() = JSONObject().put("questionIndex", questionIndex).put("kind", kind)
        .put("answer", answer ?: JSONObject.NULL).apply { if (kind == "multi") put("selected", JSONArray(selected)) }
}
data class PiReaderState(val phase: String, val tool: String, val queued: Boolean, val delivery: String,
                         val todos: List<PiTodo>, val question: PiQuestionnaire?)

internal fun parsePiReaderState(value: JSONObject): PiReaderState {
    val tasks = value.optJSONArray("todos") ?: JSONArray()
    require(tasks.length() <= 100)
    val todos = (0 until tasks.length()).map { index ->
        val row = tasks.getJSONObject(index)
        val status = row.getString("status")
        require(status in setOf("pending", "in_progress", "completed"))
        PiTodo(row.getLong("id"), row.boundedText("subject", 512), status, row.optString("activeForm").take(512))
    }
    require(todos.map { it.id }.distinct().size == todos.size)
    val question = value.optJSONObject("question")?.let { pending ->
        val id = pending.boundedText("id", 128)
        val questions = pending.getJSONArray("questions")
        require(questions.length() in 1..4)
        PiQuestionnaire(id, (0 until questions.length()).map { i ->
            val q = questions.getJSONObject(i)
            val options = q.getJSONArray("options")
            require(options.length() in 2..4)
            PiQuestion(q.optString("header").take(128), q.boundedText("question", 8192),
                (0 until options.length()).map { j ->
                    val option = options.getJSONObject(j)
                    PiQuestionOption(option.boundedText("label", 512), option.optString("description").take(8192))
                }, q.optBoolean("multiSelect"))
        })
    }
    return PiReaderState(value.optString("phase"), value.optString("active_tool").take(128),
        value.optBoolean("queued"), value.optString("delivery"), todos, question)
}

private fun JSONObject.boundedText(key: String, max: Int): String = getString(key).also {
    require(it.isNotBlank() && it.length <= max)
}
