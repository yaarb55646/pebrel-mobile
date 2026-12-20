package io.github.kuddev.pebrel.mobile.session

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keep notifications responsive by default; an explicit idle-power choice is retained. */
class BackgroundPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("background-power", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(preferences.getBoolean("always-awake", true))
    val alwaysAwake = current.asStateFlow()
    var serviceRequested: Boolean
        get() = preferences.getBoolean("service-requested", false)
        set(value) { preferences.edit().putBoolean("service-requested", value).apply() }
    var serviceAllowed: Boolean
        get() = preferences.getBoolean("service-allowed", true)
        set(value) { preferences.edit().putBoolean("service-allowed", value).apply() }
    fun setAlwaysAwake(value: Boolean) {
        preferences.edit().putBoolean("always-awake", value).apply()
        current.value = value
    }
}

internal fun backgroundHasWork(sessions: List<LocalSession>, desktops: List<DesktopWorkspace>): Boolean =
    sessions.any { it.status in setOf("ready", "connecting", "reconnecting", "approval") } ||
        desktops.any { it.status == "ready" && it.panes.any { pane -> pane.state == "running" } }
