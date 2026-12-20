package io.github.kuddev.pebrel.mobile.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.session.AgentAvatars

internal val AgentAvatarShape = RoundedCornerShape(percent = 24)

@Composable
fun AgentAvatar(kind: String?, modifier: Modifier = Modifier) {
    val store = (LocalContext.current.applicationContext as PebrelApplication).agentAvatars
    val images by store.images.collectAsStateWithLifecycle()
    val image = images[kind]
    if (kind in AgentAvatars.kinds) LaunchedEffect(store) { store.load() }
    Box(
        modifier.size(36.dp).clip(AgentAvatarShape)
            .background(MaterialTheme.colorScheme.surfaceVariant).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(remember(image) { image.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            AgentBrand(kind, Modifier.fillMaxSize(.7f))
        }
    }
}
