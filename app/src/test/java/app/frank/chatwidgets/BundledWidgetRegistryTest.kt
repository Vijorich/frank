package app.frank.chatwidgets

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.widgetDisplayName
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.reflect.Modifier

/** Guards the one place a bundled widget is declared: [BundledWidgetRegistry] must
 *  cover every [BundledWidgetUris] constant exactly once, every spec must render, and
 *  the live-subscription policy must stay the documented one (payload-only cards do
 *  not collect store flows). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BundledWidgetRegistryTest {

    @get:Rule
    val rule = createComposeRule()

    /** Every `const val` on [BundledWidgetUris], read reflectively so a new URI cannot
     *  slip past the registry test by being forgotten here too. */
    private fun uriConstants(): Set<String> =
        BundledWidgetUris::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { field ->
                field.isAccessible = true
                field.get(null) as String
            }
            .toSet()

    @Test
    fun `every bundled uri has exactly one spec`() {
        val uris = uriConstants()
        assertEquals(8, uris.size)
        val specUris = BundledWidgetRegistry.specs.map { it.uri }
        // Exhaustive, no extras...
        assertEquals(uris, specUris.toSet())
        // ...and no uri declared twice (associateBy would silently keep the last).
        assertEquals(BundledWidgetRegistry.specs.size, specUris.toSet().size)
        uris.forEach { uri ->
            val spec = BundledWidgetRegistry.spec(uri)
            assertNotNull("$uri has no spec", spec)
            assertSame(BundledWidgetRegistry.specs.single { it.uri == uri }, spec)
            assertTrue("$uri is not reported as bundled", isBundledWidget(uri))
        }
        // An unknown URI stays outside the registry and the transcript falls back.
        assertNull(BundledWidgetRegistry.spec("ui://srv/custom.html"))
        assertFalse(isBundledWidget("ui://srv/custom.html"))
    }

    @Test
    fun `every registered spec renders its card`() {
        val specs = BundledWidgetRegistry.specs
        state = mutableStateOf(specs.first() to payloadFor(specs.first().uri))
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                val (spec, json) = state.value
                spec.render(
                    WidgetContext(
                        dataJson = json,
                        nav = WidgetNav.NoOp,
                        wide = false,
                        live = null,
                        liveShopping = null,
                    )
                )
            }
        }
        specs.forEach { spec ->
            state.value = spec to payloadFor(spec.uri)
            rule.waitForIdle()
            val drawn = rule
                .onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                    useUnmergedTree = true,
                )
                .fetchSemanticsNodes()
            assertTrue("${spec.uri} rendered nothing", drawn.isNotEmpty())
        }
    }

    @Test
    fun `live subscriptions match the documented payload-only cards`() {
        val liveNutrition = BundledWidgetRegistry.specs
            .filter { it.liveNutrition }
            .map { it.uri }
            .toSet()
        // The cards that merge current store state over their payload.
        assertEquals(
            setOf(
                BundledWidgetUris.SUMMARY_WIDGET_URI,
                BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
                BundledWidgetUris.TRENDS_WIDGET_URI,
                BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
                BundledWidgetUris.NUTRITION_HERO_WIDGET_URI,
            ),
            liveNutrition,
        )
        // Meal-logged and share are payload-only; shopping-list follows the
        // household store instead.
        listOf(
            BundledWidgetUris.MEAL_LOGGED_WIDGET_URI,
            BundledWidgetUris.SHARE_WIDGET_URI,
            BundledWidgetUris.SHOPPING_LIST_WIDGET_URI,
        ).forEach { uri ->
            assertFalse("$uri must not collect the nutrition flows", needsLiveNutrition(uri))
        }
        val liveShopping = BundledWidgetRegistry.specs
            .filter { it.liveShopping }
            .map { it.uri }
            .toSet()
        assertEquals(setOf(BundledWidgetUris.SHOPPING_LIST_WIDGET_URI), liveShopping)
    }

    @Test
    fun `every registered spec resolves its localized title`() {
        val uris = BundledWidgetRegistry.specs.map { it.uri }
        val names = mutableMapOf<String, String>()
        var legacyName = ""
        rule.setContent {
            uris.forEach { uri -> names[uri] = widgetDisplayName(uri) }
            legacyName = widgetDisplayName("ui://srv/custom-widget")
        }
        rule.waitForIdle()
        uris.forEach { uri ->
            val name = names.getValue(uri)
            assertTrue("$uri resolved blank", name.isNotBlank())
            assertTrue("$uri fell back to the raw uri", name != uri)
        }
        // The unknown-URI fallback stays readable: never a raw ui:// URI in a note.
        assertEquals("Custom widget", legacyName)
    }

    /** The live policy the transcript reads, mirrored here (it is private to chat). */
    private fun needsLiveNutrition(uri: String): Boolean =
        BundledWidgetRegistry.spec(uri)?.liveNutrition ?: true

    private lateinit var state: MutableState<Pair<BundledWidgetSpec, String>>

    private fun payloadFor(uri: String): String = when (uri) {
        BundledWidgetUris.SUMMARY_WIDGET_URI -> SUMMARY_JSON
        BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI -> GOAL_PROGRESS_JSON
        BundledWidgetUris.MEAL_LOGGED_WIDGET_URI -> MEAL_LOGGED_JSON
        BundledWidgetUris.TRENDS_WIDGET_URI -> trendsJson()
        BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI -> WEIGHT_TRENDS_JSON
        BundledWidgetUris.NUTRITION_HERO_WIDGET_URI -> NUTRITION_HERO_JSON
        BundledWidgetUris.SHARE_WIDGET_URI -> SHARE_JSON
        BundledWidgetUris.SHOPPING_LIST_WIDGET_URI -> SHOPPING_LIST_JSON
        else -> error("no smoke payload for $uri — add one when a widget is registered")
    }

    private companion object {

        val SUMMARY_JSON = """
            {
              "start_date": "2026-07-10",
              "end_date": "2026-07-11",
              "logged_days": 2,
              "days_in_range": 2,
              "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
              "averages": {"calories": 2000, "protein_g": 150, "carbs_g": 200, "fat_g": 60, "fiber_g": 25, "sugar_g": 40, "caffeine_mg": 200, "water_ml": 2100},
              "days": [
                {"date": "2026-07-10", "calories": 1800},
                {"date": "2026-07-11", "calories": 2200}
              ]
            }
        """.trimIndent()

        val GOAL_PROGRESS_JSON = """
            {
              "date": "2026-07-10",
              "meal_count": 5,
              "water_entries": 6,
              "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
              "totals": {"calories": 1980, "protein_g": 148, "carbs_g": 231, "fat_g": 74, "fiber_g": 24.6, "sugar_g": 61.3, "caffeine_mg": 470, "water_ml": 2100},
              "weight": {"current": 78.4, "target": 75, "unit": "kg", "logged_on": "2026-07-09"}
            }
        """.trimIndent()

        val MEAL_LOGGED_JSON = """
            {
              "action": "logged",
              "date": "2026-07-11",
              "logged_meal": {"description": "Grilled chicken salad", "meal_type": "lunch", "calories": 520}
            }
        """.trimIndent()

        val WEIGHT_TRENDS_JSON = """
            {
              "end_date": "2026-07-11",
              "unit": "kg",
              "target": 75,
              "default_range": 30,
              "days": [
                {"date": "2026-06-30", "weight": 80.0},
                {"date": "2026-07-05", "weight": 78.9},
                {"date": "2026-07-11", "weight": 78.5}
              ]
            }
        """.trimIndent()

        val NUTRITION_HERO_JSON = """
            {
              "date": "2026-07-11",
              "meal_count": 3,
              "water_entries": 2,
              "goals": {"calories": 2200, "protein_g": 160, "carbs_g": 220, "fat_g": 70, "fiber_g": 30, "sugar_g": 45, "caffeine_mg": 400, "water_ml": 2500},
              "totals": {"calories": 1600, "protein_g": 148, "carbs_g": 175, "fat_g": 58, "fiber_g": 21.8, "sugar_g": 38.4, "caffeine_mg": 165, "water_ml": 2100}
            }
        """.trimIndent()

        /** A gone file still renders the share card (with its disabled state). */
        val SHARE_JSON =
            """{"name":"frank-export.zip","path":"/data/user/0/app.frank/cache/exports/gone.zip"}"""

        val SHOPPING_LIST_JSON = """{"active_count": 2, "names": ["Milk", "Eggs"]}"""

        private fun trendsJson(): String = buildJsonObject {
            val start = java.time.LocalDate.of(2026, 6, 12)
            put("end_date", "2026-07-11")
            put("default_range", 14)
            putJsonObject("goals") {
                put("calories", 2200); put("protein_g", 160); put("carbs_g", 220); put("fat_g", 70)
                put("fiber_g", 30); put("sugar_g", 45); put("caffeine_mg", 400)
                put("water_ml", 2500)
            }
            putJsonArray("days") {
                for (i in 0 until 30) {
                    add(buildJsonObject {
                        put("date", start.plusDays(i.toLong()).toString())
                        put("calories", 2000.0)
                        put("protein_g", 150.0)
                        put("carbs_g", 200.0)
                        put("fat_g", 60.0)
                        put("fiber_g", 25.0)
                        put("sugar_g", 40.0)
                        put("caffeine_mg", 180.0)
                        put("water_ml", 2000)
                    })
                }
            }
        }.toString()
    }
}
