package io.github.ilyasyoy.voicedictation

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import io.github.ilyasyoy.voicedictation.data.DictationPace
import io.github.ilyasyoy.voicedictation.data.DictationStatistics
import io.github.ilyasyoy.voicedictation.data.RecognitionTimingSource
import io.github.ilyasyoy.voicedictation.data.StageTime
import io.github.ilyasyoy.voicedictation.ui.DictationStatisticsScreen
import io.github.ilyasyoy.voicedictation.ui.theme.VoiceDictationTheme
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

    @Test fun paceIsShownOnlyWithAudioDuration() {
        val stats = mutableStateOf(DictationStatistics(1, 1, 2, 2, 2, 2, emptyMap(), 1, 2, null, null))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { VoiceDictationTheme { DictationStatisticsScreen(stats.value) {} } }
            }
            compose.onNodeWithTag("statistics_pace_original").assertDoesNotExist()
            compose.onNodeWithTag("statistics_pace_final").assertDoesNotExist()
            compose.runOnIdle { stats.value = stats.value.copy(pace = DictationPace(120, 110)) }
            compose.onNodeWithTag("statistics_pace_original").assertIsDisplayed()
            compose.onNodeWithTag("statistics_pace_final").assertIsDisplayed()
        }
    }

    @Test fun eachStageShowsTimingOnlyOnceItHasAMeasurement() {
        val stats = mutableStateOf(DictationStatistics(1, 1, 2, 2, 2, 2, emptyMap(), 1, 2, null, "gpt-6-luna"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var meanLabel = ""
            scenario.onActivity { activity ->
                meanLabel = activity.getString(R.string.stats_mean_time)
                activity.setContent { VoiceDictationTheme { DictationStatisticsScreen(stats.value) {} } }
            }
            compose.onAllNodesWithText(meanLabel).assertCountEquals(0)
            compose.runOnIdle {
                stats.value = stats.value.copy(recognitionTime = mapOf(RecognitionTimingSource.OPEN_AI to StageTime(1, 1000.0, null)))
            }
            compose.onAllNodesWithText(meanLabel).assertCountEquals(1)
            compose.runOnIdle { stats.value = stats.value.copy(editingTime = StageTime(1, 500.0, null)) }
            compose.onAllNodesWithText(meanLabel).assertCountEquals(2)
        }
    }
}
