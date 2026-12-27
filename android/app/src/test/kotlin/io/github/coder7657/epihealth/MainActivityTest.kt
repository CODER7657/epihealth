package io.github.coder7657.epihealth

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The real start of the app, with no server and no permission. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `starts, asks for nothing by itself, and survives a rotation`() {
        compose.onNodeWithContentDescription("Is it safe outside?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Use my location").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Is it safe outside?", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "night")
    fun `starts in dark mode`() {
        compose.onNodeWithContentDescription("Is it safe outside?", substring = true).assertIsDisplayed()
    }
}
