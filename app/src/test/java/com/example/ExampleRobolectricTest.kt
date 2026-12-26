package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches SubStudio`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("SubStudio", context.getString(R.string.app_name))
    }

    @Test
    fun `navigates across studio subtitles and settings tabs`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("studio_pick_media_button").assertIsDisplayed()
        composeRule.onNodeWithTag("studio_server_url_input")
            .performScrollTo()
            .assertIsDisplayed()
            .performTextInput("https://my-whisper.hf.space")

        composeRule.onNodeWithTag("nav_editor_tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("editor_open_studio_button").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_option_amoled").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lazy_list")
            .performScrollToNode(hasTestTag("bake_sync_switch"))
        composeRule.onNodeWithTag("bake_sync_switch").assertIsDisplayed()
    }
}
