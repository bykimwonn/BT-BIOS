package com.btsoftware.bios

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.btsoftware.bios.ui.Screen
import org.junit.Rule
import org.junit.Test

/** Smoke-test every reachable UI route on an Android device/emulator. */
class BtBiosUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun allThirteenScreensAreReachable() {
        Screen.entries.forEach { screen ->
            composeRule.onNodeWithTag("nav_row").performClick()
            composeRule.onNodeWithTag("nav_${screen.route}").performClick()
            composeRule.onNodeWithTag("screen_${screen.route}").assertIsDisplayed()
        }
    }
}
