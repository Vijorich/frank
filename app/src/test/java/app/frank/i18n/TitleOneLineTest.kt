package app.frank.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Font
import java.awt.font.FontRenderContext
import java.io.File

/**
 * Titles across the app must render on a single line — a wrapped top-bar or dialog
 * title breaks the visual rhythm. This test measures every title-like string with
 * the real bundled Rubik font and asserts it fits the available width of its context
 * on a 360dp-wide compact phone (the narrowest supported window, matching the
 * `w360dp` Robolectric qualifier).
 *
 * Budgets (dp) are derived from the actual layouts at 360dp:
 * - topbar_exp   336 = 360 − titleStartInset(12) − actionsGap(4) − titlePadding(8); headlineMedium (expanded row of MediumFlexibleTopAppBar)
 * - topbar_tl    336 = same chrome, no nav icon / actions; titleLarge (collapsed row)
 * - topbar_back  296 = 360 − navIcon(4+48) − actionsGap(4) − titlePadding(8); titleLarge
 * - topbar_back1 248 = …one 48dp action; titleLarge
 * - topbar_back2 200 = …two 48dp actions; titleLarge
 * - fsd_save     168 = 360 − rowPadding(16) − close(48) − titlePadding(16) − saveButton(108) − slack(4); titleLarge (AppFullscreenDialog with «Сохранить»)
 * - alert        264 = dialog(~312) − titlePadding(48); headlineSmall (AlertDialog)
 * - nav           84 = 360/4 item − margins; labelMedium (bottom navigation label)
 * - toggle       228 = 360 − cardMargins(32) − rowPadding(32) − switch(52) − spacer(16); bodyLargeEmphasized (ExpressiveToggleItem)
 * - toggle_icon  172 = toggle − leading icon circle(40) − spacer(16); bodyLargeEmphasized
 * - toggle_trail 192 = toggle − trailing icon(20) − spacer(16); bodyLargeEmphasized (context toggles with edit action)
 * - dropdown     260 = 360 − cardMargins(32) − rowPadding(32) − trailing arrow(20) − spacer(16); bodyLargeEmphasized (ExpressiveDropdownItem)
 * - row_card     224 = 360 − cardMargins(32) − rowPadding(32) − chevron(20+8) − time label(~44); bodyLargeEmphasized (plain ExpressiveListItem with text+chevron trailing)
 * - field_row    328 = 360 − rowPadding(32); bodyLarge (SettingsNumberRow title above the field)
 * - headline     200 = 360 − listPadding(32) − rowPadding(32) − leading(40) − spacers(32) − trailing(24); bodyLargeEmphasized (ExpressiveListItem)
 * - menu         232 = dropdown max width − item paddings − leading icon; labelLarge
 * - fabmenu      240 = 360 − FAB chrome − chip padding; labelLarge (FloatingActionButtonMenuItem)
 * - empty        296 = 360 − padding(64); titleMedium (EmptyState title)
 * - section      220 = 360 − padding − header action button; titleMediumEmphasized
 * - section_plain 328 = 360 − 2×16 gutter; titleMediumEmphasized, no trailing action
 * - section_health 328 = 360 − 2×16 gutter; titleLargeEmphasized, centered
 * - section_card 296 = 360 − 2×16 gutter − 2×16 header inset; titleMediumEmphasized
 * - sheet        328 = 360 − padding(32); titleMedium (bottom sheet header)
 * - onb          296 = 360 − page padding; headlineSmall (onboarding step header)
 *
 * Widths ≥500-weight styles carry a 2.5% margin: the bundled Rubik is a variable
 * font and AWT measures its default (400) instance. letterSpacing is added per
 * glyph, mirroring Android. Placeholders are probed with a 4-char substitute.
 */
class TitleOneLineTest {

    private class Ctx(val style: Style, val budgetDp: Float)
    private class Style(val sizeSp: Float, val weight: Int, val letterSpacingSp: Float)

    private val styles = mapOf(
        "headlineMedium" to Style(28f, 400, 0f),
        "headlineSmall" to Style(24f, 400, 0f),
        "titleLarge" to Style(22f, 400, 0f),
        "titleMedium" to Style(16f, 500, 0.2f),
        "titleMediumEmph" to Style(16f, 700, 0.15f),
        "titleLargeEmph" to Style(22f, 500, 0f),
        "bodyLarge" to Style(16f, 400, 0.5f),
        "bodyLargeEmph" to Style(16f, 500, 0.15f),
        "labelLarge" to Style(14f, 500, 0.1f),
        "labelMedium" to Style(12f, 500, 0.5f),
    )

    private val contexts = mapOf(
        "nav" to Ctx(styles.getValue("labelMedium"), 84f),
        "topbar_exp" to Ctx(styles.getValue("headlineMedium"), 336f),
        "topbar_tl" to Ctx(styles.getValue("titleLarge"), 336f),
        "topbar_back" to Ctx(styles.getValue("titleLarge"), 296f),
        "topbar_back1" to Ctx(styles.getValue("titleLarge"), 248f),
        "topbar_back2" to Ctx(styles.getValue("titleLarge"), 200f),
        "fsd_save" to Ctx(styles.getValue("titleLarge"), 168f),
        "alert" to Ctx(styles.getValue("headlineSmall"), 264f),
        "toggle" to Ctx(styles.getValue("bodyLargeEmph"), 228f),
        "toggle_icon" to Ctx(styles.getValue("bodyLargeEmph"), 172f),
        "toggle_trail" to Ctx(styles.getValue("bodyLargeEmph"), 192f),
        "dropdown" to Ctx(styles.getValue("bodyLargeEmph"), 260f),
        "row_card" to Ctx(styles.getValue("bodyLargeEmph"), 224f),
        "field_row" to Ctx(styles.getValue("bodyLarge"), 328f),
        "headline" to Ctx(styles.getValue("bodyLargeEmph"), 200f),
        "menu" to Ctx(styles.getValue("labelLarge"), 232f),
        "fab" to Ctx(styles.getValue("labelLarge"), 264f),
        "fabmenu" to Ctx(styles.getValue("labelLarge"), 240f),
        "empty" to Ctx(styles.getValue("titleLarge"), 296f),
        "section" to Ctx(styles.getValue("titleMediumEmph"), 220f),
        "section_plain" to Ctx(styles.getValue("titleMediumEmph"), 328f),
        "section_health" to Ctx(styles.getValue("titleLargeEmph"), 328f),
        "section_card" to Ctx(styles.getValue("titleMediumEmph"), 296f),
        "sheet" to Ctx(styles.getValue("titleMedium"), 328f),
        "onb" to Ctx(styles.getValue("headlineSmall"), 296f),
    )

    /** string resource name → contexts it is rendered in. */
    private val mapping: Map<String, List<String>> = buildMap {
        fun add(ctx: String, vararg keys: String) =
            keys.forEach { put(it, getOrDefault(it, emptyList()) + ctx) }
        add("nav", "chats_title", "health_title", "nutrition_diary_title", "settings_title")
        add(
            "topbar_exp",
            "health_title",
            "health_greeting_morning",
            "health_greeting_afternoon",
            "health_greeting_evening",
            "settings_title",
            "chats_title",
            "nutrition_title"
        )
        add(
            "topbar_tl",
            "chats_title",
            "health_title",
            "health_greeting_morning",
            "health_greeting_afternoon",
            "health_greeting_evening",
            "settings_title"
        )
        add("topbar_back2", "nutrition_title", "memory_title", "recipe_title")
        add(
            "topbar_back1",
            "diary_search_title",
            "measurements_title",
            "personas_new_title",
            "personas_edit_title",
            "analytics_title",
            "menu_plan_title"
        )
        add(
            "topbar_back",
            "hc_title",
            "reminders_title",
            "health_section_profile",
            "personas_title",
            "setting_appearance_behavior",
            "setting_about",
            "settings_coach_section",
            "diary_data_title",
            "diary_settings_title",
            "providers_add",
            "providers_title",
            "models_title",
            "nutrition_goals",
            "backup_title",
            "shopping_list_title",
            "recipe_title"
        )
        add(
            "fsd_save",
            "recipe_add",
            "recipe_edit",
            "nutrition_meal_add_title",
            "nutrition_meal_edit_title"
        )
        add("fabmenu", "nutrition_add_meal", "nutrition_add_water")
        add(
            "fab",
            "cd_new_chat",
            "cd_add_persona",
            "shopping_add",
            "recipe_add",
            "nutrition_add_meal",
            "memory_add",
            "providers_add",
            "menu_plan_add",
            "weight_add",
        )
        add(
            "alert",
            "weight_add",
            "weight_edit",
            "goal_target_weight",
            "weight_time",
            "nutrition_add_water",
            "measurements_metrics",
            "measurement_edit",
            "menu_plan_ghost_add_title",
            "menu_plan_complete_title",
            "menu_plan_add",
            "menu_plan_stock_up_title",
            "merge_title",
            "prov_replace_title",
            "prov_edit_title",
            "shopping_add",
            "shopping_edit_quantity",
            "settings_timezone",
            "chats_rename_title",
            "goals_discard_title",
            "restore_confirm_title",
            "settings_wipe_nutrition_title",
            "settings_wipe_measurements_title",
            "settings_reset_app_title",
            "settings_reset_app_full_title",
            "settings_delete_all_title",
            "personas_guide_title",
            "personas_discard_title",
            "memory_clear_confirm_title",
            "memory_add",
            "memory_edit_title",
            "reminders_add_snack",
            "reminders_water_wake",
            "reminders_water_sleep",
            "reminders_chat_prompt",
            "reminders_evening_prompt",
            "setting_chat_suggestions",
            "pdf_export_title",
            "meal_item_title",
            "setting_version"
        )
        add("toggle", "hc_auto_sync", "hc_cycle", "coach_household_tools")
        add(
            "dropdown",
            "settings_timezone",
            "settings_date_format",
            "settings_week_start",
            "settings_length_unit",
            "weight_unit",
            "settings_weight_precision",
            "settings_height_precision",
            "settings_trend_smoothing",
            "setting_theme",
            "setting_language",
            "setting_keep_screen_on",
            "setting_start_destination",
            "setting_show_nav_labels"
        )
        add(
            "toggle", "setting_dynamic_color", "setting_amoled_dark", "setting_use_system_font",
            "setting_system_prompt", "setting_widgets", "setting_water_tracking",
            "settings_ai_features",
            "context_editor_enabled", "reminders_meal", "reminders_water",
            "reminders_water_smart", "reminders_evening", "reminders_weekly"
        )
        add(
            "toggle_trail", "settings_system_data_context", "settings_profile_context",
            "settings_memory_context", "settings_weekly_context"
        )
        add("field_row", "setting_temperature", "setting_max_tokens", "settings_token_budget_title")
        add("row_card", "reminders_time")
        add(
            "headline",
            "setting_appearance_behavior",
            "settings_coach_section",
            "diary_data_title",
            "diary_settings_title",
            "setting_about",
            "providers_title",
            "models_title",
            "backup_title",
            "nutrition_reminders",
            "pdf_export_title",
            "setting_chat_suggestions",
            "reminders_chat_prompt",
            "reminders_evening_prompt",
            "health_section_profile",
            "nutrition_goals",
            "health_section_measurements",
            "health_section_health_connect",
            "health_section_analytics",
            "menu_plan_title",
            "shopping_list_title",
            "recipe_title",
            "personas_title",
            "memory_title",
            "setting_version",
            "settings_palette_forest",
            "settings_palette_ocean",
            "settings_palette_amber",
            "settings_palette_berry"
        )
        add(
            "menu",
            "action_rename",
            "action_copy",
            "action_edit",
            "action_delete",
            "action_save",
            "action_cancel",
            "chat_menu_persona",
            "chat_menu_model",
            "chat_menu_knowledge",
            "attach_gallery",
            "attach_camera",
            "memory_clear_all",
            "recipe_add_ingredients",
            "recipe_add_ingredient",
            "recipe_add_step",
            "recipe_add_photo",
            "measurements_manage_metrics"
        )
        add(
            "empty",
            "chats_empty",
            "chats_no_matches",
            "providers_empty",
            "models_empty",
            "models_no_matches",
            "recipe_empty",
            "shopping_empty",
            "menu_plan_empty",
            "analytics_empty",
            "memory_empty",
            "diary_search_empty",
            "nutrition_meals_empty",
            "nutrition_day_empty",
            "weight_no_entries",
            "measurement_no_entries",
            "prov_not_found",
            "hc_unavailable_title",
            "hc_update_title",
            "hc_permission_title",
            "metric_total_calories",
            "metric_vo2_max",
            "metric_hrv_rmssd",
            "metric_strength_minutes"
        )
        add(
            "section",
            "context_info_health_profile",
            "knowledge_goals_title",
            "knowledge_blocks_title",
            "danger_zone",
            "weight_photos_title",
            "profile_section_basics",
            "profile_section_body",
            "profile_section_food",
            "calc_inputs_title",
            "nutrition_limits_title"
        )
        add(
            "section_plain",
            "prov_models_title",
            "prov_pick_default_model",
            "recipe_detail_ingredients",
            "recipe_detail_steps",
            "recipe_detail_notes",
            "recipe_field_photos",
            "recipe_field_ingredients",
            "recipe_field_steps",
            "recipe_field_nutrition",
            "knowledge_title",
        )
        add(
            "section_health",
            "health_group_you",
            "health_group_tracking",
            "health_group_planning"
        )
        add(
            "section_card",
            "hc_section_settings",
            "settings_group_you",
            "settings_group_coach",
            "settings_group_app",
            "settings_group_behavior",
            "settings_group_model",
            "settings_group_context",
            "settings_group_navigation",
            "settings_group_region",
            "settings_group_measurements",
            "settings_group_other",
            "settings_palette_title"
        )
        add("sheet", "knowledge_title")
        add(
            "onb",
            "onb_profile_title",
            "onb_body_title",
            "onb_food_title",
            "onb_goals_title",
            "onb_ai_title",
            "onb_appearance_title",
            "onb_welcome_title",
        )
    }

    private val font: Font by lazy {
        val file = File("src/main/res/font/rubik.ttf")
        assertTrue("rubik font missing: ${file.absolutePath}", file.isFile)
        Font.createFont(Font.TRUETYPE_FONT, file)
    }
    private val frc = FontRenderContext(null, true, true)

    private fun widthDp(text: String, style: Style): Double {
        val derived = font.deriveFont(style.sizeSp)
        val base = derived.getStringBounds(text, frc).width
        val weightMargin = if (style.weight >= 500) 1.025 else 1.0
        return base * weightMargin + style.letterSpacingSp * text.length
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
    fun `titles fit on one line in every context (en+ru)`() {
        val locales = mapOf(
            "en" to parse(File("src/main/res/values/strings.xml")),
            "ru" to parse(File("src/main/res/values-ru/strings.xml")),
        )
        val violations = mutableListOf<String>()
        for ((locale, table) in locales) {
            for ((key, ctxs) in mapping) {
                val value = table[key]
                    ?: error("$locale strings.xml is missing <$key> used by TitleOneLineTest")
                for (ctxName in ctxs) {
                    val ctx = contexts.getValue(ctxName)
                    val width = widthDp(value, ctx.style)
                    if (width > ctx.budgetDp) {
                        violations += "%s %-13s %-32s %6.1f > %3.0f  %s"
                            .format(locale, ctxName, key, width, ctx.budgetDp, value)
                    }
                }
            }
        }
        assertTrue(
            "Titles wrap to two lines in these contexts (shorten the string, do NOT touch fonts):\n" +
                violations.sorted().joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
