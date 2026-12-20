package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout

/** Checks the desktop application, not just a responding relay/WebSocket server.
 * The connection owns this loop. It cannot run while Android suspends our process.
 */
internal suspend fun monitorRuntimeLiveness(
    probe: suspend () -> Unit,
    failed: (Exception) -> Unit,
    trace: (String) -> Unit,
    needsProbe: () -> Boolean = { true },
) {
    while (currentCoroutineContext().isActive) {
        delay(60_000)
        if (!needsProbe()) continue
        trace("probe_start")
        try {
            withTimeout(8_000) { probe() }
            trace("probe_ok")
        } catch (timeout: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            trace("probe_timeout")
            failed(timeout)
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            trace("probe_failed")
            failed(error)
            return
        }
    }
}
