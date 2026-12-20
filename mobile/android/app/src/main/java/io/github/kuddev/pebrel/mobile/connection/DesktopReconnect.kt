package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.*

/** Main-thread owner. Only user-opened computers are enrolled by the
 * repository. A live session service keeps retries active while the UI is hidden.
 */
internal class DesktopReconnect(private val scope: CoroutineScope, private val retry: (String) -> Unit) {
    private val jobs = mutableMapOf<String, Job>()
    private val attempts = mutableMapOf<String, Int>()
    private var foreground = false
    private var enabled = false

    fun foreground(value: Boolean, keepAlive: Boolean = false) {
        foreground = value
        enabled = value || keepAlive
        if (!enabled) { jobs.values.forEach(Job::cancel); jobs.clear() }
    }

    fun schedule(id: String, immediate: Boolean = false) {
        if (!enabled) return
        // 网络恢复是新的事实，不能继续等待旧网络累积的退避期限。
        if (immediate) { jobs.remove(id)?.cancel(); attempts.remove(id) }
        else if (jobs[id]?.isActive == true) return
        val attempt = attempts[id] ?: 0
        attempts[id] = (attempt + 1).coerceAtMost(9)
        jobs[id] = scope.launch(Dispatchers.Main.immediate) {
            delay(if (immediate) 1 else (500L shl attempt).coerceAtMost(if (foreground) 15_000 else 120_000))
            jobs.remove(id)
            if (enabled) retry(id)
        }
    }

    fun cancelPending(id: String) { jobs.remove(id)?.cancel() }
    fun forget(id: String) { cancelPending(id); attempts.remove(id) }
    fun clear() { jobs.values.forEach(Job::cancel); jobs.clear(); attempts.clear() }

    companion object {
        fun retryable(failure: DesktopFailureKind?) = failure !in setOf(
            DesktopFailureKind.AUTHENTICATION, DesktopFailureKind.CERTIFICATE_CHANGED,
            DesktopFailureKind.CERTIFICATE_DATE, DesktopFailureKind.TLS, DesktopFailureKind.PROTOCOL,
        )
    }
}
