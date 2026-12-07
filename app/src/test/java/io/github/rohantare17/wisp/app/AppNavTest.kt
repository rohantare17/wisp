package io.github.rohantare17.wisp.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.rohantare17.wisp.app.navigation.AppNav
import io.github.rohantare17.wisp.app.ui.go.GoContent
import io.github.rohantare17.wisp.app.ui.go.GoUiState
import io.github.rohantare17.wisp.app.ui.theme.WispTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The new app's navigation, tested without an emulator (Compose UI test on Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppNavTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun tabs_settings_and_back() {
        rule.setContent { WispTheme { AppNav(goScreen = { GoContent(GoUiState(), NoGoActions) }) } }
        // Opens on Go.
        rule.onNodeWithTag("screen_Go").assertIsDisplayed()
        rule.onNodeWithTag("tab_CHARGERS").performClick()
        rule.onNodeWithTag("screen_My chargers").assertIsDisplayed()
        rule.onNodeWithTag("tab_CHAT").performClick()
        rule.onNodeWithTag("screen_Ask").assertIsDisplayed()
        // Settings opens on top, Back returns to where you were.
        rule.onNodeWithTag("settings").performClick()
        rule.onNodeWithTag("screen_Settings").assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("screen_Ask").assertIsDisplayed()
        // Back from another tab goes to Go, the start screen.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("screen_Go").assertIsDisplayed()
    }
}
