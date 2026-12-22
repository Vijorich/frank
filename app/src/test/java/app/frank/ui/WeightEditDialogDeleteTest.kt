package app.frank.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefs
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.WeightEntry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId

/** The edit dialog is the single-pointer delete path for the gesture-only swipe
 *  row (M3 containment a11y): present in edit mode, absent in add mode, and it
 *  fires immediately (the undo snackbar rides the row effect upstream). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WeightEditDialogDeleteTest {

    @get:Rule
    val rule = createComposeRule()

    private val entry = WeightEntry(
        id = "w1",
        weightG = 72_500.0,
        loggedAtIso = "2026-07-10T07:30:00Z",
    )

    @Test
    fun `edit dialog keeps only save and cancel actions`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                WeightEditDialog(
                    entry = entry,
                    initialUnit = "kg",
                    initialGrams = 72_500.0,
                    precision = 0.1,
                    zone = ZoneId.of("UTC"),
                    dateFormat = null,
                    locale = java.util.Locale.ENGLISH,
                    onDismiss = {},
                    onSave = { _, _ -> },
                )
            }
        }
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Save").assertExists()
        rule.onNodeWithText("Cancel").assertExists()
    }

    @Test
    fun `add mode offers no delete and saves the dialled value`() {
        var savedGrams: Double? = null
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                WeightEditDialog(
                    entry = null,
                    initialUnit = "kg",
                    initialGrams = null,
                    precision = 0.1,
                    zone = ZoneId.of("UTC"),
                    dateFormat = null,
                    locale = java.util.Locale.ENGLISH,
                    onDismiss = {},
                    onSave = { grams, _ -> savedGrams = grams },
                )
            }
        }
        rule.onNodeWithText("Delete").assertDoesNotExist()
        // First-ever add: the dial grips the typical-adult preview and Save is
        // live; the grip itself is savable, like the profile seed dialog.
        rule.onNodeWithTag("weight-ruler-value").assertTextEquals("70.0")
        rule.onNodeWithText("Save").assertIsEnabled()

        // The grip is still only a preview: an exact value goes through
        // tap-to-type on the readout.
        rule.onNodeWithTag("weight-ruler-value").performClick()
        rule.onNodeWithTag("weight-ruler-value").performTextReplacement("72.4")
        rule.onNodeWithTag("weight-ruler-value").performImeAction()
        rule.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(72_400.0, savedGrams!!, 0.0)
    }
}
