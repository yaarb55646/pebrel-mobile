package io.github.kuddev.pebrel.mobile.connection

import io.github.kuddev.pebrel.terminal.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopTerminalHistoryTest {
    private fun page(first: Long, count: Int = 200, end: Long = 1000, columns: Int = 4,
                     oldest: Long = 0, alternate: Boolean = false, replacement: String? = null): TerminalFrame =
        TerminalFrame(Array(count) { index ->
            TerminalRow(replacement ?: "row${first + index}", IntArray(columns * 6))
        }, intArrayOf(columns, count, 0, count - 1, if (first + count == end) 1 else 0, -1, -2, 2, -3, -4),
            BooleanArray(count), TerminalHistory(first, oldest, end, end - 20, 20, alternate))

    @Test fun adjacentPagesRenderTogetherAndScrollingBackReusesCachedRows() {
        val cache = DesktopTerminalHistory()
        val viewport = TerminalViewport(980, 999, true)
        cache.accept(page(800), viewport)
        cache.accept(page(600), viewport)
        cache.accept(page(400), viewport)
        val frame = cache.frame(TerminalViewport(610, 629, false))!!
        assertEquals(400L, frame.history!!.first)
        assertEquals(600, frame.rows.size)
        assertEquals("row610", frame.rows[210]!!.text)
        assertEquals("row999", frame.rows.last()!!.text)
        assertTrue(cache.contains(TerminalViewport(610, 629, false)))
    }

    @Test fun missingPagesNeverJoinUnrelatedRowsOrReplaceTheVisibleWindow() {
        val cache = DesktopTerminalHistory()
        val viewport = TerminalViewport(850, 869, false)
        cache.accept(page(800), viewport)
        cache.accept(page(200), viewport)
        val frame = cache.frame(viewport)!!
        assertEquals(800L, frame.history!!.first)
        assertEquals(200, frame.rows.size)
        assertFalse(cache.contains(TerminalViewport(600, 619, false)))
    }

    @Test fun cacheBudgetEvictsDistantRowsAndKeepsTheReadingAnchor() {
        val cache = DesktopTerminalHistory(maxRows = 450, maxBytes = 100_000)
        val viewport = TerminalViewport(410, 429, false)
        cache.accept(page(400), viewport)
        cache.accept(page(200), viewport)
        cache.accept(page(600), viewport)
        cache.accept(page(800), viewport)
        val frame = cache.frame(viewport)!!
        assertTrue(cache.rowCount <= 450)
        assertTrue(cache.byteCount <= 100_000)
        assertTrue(cache.contains(viewport))
        assertEquals("row410", frame.rows[(410 - frame.history!!.first).toInt()]!!.text)
    }

    @Test fun byteBudgetAlsoBoundsWideRows() {
        val cache = DesktopTerminalHistory(maxRows = 800, maxBytes = 240_000)
        val viewport = TerminalViewport(980, 999, true)
        cache.accept(page(900, 100, columns = 400), viewport)
        cache.accept(page(800, 100, columns = 400), viewport)
        assertTrue(cache.rowCount < 100)
        assertTrue(cache.byteCount <= 240_000)
        assertTrue(cache.contains(viewport))
    }

    @Test fun alternateScreenResizeAndRewoundHistoryInvalidateOldRows() {
        val cache = DesktopTerminalHistory()
        cache.accept(page(800), null)
        val alternate = page(980, 20, alternate = true)
        cache.accept(alternate, null)
        assertSame(alternate, cache.frame(null))
        assertEquals(0, cache.rowCount)
        cache.accept(page(800, columns = 8), null)
        assertEquals(8, cache.frame(null)!!.columns)
        cache.accept(page(0, 100, end = 100, columns = 8), null)
        assertEquals(0L, cache.frame(null)!!.history!!.first)
        assertEquals(100, cache.rowCount)
        assertEquals("row99", cache.frame(null)!!.rows.last()!!.text)
    }

    @Test fun changedHistoricalRowsInvalidateCachedPagesInsteadOfInventingContinuity() {
        val cache = DesktopTerminalHistory()
        cache.accept(page(800), null)
        cache.accept(page(600), null)
        cache.accept(page(800, replacement = "cleared"), null)
        assertEquals(800L, cache.frame(null)!!.history!!.first)
        assertEquals(200, cache.rowCount)
    }

    @Test fun prefetchStopsAfterNearbyPagesAreAvailable() = runTest {
        val requests = mutableListOf<Long?>()
        val frames = mutableListOf<TerminalFrame>()
        val reader = DesktopHistoryReader(read = { start ->
            requests += start
            DesktopHistoryPage("tail", page(start ?: 800))
        }, publish = { state -> state.frame?.let(frames::add) })
        val job = launch { reader.run() }
        runCurrent()
        assertEquals(null, requests.first())
        assertTrue(requests.any { it != null && it < 800 })
        val prefetched = requests.count { it != null }
        advanceTimeBy(1500); runCurrent()
        assertEquals("idle polling must not download the entire history", prefetched, requests.count { it != null })
        reader.viewport(TerminalViewport(790, 809, false))
        assertEquals("cached neighboring rows are available before network completion", "row790",
            frames.last().let { it.rows[(790 - it.history!!.first).toInt()]!!.text })
        job.cancelAndJoin()
    }

    @Test fun latePrefetchCannotPullTheUserAwayFromANewerDemand() = runTest {
        val gate = CompletableDeferred<Unit>()
        val requests = mutableListOf<Long?>()
        val states = mutableListOf<DesktopHistoryState>()
        val reader = DesktopHistoryReader(read = { start ->
            requests += start
            if (start != null && requests.size == 2) gate.await()
            DesktopHistoryPage("tail", page(start ?: 800))
        }, publish = states::add)
        val job = launch { reader.run() }; runCurrent()
        reader.viewport(TerminalViewport(210, 229, false)); runCurrent()
        gate.complete(Unit); runCurrent()
        val frame = states.last().frame!!
        assertEquals("row210", frame.rows[(210 - frame.history!!.first).toInt()]!!.text)
        assertFalse(states.last().loading)
        job.cancelAndJoin()
    }

    @Test fun failedHistoryReadKeepsTheVisibleFrameAndRetryRecovers() = runTest {
        var failing = false
        val states = mutableListOf<DesktopHistoryState>()
        val reader = DesktopHistoryReader(read = { start ->
            if (failing && start != null && start < 400) throw java.io.IOException("offline")
            DesktopHistoryPage("tail", page(start ?: 800))
        }, publish = states::add)
        val job = launch { reader.run() }; runCurrent()
        failing = true
        val previous = states.last().frame
        reader.viewport(TerminalViewport(210, 229, false)); runCurrent()
        assertSame(previous, states.last().frame)
        assertTrue(states.last().failed)
        failing = false; reader.refresh(); runCurrent()
        assertFalse(states.last().failed)
        assertEquals("row210", states.last().frame!!.let { it.rows[(210 - it.history!!.first).toInt()]!!.text })
        job.cancelAndJoin()
    }

    @Test fun cancelledReaderCannotPublishALateResponse() = runTest {
        val gate = CompletableDeferred<Unit>()
        val states = mutableListOf<DesktopHistoryState>()
        val reader = DesktopHistoryReader(read = {
            withContext(NonCancellable) { gate.await() }
            DesktopHistoryPage("old", page(800))
        }, publish = states::add)
        val job = launch { reader.run() }; runCurrent()
        val before = states.size
        job.cancel(); gate.complete(Unit); runCurrent()
        assertEquals(before, states.size)
    }

    @Test fun cachedViewportChangesDoNotStartAReadForEveryTouch() = runTest {
        val requests = mutableListOf<Long?>()
        val reader = DesktopHistoryReader(read = { start ->
            requests += start
            DesktopHistoryPage("tail", page(start ?: 800))
        }, publish = {})
        val job = launch { reader.run() }; runCurrent()
        val before = requests.size
        for (first in 930L..939L) {
            reader.viewport(TerminalViewport(first, first + 19, false))
            runCurrent()
        }
        assertEquals("local touch frames must not trigger network round trips", before, requests.size)
        job.cancelAndJoin()
    }

    @Test fun failedPrefetchCanBeRetriedWithoutLosingTheCurrentView() = runTest {
        var offline = true
        val states = mutableListOf<DesktopHistoryState>()
        val reader = DesktopHistoryReader(read = { start ->
            if (start != null && offline) throw java.io.IOException("prefetch failed")
            DesktopHistoryPage("tail", page(start ?: 800))
        }, publish = states::add)
        val job = launch { reader.run() }; runCurrent()
        assertTrue("a failed prefetch must offer a recovery path", states.last().failed)
        assertEquals(800L, states.last().frame!!.history!!.first)
        offline = false; reader.refresh(); runCurrent()
        assertFalse(states.last().failed)
        assertTrue(states.last().frame!!.history!!.first < 800)
        job.cancelAndJoin()
    }

    @Test fun partialLivePageDoesNotHideACursorOutsideThatPage() {
        val cache = DesktopTerminalHistory()
        fun livePage(first: Long, caret: Boolean): TerminalFrame {
            val raw = page(first, 100, columns = 400)
            val meta = raw.meta.copyOf().apply { this[3] = 50; this[4] = if (caret) 1 else 0 }
            return TerminalFrame(raw.rows, meta, raw.wrapped, raw.history!!.copy(liveStart = 900, liveRows = 100))
        }
        cache.accept(livePage(900, true), null)
        cache.accept(livePage(816, false), null)
        val frame = cache.frame(null)!!
        assertTrue("an older partial page does not know whether the live cursor is hidden", frame.cursorVisible)
        assertEquals(950L, frame.history!!.first + frame.cursorY)
        cache.accept(livePage(900, false), null)
        assertFalse("a page containing the cursor can report it hidden", cache.frame(null)!!.cursorVisible)
    }

    @Test fun resumedReaderRequestsItsSavedViewportBeforeTheTail() = runTest {
        val requests = mutableListOf<Long?>()
        val states = mutableListOf<DesktopHistoryState>()
        val reader = DesktopHistoryReader(read = { start ->
            requests += start
            DesktopHistoryPage("tail", page(start ?: 800))
        }, publish = states::add, initialViewport = TerminalViewport(210, 229, false))
        val job = launch { reader.run() }; runCurrent()
        assertEquals(210L, requests.first())
        assertTrue(states.filter { it.frame != null }.all { state ->
            val frame = state.frame!!
            210 >= frame.history!!.first && 229 < frame.history!!.first + frame.rows.size
        })
        job.cancelAndJoin()
    }

    @Test fun gradualDraggingPastFullCacheContinuesFetchingEarlierPages() = runTest {
        var frame: TerminalFrame? = null
        val reader = DesktopHistoryReader(read = { start ->
            DesktopHistoryPage("tail", page((start ?: 9800).coerceIn(0, 9800), end = 10_000))
        }, publish = { frame = it.frame ?: frame })
        val job = launch { reader.run() }; runCurrent()
        var first = 9980L
        repeat(1000) {
            first = maxOf(first - 1, frame!!.history!!.first)
            reader.viewport(TerminalViewport(first, first + 19, false))
            runCurrent()
        }
        assertTrue("a previously evicted prefetch must not trap the gesture at a cache boundary", first < 9100)
        assertEquals("row$first", frame!!.rows[(first - frame!!.history!!.first).toInt()]!!.text)
        job.cancelAndJoin()
    }
}
