package io.github.kuddev.pebrel.mobile.session

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BackgroundPreferencesTest {
    @Test fun reliableNotificationsAreDefaultButExplicitPowerChoiceSurvivesReload() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("background-power", Context.MODE_PRIVATE).edit().clear().commit()
        val settings = BackgroundPreferences(context)
        assertTrue("Idle desktop connections must stay awake by default", settings.alwaysAwake.value)
        settings.setAlwaysAwake(false)
        assertFalse(BackgroundPreferences(context).alwaysAwake.value)
        settings.setAlwaysAwake(true)
        assertTrue(BackgroundPreferences(context).alwaysAwake.value)
    }
}
