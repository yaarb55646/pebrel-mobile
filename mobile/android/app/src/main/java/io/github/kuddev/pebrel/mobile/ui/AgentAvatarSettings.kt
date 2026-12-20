package io.github.kuddev.pebrel.mobile.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.session.AgentAvatars
import kotlinx.coroutines.launch

@Composable
internal fun AgentAvatarSettings() {
    val context = LocalContext.current
    val store = (context.applicationContext as PebrelApplication).agentAvatars
    val images by store.images.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pickingKind by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var busyKind by remember { mutableStateOf<String?>(null) }
    var failedKind by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) pickingKind = null
        else if (pickingKind != null) pendingUri = uri
    }
    SettingsGroup(stringResource(R.string.agent_avatars)) {
        AgentAvatars.kinds.forEachIndexed { index, kind ->
            if (index > 0) SettingDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AgentAvatar(kind, Modifier.size(48.dp))
                    Text(agentLabel(kind), style = MaterialTheme.typography.titleMedium)
                }
                TextButton(enabled = pickingKind == null && busyKind == null, onClick = {
                    failedKind = null
                    pickingKind = kind
                    try {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (_: android.content.ActivityNotFoundException) {
                        pickingKind = null
                        failedKind = kind
                    }
                }) { Text(stringResource(R.string.agent_avatar_choose)) }
                if (kind in images) TextButton(enabled = pickingKind == null && busyKind == null, onClick = {
                    busyKind = kind
                    failedKind = null
                    scope.launch {
                        try {
                            if (!store.restore(kind)) failedKind = kind
                        } finally {
                            busyKind = null
                        }
                    }
                }) { Text(stringResource(R.string.agent_avatar_restore)) }
                if (busyKind == kind) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failedKind == kind) Text(stringResource(R.string.agent_avatar_error),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val kind = pickingKind
    val uri = pendingUri
    if (kind != null && uri != null) key(kind, uri) {
        var preview by remember { mutableStateOf<Bitmap?>(null) }
        fun closeCrop() {
            pendingUri = null
            pickingKind = null
        }
        LaunchedEffect(store, uri) {
            preview = store.prepare { context.contentResolver.openInputStream(uri) }
            if (preview == null) {
                failedKind = kind
                closeCrop()
            }
        }
        AgentAvatarCropDialog(kind, preview, saving = busyKind == kind, onDismiss = ::closeCrop) { crop ->
            val image = preview ?: return@AgentAvatarCropDialog
            if (busyKind != null) return@AgentAvatarCropDialog
            busyKind = kind
            scope.launch {
                try {
                    if (!store.replace(kind, image, crop)) failedKind = kind
                    closeCrop()
                } finally {
                    busyKind = null
                }
            }
        }
    }
}
