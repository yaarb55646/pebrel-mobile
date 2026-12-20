package io.github.kuddev.pebrel.mobile.connection

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkRecoveryTest {
    @Test fun interruptedHandshakesRetryButEveryTrustFailureWinsOverNetworkCauses() {
        for (cause in listOf(EOFException(), SocketException("reset"))) {
            val error = SSLHandshakeException("transport failed").apply { initCause(cause) }
            assertEquals(DesktopFailureKind.NETWORK, classifyDesktopFailure(error))
        }
        assertEquals(DesktopFailureKind.TIMEOUT, classifyDesktopFailure(
            SSLHandshakeException("timeout").apply { initCause(SocketTimeoutException()) }))
        assertEquals(DesktopFailureKind.NETWORK, classifyDesktopFailure(SSLHandshakeException("Connection closed by peer")))
        assertEquals(DesktopFailureKind.TLS, classifyDesktopFailure(SSLHandshakeException("Received fatal alert: handshake_failure")))
        for (cause in listOf(CertificateException("untrusted", SocketException()),
            PairingCertificateChanged(), SSLPeerUnverifiedException("wrong host"))) {
            assertFalse(DesktopReconnect.retryable(classifyDesktopFailure(
                SSLHandshakeException("Connection closed by peer").apply { initCause(cause) })))
        }
        val privateError = IOException("Bearer private token https://private.invalid/", EOFException("private text"))
        assertEquals("IOException -> EOFException", transportFailureTypes(privateError))
    }

    @Test fun dialingWaitsForReplacementAndCancellationDoesNotDial() = runTest {
        val state = MutableStateFlow(TailnetState(true, "network"))
        var dialed = false
        val dial = launch { awaitTailnetReady(state); dialed = true }
        runCurrent(); advanceTimeBy(750); runCurrent()
        assertFalse(dialed)
        state.value = TailnetState(true, "starting")
        runCurrent(); assertFalse(dialed)
        state.value = TailnetState(true, "running")
        dial.join(); assertTrue(dialed)
        state.value = TailnetState(true, "starting")
        dialed = false
        val cancelled = launch { awaitTailnetReady(state); dialed = true }
        runCurrent(); cancelled.cancelAndJoin()
        state.value = TailnetState(true, "running")
        runCurrent(); assertFalse(dialed)
    }

    @Test fun unavailableNodeHasABoundedWaitAndLoginNeverDials() = runTest {
        val state = MutableStateFlow(TailnetState(true, "starting"))
        val result = async { runCatching { awaitTailnetReady(state, 1000) } }
        advanceTimeBy(1001); runCurrent()
        assertTrue(result.await().exceptionOrNull() is IOException)
        state.value = TailnetState(true, "login", "https://private.invalid")
        assertTrue(runCatching { awaitTailnetReady(state) }.exceptionOrNull() is IOException)
        state.value = TailnetState(false)
        awaitTailnetReady(state)
    }
}
