package io.github.kuddev.pebrel.mobile.session

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
// Robolectric 4.14.1 supports the native file decoder through SDK 34.
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentAvatarsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun normalizedImagesSurviveReloadAndRestoreOnlyTheSelectedAgent() = runBlocking {
        val folder = temporary.newFolder()
        val avatars = AgentAvatars(folder)
        assertTrue(avatars.importCentered("codex") { image(1200, 750, Color.RED) })
        assertTrue(avatars.importCentered("claude") { image(80, 80, Color.BLUE) })
        assertTrue(avatars.importCentered("pi") { image(80, 80, Color.GREEN) })

        val reloaded = AgentAvatars(folder)
        reloaded.load()
        val codex = checkNotNull(reloaded.images.value["codex"])
        assertEquals(256, codex.width)
        assertEquals(256, codex.height)
        assertEquals(Color.RED, codex.getPixel(0, 0))
        assertEquals(Color.BLUE, reloaded.images.value["claude"]?.getPixel(0, 0))
        assertEquals(Color.GREEN, reloaded.images.value["pi"]?.getPixel(0, 0))
        assertTrue(reloaded.restore("codex"))

        val afterRestore = AgentAvatars(folder)
        afterRestore.load()
        assertEquals(setOf("claude", "pi"), afterRestore.images.value.keys)
    }

    @Test fun cancellationAndInvalidSourcesLeaveOldAvatarAndDiskCopyIntact() = runBlocking {
        val folder = temporary.newFolder()
        val avatars = AgentAvatars(folder)
        assertTrue(avatars.importCentered("pi") { image(80, 80, Color.GREEN) })
        val prior = avatars.images.value["pi"]

        assertFalse(avatars.importCentered("pi") { null })
        assertFalse(avatars.importCentered("pi") { ByteArrayInputStream("invalid image".toByteArray()) })
        assertFalse(avatars.importCentered("../pi") { image(80, 80, Color.RED) })
        assertSame(prior, avatars.images.value["pi"])
        assertEquals(listOf("pi.png"), folder.list()?.toList())

        val reloaded = AgentAvatars(folder)
        reloaded.load()
        assertEquals(Color.GREEN, reloaded.images.value["pi"]?.getPixel(0, 0))
    }

    private suspend fun AgentAvatars.importCentered(kind: String, open: () -> InputStream?): Boolean {
        val prepared = prepare(open) ?: return false
        return replace(kind, prepared, AvatarCrop())
    }

    private fun image(width: Int, height: Int, color: Int): ByteArrayInputStream {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().use { bytes ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            bitmap.recycle()
            ByteArrayInputStream(bytes.toByteArray())
        }
    }
}
