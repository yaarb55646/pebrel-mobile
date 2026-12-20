package io.github.kuddev.pebrel.mobile.ui

import io.github.kuddev.pebrel.mobile.connection.PiAnswer
import io.github.kuddev.pebrel.mobile.connection.PiQuestionnaire
import org.json.JSONArray
import org.json.JSONObject

/** Kept in the same session-owned draft store as the normal composer, never in command history. */
internal data class PiAnswerDraft(val custom: Boolean = false, val text: String = "", val selected: List<String> = emptyList())
internal data class PiQuestionDraft(val index: Int, val rows: List<PiAnswerDraft>) {
    fun change(index: Int, row: PiAnswerDraft) = copy(rows = rows.mapIndexed { i, old -> if (i == index) row else old })
    fun answers(question: PiQuestionnaire): List<PiAnswer>? {
        if (rows.size != question.questions.size) return null
        return rows.mapIndexed { i, row ->
            val q = question.questions[i]
            when {
                row.custom && row.text.isNotBlank() && row.text.toByteArray().size <= 8192 -> PiAnswer(i, "custom", row.text)
                row.custom || row.selected.isEmpty() || row.selected.any { s -> q.options.none { it.label == s } } -> return null
                q.multiple -> PiAnswer(i, "multi", selected = row.selected)
                row.selected.size == 1 -> PiAnswer(i, "option", row.selected.single())
                else -> return null
            }
        }
    }
    fun encode(): String = JSONObject().put("index", index).put("rows", JSONArray().apply {
        rows.forEach { put(JSONObject().put("custom", it.custom).put("text", it.text).put("selected", JSONArray(it.selected))) }
    }).toString()

    companion object {
        fun restore(raw: String?, question: PiQuestionnaire): PiQuestionDraft {
            val empty = PiQuestionDraft(0, List(question.questions.size) { PiAnswerDraft() })
            if (raw.isNullOrBlank() || raw.length > 48 * 1024) return empty
            return runCatching {
                val value = JSONObject(raw)
                val rows = value.getJSONArray("rows")
                require(rows.length() == question.questions.size)
                PiQuestionDraft(value.getInt("index").coerceIn(question.questions.indices), (0 until rows.length()).map { i ->
                    val row = rows.getJSONObject(i)
                    val selected = row.getJSONArray("selected")
                    require(selected.length() <= 4)
                    PiAnswerDraft(row.getBoolean("custom"), row.getString("text").take(8192),
                        (0 until selected.length()).map(selected::getString).distinct())
                })
            }.getOrDefault(empty)
        }
    }
}
