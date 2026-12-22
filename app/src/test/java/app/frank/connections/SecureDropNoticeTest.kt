package app.frank.connections

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.frank.R
import app.frank.SecureDropNotice
import app.frank.SettingsDataStore
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecureDropNoticeTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun reset() {
        SecureKvDrops.resetForTest()
        SecureDropNoticePrefs.resetForTest()
        runBlocking {
            SettingsDataStore.of(ctx, SecureDropNoticePrefs.FILE_NAME)
                .editNow { it.remove(SecureDropNoticePrefs.keyShown) }
        }
    }

    private fun setNoticeContent() {
        rule.setContent {
            val dropped by SecureKvDrops.dropped.collectAsStateWithLifecycle()
            val shown by SecureDropNoticePrefs.shown.collectAsStateWithLifecycle()
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                SecureDropNotice(dropped, shown) { SecureDropNoticePrefs.setShown(ctx) }
            }
        }
    }

    @Test
    fun `notice shows once and stays gone after acknowledge`() {
        SecureKvDrops.record("keys")
        setNoticeContent()

        rule.onNodeWithTag("secureDropNoticeDialog").assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.secure_drop_notice_title)).assertIsDisplayed()

        rule.onNodeWithText(ctx.getString(R.string.action_close)).performClick()

        rule.onNodeWithTag("secureDropNoticeDialog").assertDoesNotExist()
        assertTrue(SecureDropNoticePrefs.shown.value)
    }

    @Test
    fun `no notice when nothing was dropped`() {
        setNoticeContent()

        rule.onNodeWithTag("secureDropNoticeDialog").assertDoesNotExist()
    }
}
