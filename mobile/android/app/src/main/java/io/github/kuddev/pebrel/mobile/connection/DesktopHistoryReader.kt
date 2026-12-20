package io.github.kuddev.pebrel.mobile.connection

import io.github.kuddev.pebrel.terminal.TerminalFrame
import io.github.kuddev.pebrel.terminal.TerminalViewport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class DesktopHistoryPage(val text: String, val frame: TerminalFrame?)
internal data class DesktopHistoryState(val text: String = "", val frame: TerminalFrame? = null,
                                       val loading: Boolean = true, val failed: Boolean = false, val validated: Boolean = false)

/** Serial reads and cache updates belong to the foreground observation coroutine. */
internal class DesktopHistoryReader(
    private val read: suspend (Long?) -> DesktopHistoryPage,
    private val publish: (DesktopHistoryState) -> Unit,
    initialViewport: TerminalViewport? = null,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val cache = DesktopTerminalHistory()
    private val scheduler = DesktopReadScheduler()
    private var view: TerminalViewport? = initialViewport
    private var forward = false
    private val prefetched = linkedSetOf<Long>()
    private var prefetchAnchor: Long? = initialViewport?.first
    private var failedPrefetch: Pair<Long, Long>? = null
    private var validated = false
    private var failure = false
    private var state = DesktopHistoryState()
    val currentViewport: TerminalViewport? get() = if (cache.initialized && cache.history?.applicationScroll == false)
        cache.normalize(view) else view

    fun viewport(value: TerminalViewport) {
        if (view == value) return
        forward = view?.let { value.first > it.first } ?: false
        if (view?.following != value.following || prefetchAnchor?.let {
                kotlin.math.abs(it - value.first) >= cache.pageRows / 4
            } != false) {
            prefetched.clear()
            prefetchAnchor = value.first
        }
        view = value
        failure = false
        display()
        if (cache.demand(view) != null || nextPrefetch() != null) {
            scheduler.refresh()
        }
    }

    fun request(start: Long?) {
        view = start?.let { TerminalViewport(it, it + 19, false) }
        refresh()
        display()
    }

    fun refresh() { failure = false; failedPrefetch = null; prefetched.clear(); scheduler.refresh() }

    private fun nextPrefetch(): Long? = cache.prefetch(view, forward)?.takeUnless { start ->
        start in prefetched || failedPrefetch?.let { it.first == start && nowMillis() < it.second } == true
    }

    private fun rememberPrefetch(start: Long) {
        prefetched += start
        while (prefetched.size > 16) prefetched.remove(prefetched.first())
    }

    private fun display(text: String = state.text) {
        val next = DesktopHistoryState(text, cache.frame(view) ?: state.frame,
            loading = !failure && !cache.contains(view), failed = failure || failedPrefetch != null, validated = validated)
        if (next != state) { state = next; publish(next) }
    }

    suspend fun run() {
        scheduler.run readNext@{
            if (failure) return@readNext false
            val demand = cache.demand(view)
            val prefetch = if (cache.initialized && demand == null) nextPrefetch() else null
            val start = if (!cache.initialized) view?.takeUnless { it.following }?.first
                else demand ?: prefetch ?: cache.pollStart(view)
            val previous = state
            try {
                val page = read(start)
                currentCoroutineContext().ensureActive()
                validated = true
                prefetch?.let(::rememberPrefetch)
                if (failedPrefetch?.first == start) failedPrefetch = null
                if (page.frame != null) {
                    if (cache.accept(page.frame, view)) { view = null; prefetched.clear(); failedPrefetch = null }
                    if (prefetchAnchor == null) prefetchAnchor = cache.normalize(view).first
                    display(page.text)
                } else {
                    state = DesktopHistoryState(page.text, loading = false, validated = true)
                    if (state != previous) publish(state)
                }
                if (cache.demand(view) != null || nextPrefetch() != null) {
                    scheduler.refresh()
                }
                state != previous
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (prefetch != null) { failedPrefetch = prefetch to (nowMillis() + 1_500); display() }
                else { failure = true; display() }
                false
            }
        }
    }
}
