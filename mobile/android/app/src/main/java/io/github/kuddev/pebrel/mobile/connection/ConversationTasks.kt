package io.github.kuddev.pebrel.mobile.connection

import org.json.JSONArray
import org.json.JSONObject

data class ConversationTasks(val tasks: List<PiTodo>, val partial: Boolean)

/** Rebuild from observed successful calls only; never invent tasks from ordinary model prose. */
internal fun conversationTasks(messages: List<ConversationMessage>, historyMissing: Boolean): ConversationTasks {
    val tasks = linkedMapOf<String, PiTodo>()
    var partial = historyMissing
    var sequence = 0L
    fun status(value: String): String? = when (value) {
        "pending", "in_progress", "completed", "deleted" -> value
        else -> null
    }
    fun snapshot(rows: JSONArray, field: String): Boolean {
        if (rows.length() > 100) return false
        val next = linkedMapOf<String, PiTodo>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: return false
            val title = row.optString(field)
            val state = status(row.optString("status")) ?: return false
            if (title.isBlank() || title.length > 8192 || state == "deleted") return false
            next[i.toString()] = PiTodo(i.toLong(), title.take(512), state, row.optString("activeForm").take(512))
        }
        tasks.clear(); tasks.putAll(next); partial = false; sequence = rows.length().toLong()
        return true
    }
    for (message in messages) {
        if (message.role != "tool") continue
        val name = message.name.orEmpty().substringAfterLast("__").substringAfterLast('.').lowercase().filter(Char::isLetterOrDigit)
        if (name !in setOf("todowrite", "todoread", "updateplan", "taskcreate", "taskupdate", "tasklist")) continue
        if (!message.complete || message.error) continue
        if (message.truncated) { partial = true; continue }
        val input = runCatching { JSONObject(message.text) }.getOrNull()
        val output = runCatching { JSONObject(message.detail.orEmpty()) }.getOrNull()
        // Some official versions omit the error bit. A structured error must not mutate task state.
        if (output?.optBoolean("isError") == true || output?.has("error") == true) continue
        when (name) {
            "todowrite", "updateplan" -> {
                val field = if (name == "updateplan") "plan" else "todos"
                val rows = input?.optJSONArray(field)
                if (rows == null || !snapshot(rows, if (name == "updateplan") "step" else "content")) partial = true
            }
            "todoread" -> {
                val rows = output?.optJSONArray("todos")
                if (rows != null && !snapshot(rows, "content")) partial = true
            }
            "taskcreate" -> {
                val id = output?.optString("taskId")?.takeIf(String::isNotBlank)
                    ?: output?.optJSONObject("task")?.optString("id")?.takeIf(String::isNotBlank)
                    ?: Regex("Task #([A-Za-z0-9_-]+) created successfully", RegexOption.IGNORE_CASE)
                        .find(message.detail.orEmpty())?.groupValues?.get(1)
                val title = input?.optString("subject")
                if (id == null || title.isNullOrBlank() || tasks.size >= 100) { partial = true; continue }
                tasks[id] = PiTodo(tasks[id]?.id ?: ++sequence, title.take(512), "pending", input.optString("activeForm").take(512))
            }
            "taskupdate" -> {
                val id = input?.optString("taskId")
                val old = tasks[id]
                val updated = input?.optString("status")?.takeIf(String::isNotBlank)
                if (updated == "deleted") { tasks.remove(id); continue }
                if (old == null || updated != null && status(updated) == null) { partial = true; continue }
                tasks[id!!] = old.copy(status = updated ?: old.status,
                    subject = input.optString("subject").takeIf(String::isNotBlank)?.take(512) ?: old.subject,
                    activeForm = input.optString("activeForm").takeIf(String::isNotBlank)?.take(512) ?: old.activeForm)
            }
            // TaskList's human text is not a stable complete-snapshot contract.
            "tasklist" -> if (tasks.isEmpty()) partial = true
        }
    }
    return ConversationTasks(tasks.values.toList(), partial)
}
