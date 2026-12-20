package io.github.kuddev.pebrel.mobile.connection

import io.github.kuddev.pebrel.mobile.session.DesktopWorkspace

/** A reader's terminal controls belong to one observed live Agent, not just a pane number. */
data class ReaderTerminalTarget(val desktop: String, val generation: Long, val process: Long?,
                                val window: Long, val pane: Long, val kind: String, val session: String) {
    fun matches(current: DesktopWorkspace?): Boolean = current != null && current.id == desktop &&
        current.status == "ready" && current.connectionGeneration == generation && current.runtimeProcess == process &&
        current.panes.any { it.window == window && it.id == pane && it.agent?.kind == kind && it.agent.session == session }

    fun canInput(current: DesktopWorkspace?): Boolean = matches(current) && current?.allowInput == true

    /** Only local draft attachment can cross a transport reconnect. No terminal input is replayed. */
    internal fun canAttachFile(current: DesktopWorkspace?): Boolean =
        process != null && current != null && copy(generation = current.connectionGeneration).canInput(current)

    companion object {
        fun capture(desktop: DesktopWorkspace, pane: DesktopPane): ReaderTerminalTarget? {
            val agent = pane.agent ?: return null
            val session = agent.session?.takeIf(String::isNotBlank) ?: return null
            return ReaderTerminalTarget(desktop.id, desktop.connectionGeneration, desktop.runtimeProcess,
                pane.window, pane.id, agent.kind, session)
        }
    }
}
