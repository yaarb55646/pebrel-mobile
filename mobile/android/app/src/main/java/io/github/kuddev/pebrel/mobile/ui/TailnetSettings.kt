package io.github.kuddev.pebrel.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R

@Composable internal fun TailnetSettings() {
    val context = LocalContext.current
    val app = context.applicationContext as PebrelApplication
    val owner = app.tailnet
    val state by owner.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.tailnet_title), Modifier.weight(1f))
            Switch(state.enabled, app::setTailnetEnabled)
        }
        HelperText(stringResource(R.string.tailnet_help))
        Text(stringResource(when (state.phase) {
            "running" -> R.string.tailnet_ready
            "login" -> R.string.tailnet_login_needed
            "starting" -> R.string.tailnet_starting
            "network" -> R.string.tailnet_network
            "error" -> R.string.tailnet_error
            else -> R.string.tailnet_stopped
        }))
        val uri = remember(state.loginUrl) { Uri.parse(state.loginUrl) }
        if (state.enabled && uri.scheme == "https" && uri.host == "login.tailscale.com") {
            Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }) {
                Text(stringResource(R.string.tailnet_login))
            }
        }
        if (state.enabled && state.phase == "error") TextButton({ app.setTailnetEnabled(true) }) { Text(stringResource(R.string.retry)) }
    }
}
