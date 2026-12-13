package io.github.ilyasyoy.voicedictation

import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import io.github.ilyasyoy.voicedictation.data.HistoryCapacity
import io.github.ilyasyoy.voicedictation.data.TextProcessingSettings
import io.github.ilyasyoy.voicedictation.session.DictationState
import io.github.ilyasyoy.voicedictation.ui.DictationScreen
import io.github.ilyasyoy.voicedictation.ui.theme.VoiceDictationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RecognitionSettingsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun modesKeepSharedSettingsAndShowCloudOnlyOnline() {
        val changes = mutableListOf<Boolean>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                var offline by remember { mutableStateOf(false) }
                VoiceDictationTheme {
                    DictationScreen(DictationState(hasSavedKey = true),
                        {}, {}, {}, {}, {}, {}, {}, {}, {}, {},
                        historyCapacity = HistoryCapacity(),
                        textProcessingSettings = TextProcessingSettings(),
                        onSaveTextProcessing = { true },
                        localOnly = offline,
                        onLocalOnlyChanged = { offline = it; changes += it; true })
                }
            } }
            compose.onNodeWithTag("open_settings").performClick()
            compose.onNodeWithTag("online_mode").assertIsSelected()
            compose.onNodeWithTag("api_key").assertDoesNotExist()
            compose.onNodeWithTag("expand_api_key").performScrollTo().performClick()
            compose.onNodeWithTag("api_key").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("offline_only").performScrollTo().performClick().assertIsSelected()
            listOf("openai_settings", "api_key", "expand_text_processing", "open_billing").forEach {
                compose.onNodeWithTag(it).assertDoesNotExist()
            }
            listOf("offline_model_settings", "floating_setup", "expand_history_limit", "export_logs").forEach {
                compose.onNodeWithTag(it).assertExists()
            }
            compose.onNodeWithTag("offline_only").performScrollTo().performClick()
            compose.onNodeWithTag("online_mode").performClick().assertIsSelected()
            compose.onNodeWithTag("openai_settings").assertExists()
            compose.onNodeWithTag("api_key").assertExists()
            compose.runOnIdle { assertEquals(listOf(true, false), changes) }
        }
    }
}
