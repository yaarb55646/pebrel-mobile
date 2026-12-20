package io.github.kuddev.pebrel.mobile.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.ReaderHint
import io.github.kuddev.pebrel.mobile.connection.ReaderStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReaderObservationLineTest {
    @get:Rule val compose = createComposeRule()

    @Test fun contextGaugeShowsUsageOnlyOnTapAndDistinguishesUnknown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val used = context.getString(R.string.reader_context_used, "28")
        val unknown = context.getString(R.string.reader_context_unknown)
        val percent = mutableStateOf<Double?>(28.0)
        compose.setContent { MaterialTheme { ContextGauge(percent.value) } }
        compose.onAllNodesWithText(used).assertCountEquals(0)
        compose.onNodeWithTag("reader-context").performClick()
        compose.onNodeWithText(used).assertIsDisplayed()
        compose.runOnIdle { percent.value = null }
        compose.onNodeWithText(unknown).assertIsDisplayed()
        compose.onAllNodesWithText(used).assertCountEquals(0)
    }

    @Test fun shortDetailsStayHiddenUntilOpenedAndResetWhenTheHintDisappears() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val details = "Reconnecting... 1/5"
        val hint = ReaderHint(details, retrying = true)
        val observed = mutableStateOf(ReaderStatus(hint = hint))
        compose.setContent {
            MaterialTheme { ReaderObservationLine(observed.value, onTerminal = {}) }
        }
        val toggle = context.getString(R.string.reader_terminal_retry)
        compose.onAllNodesWithText(details).assertCountEquals(0)
        compose.onNodeWithText(toggle).performClick()
        compose.onNodeWithText(details).assertIsDisplayed()
        compose.runOnIdle { observed.value = ReaderStatus(hint = hint.copy(), contextUsedPercent = 21.0) }
        compose.onNodeWithText(details).assertIsDisplayed()
        compose.runOnIdle { observed.value = ReaderStatus() }
        compose.onAllNodesWithText(details).assertCountEquals(0)
        compose.runOnIdle { observed.value = ReaderStatus(hint = hint) }
        compose.onAllNodesWithText(details).assertCountEquals(0)
    }
}
