package io.github.kuddev.pebrel.mobile.session

import io.github.kuddev.pebrel.mobile.connection.*
import org.junit.Assert.*
import org.junit.Test

class BackgroundPolicyTest {
    private val pane = DesktopPane(1, 2, "Pi", "D:/project", "pi", "running", 1)
    private val desktop = DesktopWorkspace("pc", HostProfile("pc", "PC", "localhost", 22, "user"), panes = listOf(pane), status = "ready")

    @Test fun onlyLiveRunningTasksNeedAutomaticDesktopWakeLock() {
        assertTrue(backgroundHasWork(emptyList(), listOf(desktop)))
        for (state in listOf("idle", "finished", "waiting_input", "failed"))
            assertFalse(backgroundHasWork(emptyList(), listOf(desktop.copy(panes = listOf(pane.copy(state = state))))))
        assertFalse(backgroundHasWork(emptyList(), listOf(desktop.copy(status = "disconnected"))))
        assertTrue(backgroundHasWork(emptyList(), listOf(desktop.copy(panes = listOf(pane.copy(state = "finished"), pane)))))
    }
}
