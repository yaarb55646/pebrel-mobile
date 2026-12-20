package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kuddev.pebrel.mobile.session.ReaderBookmark
import io.github.kuddev.pebrel.mobile.session.ReaderBookmarks

internal class ReaderScrollMemory(
    val key: String?, val offset: Int, val restoring: Boolean, val restored: () -> Unit,
)

/** Wait for real timeline rows before restoring; never let an empty layout overwrite the anchor. */
@Composable
internal fun rememberReaderScrollMemory(identity: String, bookmarks: ReaderBookmarks, list: LazyListState,
                                        following: Boolean, ready: Boolean): ReaderScrollMemory {
    var key by rememberSaveable(identity) { mutableStateOf(bookmarks.get(identity)?.message) }
    var offset by rememberSaveable(identity) { mutableIntStateOf(bookmarks.get(identity)?.offset ?: 0) }
    var restoring by remember(identity) { mutableStateOf(!following && key != null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestFollow by rememberUpdatedState(following)
    val latestReady by rememberUpdatedState(ready)
    fun retain() {
        if (!restoring && latestReady && list.layoutInfo.totalItemsCount > 0) {
            val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
            (first?.key as? String)?.let { key = it; offset = list.firstVisibleItemScrollOffset }
        }
        bookmarks.put(identity, ReaderBookmark(key, offset, latestFollow))
    }
    SideEffect { bookmarks.put(identity, ReaderBookmark(key, offset, following)) }
    DisposableEffect(lifecycle, identity, list) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> { retain(); restoring = !latestFollow && key != null }
                Lifecycle.Event.ON_START -> { if (!latestFollow && key != null) restoring = true }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { retain(); lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(list, identity) {
        snapshotFlow { Triple(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, list.isScrollInProgress) }
            .collect { if (!it.third && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) retain() }
    }
    return ReaderScrollMemory(if (restoring && !following) key else null, offset, restoring && !following,
        restored = { restoring = false })
}
