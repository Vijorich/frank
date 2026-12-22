package app.frank.chatwidgets

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.frank.settings.LocalDateFormat
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import org.junit.Rule

/**
 * The date setting the widget suites pin: a real setting key, so a card's date
 * asserts one deterministic pattern instead of the host JVM's SHORT form, and
 * the suites really exercise the setting path.
 */
internal const val WIDGET_TEST_DATE_FORMAT = "dd.MM.yyyy"

/**
 * Shared harness for the bundled-widget suites: one compose rule plus the
 * injection paths each card renders through — a payload-only card, a card with
 * live nutrition state and the shopping card's live state.
 *
 * Every card renders its dates in the user's date-format setting, so the harness
 * pins [WIDGET_TEST_DATE_FORMAT]; a suite that needs another setting (or none)
 * composes its own content.
 */
abstract class BundledWidgetHarness {

    @get:Rule
    val rule = createComposeRule()

    protected fun setWidget(uri: String, json: String, nav: WidgetNav = WidgetNav.NoOp) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalDateFormat provides WIDGET_TEST_DATE_FORMAT) {
                    BundledWidget(uri, json, nav)
                }
            }
        }
    }

    internal fun setLiveWidget(uri: String, json: String, live: LiveNutrition) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalDateFormat provides WIDGET_TEST_DATE_FORMAT) {
                    BundledWidget(uri, json, WidgetNav.NoOp, live = live)
                }
            }
        }
    }

    internal fun setLiveShoppingWidget(uri: String, json: String, live: LiveShopping) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalDateFormat provides WIDGET_TEST_DATE_FORMAT) {
                    BundledWidget(uri, json, WidgetNav.NoOp, liveShopping = live)
                }
            }
        }
    }
}
