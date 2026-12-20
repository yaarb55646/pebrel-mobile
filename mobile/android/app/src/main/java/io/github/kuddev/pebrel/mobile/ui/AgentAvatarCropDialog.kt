package io.github.kuddev.pebrel.mobile.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.session.AvatarCrop
import kotlin.math.roundToInt

private val avatarCropSaver = listSaver(
    save = { crop: AvatarCrop -> listOf(crop.centerX, crop.centerY, crop.zoom) },
    restore = { AvatarCrop(it[0], it[1], it[2]) },
)

@Composable
internal fun AgentAvatarCropDialog(
    kind: String,
    preview: Bitmap?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (AvatarCrop) -> Unit,
) {
    var crop by rememberSaveable(stateSaver = avatarCropSaver) { mutableStateOf(AvatarCrop()) }
    val original = remember { AvatarCrop() }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.agent_avatar_crop_title, agentLabel(kind))) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (preview != null) {
                    Text(stringResource(R.string.agent_avatar_crop_instructions), Modifier.fillMaxWidth())
                    val image = remember(preview) { preview.asImageBitmap() }
                    val label = stringResource(R.string.agent_avatar_crop_preview)
                    Canvas(
                        Modifier.widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f)
                            .clip(AgentAvatarShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, AgentAvatarShape)
                            .semantics { contentDescription = label }
                            .pointerInput(image, saving) {
                                if (saving) return@pointerInput
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    val edge = size.width.toFloat()
                                    crop = crop.transform(
                                        image.width, image.height,
                                        centroid.x / edge, centroid.y / edge, pan.x / edge, pan.y / edge, zoom,
                                    )
                                }
                            },
                    ) {
                        val area = crop.sourceRect(image.width, image.height)
                        drawImage(
                            image, srcOffset = IntOffset(area.left, area.top),
                            srcSize = IntSize(area.width(), area.height()),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        )
                    }
                    TextButton(enabled = !saving && crop != original, onClick = { crop = original }) {
                        Text(stringResource(R.string.agent_avatar_crop_reset))
                    }
                }
                if (preview == null || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = preview != null && !saving, onClick = { onConfirm(crop) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
