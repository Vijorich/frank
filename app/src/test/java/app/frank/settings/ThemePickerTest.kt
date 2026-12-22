package app.frank.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.frank.R
import app.frank.ui.AppLanguage
import app.frank.ui.ExpressiveDropdownItem
import app.frank.ui.FrankTheme
import app.frank.ui.MenuOption
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefs
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePickerTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    /** Test fixture only — the production locale mechanism is AppLanguage. */
    private fun Context.forLocale(tag: String): Context {
        val cfg = android.content.res.Configuration(resources.configuration)
        cfg.setLocale(Locale.forLanguageTag(tag))
        return createConfigurationContext(cfg)
    }

    private fun reset() {
        UiPrefs(ctx).setTheme(ThemeMode.SYSTEM)
    }

    private fun setContent(
        selected: ThemeMode,
        onSelect: (ThemeMode) -> Unit,
        localized: Boolean = false,
    ) {
        val labels: (ThemeMode) -> String = when {
            localized -> {
                { it.name }
            }

            else -> { mode ->
                when (mode) {
                    ThemeMode.SYSTEM -> "system"
                    ThemeMode.LIGHT -> "light"
                    ThemeMode.DARK -> "dark"
                }
            }
        }
        rule.setContent {
            val themeContext = if (localized) LocalContext.current else ctx
            CompositionLocalProvider(LocalContext provides themeContext) {
                FrankTheme {
                    ExpressiveDropdownItem(
                        title = "Theme",
                        subtitle = labels(selected),
                        options = ThemeMode.entries.map { MenuOption(it, labels(it)) }
                            .toImmutableList(),
                        selectedKey = selected,
                        onSelectRequest = onSelect,
                        tagPrefix = "theme-radio",
                    )
                }
            }
        }
    }

    @Test
    fun `dropdown opens and shows all options`() {
        reset()
        setContent(ThemeMode.DARK, {})
        rule.onNodeWithTag("theme-radio-row").performClick()
        rule.onNodeWithTag("theme-radio-SYSTEM").assertExists()
        rule.onNodeWithTag("theme-radio-LIGHT").assertExists()
        rule.onNodeWithTag("theme-radio-DARK").assertExists()
    }

    @Test
    fun `option tap calls onSelect`() {
        reset()
        val seen = mutableListOf<ThemeMode>()
        setContent(ThemeMode.SYSTEM, onSelect = { seen += it })
        rule.onNodeWithTag("theme-radio-row").performClick()
        rule.onNodeWithTag("theme-radio-DARK").performClick()
        assertEquals(listOf(ThemeMode.DARK), seen)
    }

    @Test
    fun `option tags are stable value-based identifiers`() {
        reset()
        setContent(ThemeMode.SYSTEM, {})
        rule.onNodeWithTag("theme-radio-row").performClick()
        rule.onNodeWithTag("theme-radio-SYSTEM").assertExists()
        rule.onNodeWithTag("theme-radio-DARK").assertExists()
    }

    @Test
    fun `option tags stay stable under a localized context`() {
        reset()
        val labels: (ThemeMode) -> String = {
            when (it) {
                ThemeMode.SYSTEM -> "Системная"
                ThemeMode.LIGHT -> "Светлая"
                ThemeMode.DARK -> "Тёмная"
            }
        }
        rule.setContent {
            CompositionLocalProvider(LocalContext provides ctx.forLocale("ru")) {
                FrankTheme {
                    ExpressiveDropdownItem(
                        title = "Тема",
                        subtitle = labels(ThemeMode.SYSTEM),
                        options = ThemeMode.entries.map { MenuOption(it, labels(it)) }
                            .toImmutableList(),
                        selectedKey = ThemeMode.SYSTEM,
                        onSelectRequest = {},
                        tagPrefix = "theme-radio",
                    )
                }
            }
        }
        rule.onNodeWithTag("theme-radio-row").performClick()
        rule.onNodeWithTag("theme-radio-SYSTEM").assertExists()
        rule.onNodeWithTag("theme-radio-DARK").assertExists()
    }

    @Test
    fun `language row shows options and calls onSelect`() {
        reset()
        val seen = mutableListOf<String>()
        rule.setContent {
            FrankTheme {
                ExpressiveDropdownItem(
                    title = "Language",
                    subtitle = "System",
                    options = listOf(
                        MenuOption(AppLanguage.SYSTEM, "System"),
                        MenuOption("en", "English"),
                        MenuOption("ru", "Русский"),
                    ).toImmutableList(),
                    selectedKey = AppLanguage.SYSTEM,
                    onSelectRequest = { seen += it },
                    tagPrefix = "language-radio",
                )
            }
        }
        rule.onNodeWithTag("language-radio-row").performClick()
        rule.onNodeWithTag("language-radio-SYSTEM").assertExists()
        rule.onNodeWithTag("language-radio-en").assertExists()
        rule.onNodeWithTag("language-radio-ru").performClick()
        assertEquals(listOf("ru"), seen)
    }

    @Test
    fun `plural delete copy`() {
        val body = ctx.resources.getQuantityString(R.plurals.settings_confirm_clear, 3, 3)
        assertEquals("Permanently delete 3 chats? This cannot be undone.", body)
    }

    @Test
    fun `singular delete copy`() {
        val body = ctx.resources.getQuantityString(R.plurals.settings_confirm_clear, 1, 1)
        assertEquals("Permanently delete 1 chat? This cannot be undone.", body)
    }

    @Test
    fun `locale wrapper switches string resolution`() {
        assertEquals("Настройки", ctx.forLocale("ru").getString(R.string.settings_title))
        assertEquals("Settings", ctx.forLocale("en").getString(R.string.settings_title))
    }
}
