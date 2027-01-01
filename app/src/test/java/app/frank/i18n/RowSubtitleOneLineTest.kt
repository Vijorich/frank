package app.frank.i18n

import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Font
import java.awt.font.FontRenderContext
import java.io.File

/**
 * Row subtitles are capped at one line (`supportingMaxLines = 1` on
 * [app.frank.ui.ExpressiveListItem], same cap on [app.frank.ui.ExpressiveToggleItem]).
 * A subtitle that does not fit is ellipsized mid-word, so every settings/drill-down
 * subtitle must fit its row's text column in BOTH locales.
 *
 * Budgets are derived at the 412dp reference window (the visual-review phone) from
 * the real list geometry:
 *
 *   row width          = 412 − 2 × 16 (screen gutter)                = 380
 *   text column base   = row − 16 − 16 (ListItemDefaults.ContentPadding) = 348
 *
 * Then per row shape:
 * - toggle      284 = 348 − 52 (Switch track) − 12 (ListTokens.ItemBetweenSpace)
 * - toggle_icon 252 = 284 − 20 (row glyph) − 12 (ItemBetweenSpace)
 * - list_icon   316 = 348 − 20 (row glyph) − 12 (ItemBetweenSpace), no trailing slot
 * - nav_glyph   284 = 348 − 20 (row glyph) − 12 − 20 (chevron) − 12 (two gaps)
 * - nav_root    264 = 348 − 40 (identity plate) − 12 − 20 (chevron) − 12 (two gaps)
 *
 * bodyMedium (14sp / W400 / 0.25sp) is the supporting-text style; letterSpacing is
 * added per glyph, mirroring Android. The bundled Rubik is a variable font and AWT
 * measures its 400 instance, which is the weight bodyMedium uses.
 */
class RowSubtitleOneLineTest {

    private data class Ctx(val sizeSp: Float, val letterSpacingSp: Float, val budgetDp: Float)

    private val style = Ctx(sizeSp = 14f, letterSpacingSp = 0.25f, budgetDp = 0f)

    private val budgets = mapOf(
        "toggle" to style.copy(budgetDp = 284f),
        "toggle_icon" to style.copy(budgetDp = 252f),
        "list_icon" to style.copy(budgetDp = 316f),
        "nav_glyph" to style.copy(budgetDp = 284f),
        "nav_root" to style.copy(budgetDp = 264f),
    )

    /** string resource name → row shape it renders in. */
    private val mapping: Map<String, String> = mapOf(
        // Coach → behavior rows (leading glyph + trailing action/chevron).
        "setting_personas_sub" to "nav_glyph",
        "setting_chat_suggestions_sub" to "nav_glyph",
        // Coach → model and context toggles (no leading glyph, trailing switch).
        "setting_system_prompt_sub" to "toggle",
        "settings_ai_features_sub" to "toggle",
        "coach_household_tools_sub" to "toggle",
        "settings_system_data_context_desc" to "toggle",
        // Health Connect → cycle toggle carries its switch only.
        "hc_cycle_desc" to "toggle",
        // Health Connect → remove-imported-data row (glyph, no trailing).
        "hc_remove_data_desc" to "list_icon",
        // Settings root → Health Connect (identity plate + chevron).
        "setting_health_connect_sub" to "nav_root",
        // About → Open Food Facts terms (bare row glyph + chevron).
        "setting_off_data_sub" to "nav_glyph",
        // Backup → restore/import rows (glyph, no trailing).
        "backup_restore_row_desc" to "list_icon",
        "backup_import_row_desc" to "list_icon",
        // Reminders → evening reminder and the weekly check-in (no leading glyph).
        "reminders_evening_desc" to "toggle",
        "reminders_measurement_desc" to "toggle",
        // Reminders → rows with a trailing schedule glyph.
        "reminders_evening_prompt_desc" to "list_icon",
        "reminders_chat_prompt_desc" to "list_icon",
        "reminders_pause_row_desc" to "list_icon",
        // Onboarding AI opt-in toggle.
        "onb_ai_enable_desc" to "toggle",
        // Appearance -> AMOLED toggle subtitle.
        "setting_amoled_dark_desc" to "toggle",
    )

    private val font: Font by lazy {
        val file = File("src/main/res/font/rubik.ttf")
        assertTrue("rubik font missing: ${file.absolutePath}", file.isFile)
        Font.createFont(Font.TRUETYPE_FONT, file)
    }
    private val frc = FontRenderContext(null, true, true)

    private fun widthDp(text: String, ctx: Ctx): Double {
        val derived = font.deriveFont(ctx.sizeSp)
        return derived.getStringBounds(text, frc).width + ctx.letterSpacingSp * text.length
    }

    private val stringRegex =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

    private fun parse(file: File): Map<String, String> {
        assertTrue("strings file missing: ${file.absolutePath}", file.isFile)
        return stringRegex.findAll(file.readText()).associate { m ->
            val value = m.groupValues[2]
                .replace("\\'", "'").replace("\\\"", "\"")
                .replace("\\n", " ")
                .replace(Regex("""%(\d+\$)?[a-zA-Z]"""), "XXXX")
                .replace(Regex("\\s+"), " ")
                .trim()
            m.groupValues[1] to value
        }
    }

    @Test
    fun `row subtitles fit on one line in every row shape (en+ru)`() {
        val locales = mapOf(
            "en" to parse(File("src/main/res/values/strings.xml")),
            "ru" to parse(File("src/main/res/values-ru/strings.xml")),
        )
        val violations = mutableListOf<String>()
        for ((locale, table) in locales) {
            for ((key, ctxName) in mapping) {
                val value = table[key]
                    ?: error("$locale strings.xml is missing <$key> used by RowSubtitleOneLineTest")
                val ctx = budgets.getValue(ctxName)
                val width = widthDp(value, ctx)
                if (width > ctx.budgetDp) {
                    violations += "%s %-12s %-32s %6.1f > %3.0f  %s"
                        .format(locale, ctxName, key, width, ctx.budgetDp, value)
                }
            }
        }
        assertTrue(
            "Row subtitles ellipsize in these rows (shorten the string, do NOT touch fonts):\n" +
                violations.sorted().joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
