package io.github.ilyasyoy.voicedictation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import org.junit.Rule
import org.junit.Test

class DictationStatisticsNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun opensFromMainAndBackReturnsToSettingsEntryPoint() {
        MainActivity.testSkipOnboarding = true
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.onNodeWithTag("open_statistics").assertIsDisplayed().performClick()
                compose.onNodeWithTag("statistics_screen").assertIsDisplayed()
                compose.onNodeWithTag("close_statistics").performClick()
                compose.onNodeWithTag("open_settings").assertIsDisplayed()
                compose.onNodeWithTag("open_statistics").assertIsDisplayed()
            }
        } finally {
            MainActivity.testSkipOnboarding = false
        }
    }
}
