package app.frank.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.os.LocaleListCompat
import java.util.Locale

/** The app-language picker keys: [SYSTEM] or a BCP-47 tag ("en", "ru"). */
object AppLanguage {
    const val SYSTEM = "SYSTEM"

    /** The currently applied per-app language; [SYSTEM] when none is set and the app
     *  follows the system locale. Reads the framework LocaleManager on 13+ and
     *  appcompat's storage on 12L and below, so it reflects changes made from the
     *  in-app picker and from system settings alike. */
    fun current(): String = tagFor(AppCompatDelegate.getApplicationLocales())

    /** Applies [tag] through the per-app locale APIs and recreates the activity: the
     *  choice syncs with system settings on 13+ and persists via appcompat below.
     *  Main thread only — the recreation happens synchronously. */
    fun apply(tag: String) {
        AppCompatDelegate.setApplicationLocales(
            if (tag == SYSTEM) LocaleListCompat.getEmptyLocaleList()
            else LocaleListCompat.forLanguageTags(tag),
        )
    }

    fun tagFor(locales: LocaleListCompat): String =
        if (locales.isEmpty) SYSTEM else locales[0]?.toLanguageTag() ?: SYSTEM
}

@Composable
fun uiLocale(): Locale = LocalConfiguration.current.locales[0]

/** The system 12/24-hour clock setting, read at composition exactly as the time
 *  pickers read it (`rememberTimePickerState(is24HourFormat = …)`), so every
 *  time a screen prints and the picker beside it agree. Pass it to
 *  `NutritionFormats.formatTime` / `formatDateTime` / `timeFormatter`. */
@Composable
fun rememberIs24Hour(): Boolean =
    android.text.format.DateFormat.is24HourFormat(LocalContext.current)
