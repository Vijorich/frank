package app.frank.chat

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.DarkMode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.capture.PhotoAttachment
import app.frank.ui.FrankTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@OptIn(ExperimentalTestApi::class)
class ConfigurationOverrideUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun photo() = PhotoAttachment(
        uri = "content://x",
        dataUrl = "data:image/png;base64,xx",
    )

    @Test
    fun `composer at font scale150 keeps actions reachable`() {
        var sent: String? = null
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.5f)) {
                FrankTheme {
                    ChatComposer(
                        photos = listOf(photo()).toImmutableList(),
                        onSend = { sent = it; true },
                        onAttachGallery = {}, onAttachCamera = {},
                        onRemovePhoto = {},
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Send").assertIsDisplayed()
        rule.onNodeWithContentDescription("Send").performClick()
        assertEquals("", sent)
    }

    @Test
    fun `dark mode override flips theme flag`() {
        var darkMode by mutableStateOf(true)
        var capturedDark by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                DeviceConfigurationOverride(DeviceConfigurationOverride.DarkMode(darkMode)) {
                    capturedDark = isSystemInDarkTheme()
                }
            }
        }
        assertTrue(capturedDark)

        darkMode = false
        rule.waitForIdle()
        assertEquals(false, capturedDark)
    }

    @Test
    fun `composer inside forced small window stays usable`() {
        var cancelled = false
        rule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(
                    DpSize(
                        320.dp,
                        160.dp
                    )
                )
            ) {
                FrankTheme {
                    ChatComposer(
                        photos = persistentListOf(),
                        onSend = { false },
                        onAttachGallery = {}, onAttachCamera = {},
                        onRemovePhoto = {},
                        isRunning = true,
                        onCancel = { cancelled = true },
                    )
                }
            }
        }
        rule.onNodeWithTag("stopButton").assertIsDisplayed()
        rule.onNodeWithTag("stopButton").performClick()
        assertTrue(cancelled)
    }

    @Test
    fun `locale override resolves localized strings`() {
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("ru"))) {
                FrankTheme {
                    androidx.compose.material3.Text(
                        androidx.compose.ui.res.stringResource(app.frank.R.string.action_save)
                    )
                }
            }
        }
        rule.onNodeWithText("Сохранить").assertIsDisplayed()
    }
}
