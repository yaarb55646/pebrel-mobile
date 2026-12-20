package io.github.kuddev.pebrel.mobile.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.session.AgentAvatars
import io.github.kuddev.pebrel.mobile.session.AvatarCrop
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentAvatarSettingsTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    @Test fun choosingAnotherPhotoKeepsTheExistingAvatarWhenCropIsCancelled() {
        val context = ApplicationProvider.getApplicationContext<PebrelApplication>()
        val store = context.agentAvatars
        val oldImage = image("old.png", Color.GREEN)
        val newImage = image("new.png", Color.BLUE)
        runBlocking {
            val old = checkNotNull(store.prepare(oldImage::inputStream))
            assertTrue(store.replace("codex", old, AvatarCrop()))
        }
        val prior = checkNotNull(store.images.value["codex"])
        val pickerOwner = picker(newImage)
        compose.setContent { SettingsWithPicker(pickerOwner) }
        compose.onAllNodesWithText(context.getString(R.string.agent_avatar_choose)).onFirst().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() || store.images.value["codex"] !== prior
        }
        compose.onNode(isDialog()).assertIsDisplayed()
        assertSame(prior, store.images.value["codex"])
        compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertSame(prior, store.images.value["codex"])
        val reloaded = AgentAvatars(File(context.noBackupFilesDir, "agent-avatars"))
        runBlocking { reloaded.load() }
        assertEquals(Color.GREEN, reloaded.images.value["codex"]?.getPixel(0, 0))
    }

    @Test fun draggedCropSurvivesStateRestorationAndSavesOnlyForTheChosenAgent() {
        val context = ApplicationProvider.getApplicationContext<PebrelApplication>()
        val store = context.agentAvatars
        val newImage = temporary.newFile("stripes.png")
        val image = Bitmap.createBitmap(240, 80, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(240 * 80) { if (it % 240 < 160) Color.GREEN else Color.BLUE }
        image.setPixels(pixels, 0, 240, 0, 0, 240, 80)
        newImage.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
        val pickerOwner = picker(newImage)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { SettingsWithPicker(pickerOwner) }

        val codexBefore = store.images.value["codex"]
        val claudeBefore = store.images.value["claude"]
        compose.onAllNodesWithText(context.getString(R.string.agent_avatar_choose))[1].performClick()
        val previewLabel = context.getString(R.string.agent_avatar_crop_preview)
        fun awaitPreview() {
            compose.waitUntil(5_000) {
                compose.onNodeWithContentDescription(previewLabel).let { node ->
                    runCatching { node.fetchSemanticsNode() }.isSuccess
                }
            }
        }
        awaitPreview()
        compose.onNodeWithContentDescription(previewLabel).performTouchInput {
            swipe(Offset(width * .9f, center.y), Offset(width * .1f, center.y))
        }
        restoration.emulateSavedInstanceStateRestore()
        awaitPreview()
        assertSame(claudeBefore, store.images.value["claude"])
        compose.onNodeWithText(context.getString(R.string.save)).performClick()
        compose.waitUntil(5_000) { store.images.value["claude"] !== claudeBefore }
        assertEquals(Color.BLUE, store.images.value["claude"]?.getPixel(128, 128))

        val reloaded = AgentAvatars(File(context.noBackupFilesDir, "agent-avatars"))
        runBlocking { reloaded.load() }
        assertEquals(Color.BLUE, reloaded.images.value["claude"]?.getPixel(128, 128))
        assertSame(codexBefore, store.images.value["codex"])
    }

    private fun picker(image: File) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(image)))
            }
        }
    }

    @Composable
    private fun SettingsWithPicker(owner: ActivityResultRegistryOwner) {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
            MaterialTheme { AgentAvatarSettings() }
        }
    }

    private fun image(name: String, color: Int) = temporary.newFile(name).also { file ->
        val image = Bitmap.createBitmap(96, 80, Bitmap.Config.ARGB_8888)
        image.eraseColor(color)
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
    }
}
