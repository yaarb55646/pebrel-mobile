package io.github.kuddev.pebrel.mobile.session

import android.content.Context
import org.json.JSONArray

/** Paths are host-scoped user data, not global shell history. */
class AgentDirectories(context: Context) {
    private val prefs = context.getSharedPreferences("agent-directories", Context.MODE_PRIVATE)
    private fun load(host: String, kind: String): List<String> = runCatching {
        val rows = JSONArray(prefs.getString("$host:$kind", "[]"))
        (0 until rows.length()).map { rows.getString(it) }.filter(String::isNotBlank).distinct().take(20)
    }.getOrDefault(emptyList())
    fun recent(host: String) = load(host, "recent")
    fun favorites(host: String) = load(host, "favorites")
    fun used(host: String, path: String) = save(host, "recent", listOf(path) + recent(host))
    fun favorite(host: String, path: String) {
        val current = favorites(host)
        save(host, "favorites", if (path in current) current - path else listOf(path) + current)
    }
    private fun save(host: String, kind: String, rows: List<String>) {
        prefs.edit().putString("$host:$kind", JSONArray(rows.distinct().take(20)).toString()).apply()
    }
}
