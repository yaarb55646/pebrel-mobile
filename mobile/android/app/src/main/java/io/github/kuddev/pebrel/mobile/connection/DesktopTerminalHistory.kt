package io.github.kuddev.pebrel.mobile.connection

import io.github.kuddev.pebrel.terminal.*
import java.util.TreeMap

/** One foreground observer owns this cache. No terminal input or transport lives here. */
internal class DesktopTerminalHistory(
    private val maxRows: Int = 800,
    private val maxBytes: Long = 4L * 1024 * 1024,
) {
    private data class Row(val value: TerminalRow?, val wrapped: Boolean) {
        val bytes = 64L + (value?.cells?.size ?: 0) * 4L + (value?.text?.length ?: 0) * 2L
        fun matches(other: Row) = wrapped == other.wrapped && (value === other.value ||
            value?.text == other.value?.text && value?.cells.contentEquals(other.value?.cells))
    }
    private val rows = TreeMap<Long, Row>()
    private var source: TerminalFrame? = null
    private var cursor: Pair<Long, Int>? = null
    private var rendered: TerminalFrame? = null
    private var renderedRange: LongRange? = null
    var byteCount = 0L
        private set
    val rowCount get() = rows.size
    val history get() = source?.history
    val pageRows get() = minOf(200, 40_000 / (source?.columns ?: 200))
    val initialized get() = source != null

    /** Returns true when the old coordinate space is no longer valid. */
    fun accept(frame: TerminalFrame, viewport: TerminalViewport?): Boolean {
        val previous = source
        val old = previous?.history
        val next = frame.history
        var reset = previous != null && (previous.columns != frame.columns ||
            old?.applicationScroll != next?.applicationScroll ||
            old != null && next != null && (next.end < old.end || next.oldest < old.oldest ||
                next.liveStart < old.liveStart || next.liveRows != old.liveRows))
        if (!reset && old != null && next != null && !next.applicationScroll) {
            reset = frame.rows.indices.any { index ->
                val key = next.first + index
                key < minOf(old.liveStart, next.liveStart) && rows[key]?.let {
                    !it.matches(Row(frame.rows[index], frame.wrapped?.getOrNull(index) == true))
                } == true
            }
        }
        if (reset || next == null || next.applicationScroll) clear()
        source = frame
        if (next == null || next.applicationScroll) return reset
        var changed = reset || old != next || !frame.meta.contentEquals(previous?.meta)
        if (frame.cursorVisible) cursor = next.first + frame.cursorY to frame.cursorX
        else if (cursor?.first?.let { it >= next.first && it < next.first + frame.rows.size } == true ||
            next.first <= next.liveStart && next.first + frame.rows.size >= next.end) cursor = null
        while (rows.isNotEmpty() && rows.firstKey() < next.oldest) remove(rows.firstKey()).also { changed = true }
        while (rows.isNotEmpty() && rows.lastKey() >= next.end) remove(rows.lastKey()).also { changed = true }
        frame.rows.forEachIndexed { index, value ->
            val key = next.first + index
            val row = Row(value, frame.wrapped?.getOrNull(index) == true)
            if (rows[key]?.matches(row) != true) {
                rows.put(key, row)?.let { byteCount -= it.bytes }
                byteCount += row.bytes
                changed = true
            }
        }
        val visible = normalize(viewport)
        while (rows.isNotEmpty() && (rows.size > maxRows || byteCount > maxBytes)) {
            val first = rows.firstKey()
            val last = rows.lastKey()
            val before = (visible.first - first).coerceAtLeast(0)
            val after = (last - visible.last).coerceAtLeast(0)
            remove(if (before >= after) first else last)
            changed = true
        }
        if (changed) rendered = null
        return reset
    }

    fun normalize(viewport: TerminalViewport?): TerminalViewport {
        val h = history ?: return TerminalViewport(0, 0, true)
        val last = (h.end - 1).coerceAtLeast(h.oldest)
        if (viewport == null || viewport.following) {
            val size = viewport?.let { (it.last - it.first + 1).coerceIn(1, 200) } ?: h.liveRows.toLong()
            return TerminalViewport((h.end - size).coerceAtLeast(h.oldest), last, true)
        }
        val first = viewport.first.coerceIn(h.oldest, last)
        return TerminalViewport(first, viewport.last.coerceIn(first, last), false)
    }

    fun contains(viewport: TerminalViewport?): Boolean {
        if (history?.applicationScroll != false) return initialized
        val view = normalize(viewport)
        return (view.first..view.last).all(rows::containsKey)
    }

    fun demand(viewport: TerminalViewport?): Long? {
        if (history?.applicationScroll != false) return null
        val view = normalize(viewport)
        val missing = (view.first..view.last).firstOrNull { !rows.containsKey(it) } ?: return null
        return pageStart(missing - pageRows / 4)
    }

    fun prefetch(viewport: TerminalViewport?, forward: Boolean): Long? {
        val h = history?.takeUnless { it.applicationScroll } ?: return null
        val view = normalize(viewport)
        val range = continuous(view.first) ?: return null
        val before = if (range.first > maxOf(h.oldest, view.first - pageRows * 2))
            pageStart(range.first - pageRows + 16) else null
        val after = if (range.last < minOf(h.end - 1, view.last + pageRows))
            pageStart(range.last - 15) else null
        return if (forward) after ?: before else before ?: after
    }

    fun pollStart(viewport: TerminalViewport?): Long? =
        if (viewport == null || viewport.following || history?.applicationScroll != false) null
        else pageStart(normalize(viewport).first)

    private fun pageStart(start: Long): Long {
        val h = checkNotNull(history)
        return start.coerceIn(h.oldest, (h.end - pageRows).coerceAtLeast(h.oldest))
    }

    fun frame(viewport: TerminalViewport?): TerminalFrame? {
        val source = source ?: return null
        val h = source.history ?: return source
        if (h.applicationScroll) return source
        val view = normalize(viewport)
        val range = continuous(if (view.following) view.last else view.first) ?: return null
        rendered?.takeIf { renderedRange == range }?.let { return it }
        val count = (range.last - range.first + 1).toInt()
        val meta = source.meta.copyOf()
        meta[1] = count
        val caret = cursor?.takeIf { it.first in range }
        meta[2] = caret?.second ?: 0
        meta[3] = caret?.let { (it.first - range.first).toInt() } ?: 0
        meta[4] = if (caret != null) 1 else 0
        return TerminalFrame(Array(count) { rows[range.first + it]!!.value }, meta,
            BooleanArray(count) { rows[range.first + it]!!.wrapped }, h.copy(first = range.first)).also {
            rendered = it
            renderedRange = range
        }
    }

    private fun continuous(anchor: Long): LongRange? {
        if (!rows.containsKey(anchor)) return null
        var first = anchor
        var last = anchor
        while (rows.containsKey(first - 1)) first--
        while (rows.containsKey(last + 1)) last++
        return first..last
    }

    private fun remove(key: Long) { rows.remove(key)?.let { byteCount -= it.bytes } }
    private fun clear() { rows.clear(); byteCount = 0; cursor = null; rendered = null; renderedRange = null }
}
