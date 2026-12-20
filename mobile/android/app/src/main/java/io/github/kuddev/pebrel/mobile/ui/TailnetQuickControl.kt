package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TailnetQuickControl() {
    val app = LocalContext.current.applicationContext as? PebrelApplication ?: return
    val state by app.tailnet.state.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(when (state.phase) {
        "running" -> R.string.tailnet_short_ready
        "starting" -> R.string.tailnet_short_starting
        "login" -> R.string.tailnet_login_needed
        "error", "network" -> R.string.tailnet_short_error
        else -> R.string.tailnet_short_off
    })
    SuggestionChip(onClick = {
        if (!state.enabled) app.setTailnetEnabled(true)
        expanded = true
    }, modifier = Modifier.widthIn(max = 160.dp), label = {
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    },
        icon = { Box(Modifier.size(7.dp).background(when (state.phase) {
            "running" -> MaterialTheme.colorScheme.tertiary
            "error", "network" -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.outline
        }, CircleShape)) })
    if (expanded) ModalBottomSheet(onDismissRequest = { expanded = false }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), horizontalAlignment = Alignment.Start) {
            TailnetSettings()
        }
    }
}
