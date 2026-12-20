package io.github.kuddev.pebrel.mobile.connection

import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace
import org.junit.Assert.*
import org.junit.Test

class ReaderTerminalTargetTest {
    private val pane = DesktopPane(1, 2, "Codex", "D:/work", "task", "running", 1,
        agent = DesktopAgent("codex", "Codex", "session-a"))
    private val desktop = DesktopWorkspace("pc", HostProfile("pc", "PC", "100.64.0.1", user = "user"),
        listOf(pane), "ready", true, connectionGeneration = 3, runtimeProcess = 4)

    @Test fun replacementAndReconnectInvalidateTheOriginalPanel() {
        val target = ReaderTerminalTarget.capture(desktop, pane)!!
        assertTrue(target.matches(desktop))
        assertTrue(target.matches(desktop.copy(panes = listOf(pane.copy(state = "finished", sequence = 2)))))
        assertFalse(target.matches(desktop.copy(connectionGeneration = 5)))
        assertFalse(target.matches(desktop.copy(runtimeProcess = 6)))
        assertFalse(target.matches(desktop.copy(panes = listOf(pane.copy(agent = pane.agent!!.copy(session = "session-b"))))))
        assertFalse(target.matches(desktop.copy(panes = listOf(pane.copy(id = 3)))))
        assertFalse(target.matches(desktop.copy(panes = listOf(pane.copy(agent = null)))))
        assertFalse(target.matches(desktop.copy(status = "disconnected")))
    }

    @Test fun draftAttachmentSurvivesOnlySameSessionReconnect() {
        val target = ReaderTerminalTarget.capture(desktop, pane)!!
        val next = desktop.copy(connectionGeneration = 5)
        assertTrue(target.canAttachFile(next))
        assertFalse(target.canInput(next))
        assertFalse(target.canAttachFile(next.copy(allowInput = false)))
        assertFalse(target.canAttachFile(next.copy(status = "connecting")))
        assertFalse(target.canAttachFile(next.copy(runtimeProcess = 8)))
        assertFalse(target.canAttachFile(next.copy(panes = listOf(pane.copy(agent = pane.agent!!.copy(session = "other"))))))
    }

    @Test fun readOnlyStillReadsButNeverGrantsInput() {
        val target = ReaderTerminalTarget.capture(desktop, pane)!!
        assertTrue(target.matches(desktop.copy(allowInput = false)))
        assertFalse(target.canInput(desktop.copy(allowInput = false)))
        assertTrue(target.canInput(desktop))
        assertNull(ReaderTerminalTarget.capture(desktop, pane.copy(agent = pane.agent!!.copy(session = null))))
    }
}
