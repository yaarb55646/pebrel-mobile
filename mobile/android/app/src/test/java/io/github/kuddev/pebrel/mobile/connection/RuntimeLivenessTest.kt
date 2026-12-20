package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimeLivenessTest {
    @Test fun liveTrafficSkipsRedundantProbesUntilItBecomesSilent() = runTest {
        var active = true
        var calls = 0
        val monitor = launch { monitorRuntimeLiveness({ calls++ }, { fail("unexpected disconnect") }, {}, { !active }) }
        advanceTimeBy(180_001); runCurrent()
        assertEquals(0, calls)
        active = false
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, calls)
        monitor.cancelAndJoin()
    }
    @Test fun silentDesktopTimesOutOnceWithoutWaitingForSocketFailure() = runTest {
        val trace = mutableListOf<String>()
        val errors = mutableListOf<Exception>()
        var probes = 0
        val monitor = launch { monitorRuntimeLiveness({ probes++; awaitCancellation() }, errors::add, trace::add) }
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, probes)
        assertTrue(errors.isEmpty())
        advanceTimeBy(8_000); runCurrent()
        assertTrue(errors.single() is TimeoutCancellationException)
        assertEquals(listOf("probe_start", "probe_timeout"), trace)
        assertTrue(monitor.isCompleted)
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, probes)
    }

    @Test fun responsiveDesktopRemainsConnectedAndCloseCancelsFutureChecks() = runTest {
        var probes = 0
        val errors = mutableListOf<Exception>()
        val monitor = launch { monitorRuntimeLiveness({ probes++ }, errors::add, {}) }
        repeat(3) { advanceTimeBy(60_000); runCurrent() }
        assertEquals(3, probes)
        assertTrue(errors.isEmpty())
        monitor.cancelAndJoin()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(3, probes)
    }

    @Test fun closingDuringAProbeNeverReportsFailureOrReconnects() = runTest {
        val errors = mutableListOf<Exception>()
        var probeCancelled = false
        val monitor = launch {
            monitorRuntimeLiveness({ try { awaitCancellation() } finally { probeCancelled = true } }, errors::add, {})
        }
        advanceTimeBy(60_000); runCurrent()
        monitor.cancelAndJoin()
        advanceTimeBy(60_000); runCurrent()
        assertTrue(probeCancelled)
        assertTrue(errors.isEmpty())
    }
}
