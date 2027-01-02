package app.frank.tools

import app.frank.backup.FullExportStats
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.JournalTools
import app.frank.household.MenuPlanTools
import app.frank.household.NeededIngredientsTools
import app.frank.household.RecipeTools
import app.frank.household.ShoppingListTools
import app.frank.llm.ToolDef
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.LocalNutritionTools
import app.frank.nutrition.TestRepos
import app.frank.nutrition.WidgetsDisplayPort
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/**
 * Golden pinning of the central schema toolkit and the FULL tool surface both
 * registries expose to the model. Every digest covers one tool's canonical
 * {name, description, parameters} JSON — any wording, property, bound or enum
 * change fails here on purpose and must be re-pinned deliberately.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ToolSchemasPinningTest {

    private fun nutritionDefs(): List<ToolDef> {
        val repo = TestRepos.nutrition()
        val dir = File.createTempFile("tools", "pin").apply { delete(); mkdirs() }
        return LocalNutritionTools.registry(
            repo = repo,
            widgets = object : WidgetsDisplayPort {
                override fun isEnabled(): Boolean = false
                override fun setEnabled(on: Boolean) {}
            },
            exportDir = dir,
            barcodeLookup = BarcodeLookup(),
            profileProvider = { null },
            writeFullExportZip = { _, _ -> FullExportStats() },
            // Defs-only harness: update_health_profile is never executed here.
            profileUpdater = LocalNutritionTools.unwiredProfileUpdater,
        ).defs()
    }

    private fun householdDefs(): List<ToolDef> {
        val dir = File.createTempFile("hstore", "pin").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        return (
            ShoppingListTools(repo).tools + RecipeTools(repo).tools +
                NeededIngredientsTools(repo).tools + MenuPlanTools(repo).tools +
                JournalTools(repo).tools
            ).map { it.def }
    }

    private fun canonical(def: ToolDef): String = buildJsonObject {
        put("name", def.function.name)
        put("description", def.function.description)
        put("parameters", def.function.parameters)
    }.toString()

    private fun digest(def: ToolDef): String =
        MessageDigest.getInstance("SHA-256")
            .digest(canonical(def).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun digests(defs: List<ToolDef>): Map<String, String> =
        defs.associate { it.function.name to digest(it) }

    // Builders

    @Test
    fun `the schema builders emit the pinned JSON shapes`() {
        assertEquals(
            """{"type":"object","additionalProperties":false,"properties":{"amount":{"type":"number","description":"How much","minimum":0.0}}}""",
            ToolSchemas.obj("amount" to ToolSchemas.num("How much", minimum = 0.0)).toString(),
        )
        assertEquals(
            """{"type":"object","additionalProperties":false,"properties":{"amount":{"type":"number","description":"How much"},"when":{"type":"string","description":"When"}},"required":["amount"]}""",
            ToolSchemas.obj(
                "amount" to ToolSchemas.num("How much"),
                "when" to ToolSchemas.str("When"),
                required = listOf("amount"),
            ).toString(),
        )
        // An object without required fields carries no "required" key at all.
        val obj: JsonObject = ToolSchemas.obj("a" to ToolSchemas.bool("b"))
        assertTrue(!obj.containsKey("required"))

        assertEquals(
            """{"type":"number","description":"How much","minimum":1.5,"maximum":2.5}""",
            ToolSchemas.num("How much", minimum = 1.5, maximum = 2.5).toString(),
        )
        assertEquals(
            """{"type":"integer","description":"How many","minimum":1,"maximum":10}""",
            ToolSchemas.int("How many", minimum = 1, maximum = 10).toString(),
        )
        assertEquals(
            """{"type":"string","description":"Which one","enum":["a","b"]}""",
            ToolSchemas.str("Which one", enum = listOf("a", "b")).toString(),
        )
        assertEquals(
            """{"type":"boolean","description":"Really?"}""",
            ToolSchemas.bool("Really?").toString(),
        )
        assertEquals(
            """{"type":"array","description":"Items","items":{"type":"string","description":"Item"}}""",
            ToolSchemas.arr("Items", ToolSchemas.str("Item")).toString(),
        )
        assertEquals(
            """{"type":["number","null"],"description":"Optional amount","minimum":0.0,"maximum":100.0}""",
            ToolSchemas.nullableNum("Optional amount", maximum = 100.0).toString(),
        )
        assertEquals(
            """{"type":["boolean","null"],"description":"Optional toggle"}""",
            ToolSchemas.nullableBool("Optional toggle").toString(),
        )
    }

    @Test
    fun `household tool contracts pin required fields and confirmation gates`() {
        data class Contract(val required: List<String>, val confirms: Boolean)
        val contracts = mapOf(
            "get_shopping_list" to Contract(emptyList(), false),
            "add_shopping_item" to Contract(listOf("items", "reason"), false),
            "update_shopping_item" to Contract(listOf("item_id", "reason"), false),
            "set_shopping_item_purchased" to
                Contract(listOf("item_ids", "purchased", "reason"), false),
            "remove_shopping_item" to Contract(listOf("item_id", "reason"), false),
            "clear_purchased_items" to Contract(listOf("reason"), true),
            "merge_shopping_products" to
                Contract(listOf("source_product_id", "target_product_id", "reason"), true),
            "search_products" to Contract(listOf("query"), false),
            "get_recipes" to Contract(emptyList(), false),
            "get_recipe" to Contract(listOf("recipe_id"), false),
            "create_recipe" to Contract(listOf("title", "ingredients", "reason"), false),
            "update_recipe" to Contract(listOf("recipe_id", "reason"), false),
            "delete_recipe" to Contract(listOf("recipe_id", "reason"), false),
            "get_needed_ingredients" to Contract(emptyList(), false),
            "add_needed_to_shopping_list" to Contract(listOf("reason"), false),
            "get_menu_plan" to Contract(emptyList(), false),
            "set_menu_slot" to Contract(listOf("slot", "reason"), false),
            "set_menu_slots" to Contract(listOf("slots", "reason"), false),
            "log_menu_slot" to Contract(listOf("slot", "reason"), false),
            "clear_menu_slot" to Contract(listOf("slot", "reason"), false),
            "get_recent_changes" to Contract(emptyList(), false),
            "undo_recent_change" to Contract(emptyList(), false),
        )
        val byName = householdDefs().associateBy { it.function.name }
        assertEquals(contracts.keys, byName.keys)
        contracts.forEach { (name, contract) ->
            val parameters = byName.getValue(name).function.parameters
            val required = parameters["required"]?.jsonArray
                ?.map { it.jsonPrimitive.content } ?: emptyList()
            assertEquals("$name required fields", contract.required, required)
            val properties = parameters["properties"]!!.jsonObject
            assertEquals("$name confirmation gate", contract.confirms, properties.containsKey("confirm"))
        }
    }

    @Test
    fun `the shared description constants are pinned verbatim`() {
        assertEquals(
            "When this actually happened: omit to stamp now; never ask the user for the time. Accepts a full ISO 8601 " +
                "timestamp with an offset or Z, an offset-less local time like '2026-01-05T08:30', or a bare date " +
                "'YYYY-MM-DD' (local noon). Offset-less values are resolved in the user's saved timezone: pass the local " +
                "time exactly as given, never convert to UTC yourself. Call get_current_time if you need the local clock.",
            ToolSchemas.LOGGED_AT_DESC,
        )
        assertEquals(
            "Optional retry-safety key; the app derives a stable key from the content when omitted, so an identical " +
                "replay returns the original entry instead of duplicating it.",
            ToolSchemas.IDEMPOTENCY_DESC,
        )
    }

    // Registry

    @Test
    fun `the nutrition registry surface is exactly these tools in this order`() {
        assertEquals(
            listOf(
                "set_timezone",
                "get_current_time",
                "set_widget_display",
                "set_water_tracking",
                "get_reminders",
                "set_reminders",
                "add_reminder",
                "cancel_reminder",
                "remember_fact",
                "update_fact",
                "forget_fact",
                "list_memories",
                "log_water",
                "update_water",
                "delete_water",
                "set_units",
                "log_measurement",
                "update_measurement",
                "delete_measurement",
                "get_measurements",
                "get_body_composition",
                "get_activity_summary",
                "get_energy_expenditure",
                "update_health_profile",
                "get_nutrition_report",
                "get_day",
                "get_goal_progress",
                "set_nutrition_goals",
                "lookup_barcode",
                "search_food",
                "bulk_import_meals",
                "export_all_data",
                "log_meals",
                "update_meal",
                "delete_meal",
                "get_meals_by_date_range",
                "search_meals",
                "get_insights",
                "get_goal_suggestions",
            ),
            nutritionDefs().map { it.function.name },
        )
    }

    @Test
    fun `the household registry surface is exactly these tools in this order`() {
        assertEquals(
            listOf(
                "get_shopping_list",
                "add_shopping_item",
                "update_shopping_item",
                "set_shopping_item_purchased",
                "remove_shopping_item",
                "clear_purchased_items",
                "merge_shopping_products",
                "search_products",
                "get_recipes",
                "get_recipe",
                "create_recipe",
                "update_recipe",
                "delete_recipe",
                "get_needed_ingredients",
                "add_needed_to_shopping_list",
                "get_menu_plan",
                "set_menu_slot",
                "set_menu_slots",
                "log_menu_slot",
                "clear_menu_slot",
                "get_recent_changes",
                "undo_recent_change",
            ),
            householdDefs().map { it.function.name },
        )
    }

    @Test
    fun `the two registries never share a tool name`() {
        val overlap = nutritionDefs().map { it.function.name }
            .intersect(householdDefs().map { it.function.name }.toSet())
        assertTrue("name clash across registries: $overlap", overlap.isEmpty())
    }

    @Test
    fun `every nutrition tool schema matches its golden digest`() {
        assertEquals(NUTRITION_GOLDEN, digests(nutritionDefs()))
    }

    @Test
    fun `every household tool schema matches its golden digest`() {
        assertEquals(HOUSEHOLD_GOLDEN, digests(householdDefs()))
    }

    @Test
    fun `every destructive tool declares confirm in its schema and no read tool does`() {
        val defs = (nutritionDefs() + householdDefs()).associateBy { it.function.name }
        val destructive = setOf(
            "delete_meal",
            "delete_measurement",
            "forget_fact",
            "delete_water",
            "clear_purchased_items",
            "merge_shopping_products",
        )
        destructive.forEach { name ->
            assertTrue(
                "$name must declare the confirm field so the app-enforced handshake applies",
                defs.getValue(name).function.parameters["properties"]!!.jsonObject.containsKey("confirm"),
            )
        }
        val declaring = defs.filterValues { def ->
            def.function.parameters["properties"]!!.jsonObject.containsKey("confirm")
        }.keys
        assertEquals(destructive, declaring)
    }

    /** Re-pinning helper: writes the CURRENT digests (nutrition then household) as
     *  ready-to-paste map entries to app/build/tool-digests.txt. After a deliberate
     *  wording/schema change, copy the printed entries into the golden maps above. */
    @Test
    fun `writes the current digests to build for deliberate re-pinning`() {
        org.junit.Assume.assumeTrue(
            "set PIN_TOOL_DIGESTS=1 to rewrite build/tool-digests.txt",
            System.getenv("PIN_TOOL_DIGESTS") != null,
        )
        val out = File("build/tool-digests.txt")
        out.parentFile?.mkdirs()
        fun render(defs: List<ToolDef>): String =
            digests(defs).entries.joinToString("\n") { "            \"${it.key}\" to \"${it.value}\"," }
        out.writeText(
            render(nutritionDefs()) + "\n\n" + render(householdDefs()) + "\n",
        )
    }

    @Test
    fun `every definition is a well-formed object schema`() {
        (nutritionDefs() + householdDefs()).forEach { def ->
            assertTrue(def.function.description.isNotBlank())
            val parameters = def.function.parameters
            assertEquals("object", parameters["type"]!!.jsonPrimitive.content)
            val properties = parameters["properties"]!!.jsonObject
            val required = parameters["required"]?.jsonArray
                ?.map { it.jsonPrimitive.content } ?: emptyList()
            required.forEach { name ->
                assertTrue(
                    "$name required but not declared in ${def.function.name}",
                    properties.containsKey(name)
                )
            }
            properties.values.forEach { property ->
                val propertyObject = property.jsonObject
                assertTrue(propertyObject.containsKey("type"))
                assertTrue(propertyObject["description"]!!.jsonPrimitive.content.isNotBlank())
            }
        }
    }

    companion object {
        /** SHA-256 of the canonical {name, description, parameters} JSON per tool.
         *  Re-pinned 2026-11-23 (coach-instrument audit implementation): weight
         *  merged into measurements, report/day readers replace summary+trends+
         *  patterns and water-day, setters absorbed their readers, water logs
         *  batch, search_meals absorbs frequent foods, goals/profile widened,
         *  cycle insight reachable; household: complete_menu_slot merged into
         *  log_menu_slot, batch set_menu_slots, shopping batches, search_products,
         *  journal reader/undo, recipe fiber/sugar/sodium, single reversible
         *  deletes ungated per DESIGN.md §5.7.
         *  Re-pinned 2026-11-25 (Settings rename "Data and backup"): only
         *  bulk_import_meals, whose description embeds BACKUP_NAV_HINT.
         *  Re-pinned 2026-12-02 (chat-widgets phase 4): get_day renders the
         *  goal-progress card, log_water and log_measurement render their cards,
         *  get_goal_progress's hero list gains sodium and get_shopping_list
         *  states its card and the active-items preview.
         *  Re-pinned 2026-12-03 (opt-in water tracking): new set_water_tracking
         *  next to set_widget_display; no existing description changed.
         *  Re-pinned 2026-12-06 (reminders audit): get_reminders and set_reminders
         *  gain the measurement group, pause_until, and the evening chat_prompt;
         *  new add_reminder and cancel_reminder after set_reminders.
         *  Re-pinned 2026-12-07 (meal-add audit, zone pinning): set_timezone
         *  only, whose description now says a zone change re-attributes the
         *  diary day of stored water, weight and measurements, while logged
         *  meals keep the day they were logged on.
         *  Re-pinned 2026-12-16 (menu-plan rework): stable entry ids, planned
         *  servings/recipe scaling, SKIPPED status, entry_id targeting, quantity-aware
         *  shopping shortfalls and the seven-day default window.
         *  Re-pinned 2026-12-20 (LLM audit): every object schema declares
         *  additionalProperties:false, and confirm descriptions describe the
         *  two-turn confirmation handshake.
         *  Re-pinned 2027-01-01 (reminders copy rename): get_reminders and
         *  set_reminders wording "evening review" → "evening reminder"
         *  ("default review text" → "default reminder text"); set_reminders
         *  re-pinned again when the meal chat_prompt description changed to say
         *  the text is shown in the meal reminder notification body (coach chat
         *  action removed).
         *  Re-pinned 2027-01-01 (reminder cleanup): get_reminders and
         *  set_reminders re-pinned for removal of the Evening reminder and
         *  Weekly summary groups (descriptions, evening/weekly parameter
         *  groups, meal chat_prompt description sentence dropped). */
        private val NUTRITION_GOLDEN = mapOf(
            "set_timezone" to "f3bc4ad3277c05117e3f3f31b732c551d0bdc64c0cfa6b5494a322bf0729f3d6",
            "get_current_time" to "60d106afe2ec1fdd03939cef7e79f1b145a4eaa687f6954f839f8abe85a2dd89",
            "set_widget_display" to "653abc0b1f65934fe38019af5bbf1fe9ef26231d13e051aa58079baa8f0ce5b4",
            "set_water_tracking" to "af55bfd660dd16e828776dd5ea6508fbf2fd8e5ca41ba659779d8f845cfc1e2c",
            "get_reminders" to "c8779090a2951c1ab8a0fb4a0c2df0470a67868a51506cc8b4843da5e0e85cd1",
            "set_reminders" to "6bfe8f2e48628c575da2f938d8160399079d28983636a7cdde01e6370991ac35",
            "add_reminder" to "c4a57267a821df1a26f1d02e146dd945c0dc859fc97eba2c0f14984ecd79f23b",
            "cancel_reminder" to "765957f6b60c1f668f5e91823b4ecee09a67b78d89a5987f742a66a4cbb365fd",
            "remember_fact" to "c73fd8d7e1a1ca6dd25b6a4c6a4aaea1c3042794e5a39df0724c7e52b5b6277e",
            "update_fact" to "6a7c26603163b3bfd58a4a0db0b74ab0695849db60659ff3f875837f688ff0cd",
            "forget_fact" to "b1cb155cb717d13cbf4820e5693692dc06329becf173cbd69b3c27491208370a",
            "list_memories" to "0b99fac0a1f0bd93145fa4363308fb07a920f36adc25e0a98572f8d41a5348b5",
            "log_water" to "4b85e3c95920d6aa879964162e29fc0181fd80088284484f8ee169bd571e06f6",
            "update_water" to "d1f7bf0fcde3bb34cb5b66809dc1bdda0098342201feee22da8e5db3e5044085",
            "delete_water" to "e50b73cadad3add92d5613fef09d6f6975546efbf31dbc873fd6b2ba28a0dbaa",
            "set_units" to "69adce40f26284479a893995abae54826ecb34d7896903a549eebbbd8a7cc7c3",
            "log_measurement" to "ed19b771de2b28dbd49b93cf1b9c4217fcd034c47a44e513c9ae54dd6e3adcb8",
            "update_measurement" to "747827350be94b1ee37a7b5c6d179dd8668bf00c2c4c16e1a1aab90c2eee36a5",
            "delete_measurement" to "cb4d1b513ff5b08e7e5801a2a11bf820d17fb028bea1d4f40e92e06d9fb93336",
            "get_measurements" to "0caa21b8948f33fa588bdb823a3eaf81a4f03d3ac0f1f71c3bd98fab7f7f1c5a",
            "get_body_composition" to "c95c15904e3539fa6959b13407afcbd68c2c3e4ff7b3a79182b74b8c5b215e70",
            "get_activity_summary" to "67034ebdbf3b5ffaaeff6db43d736e70cb80071194fcb48adf61ce1ce9ebc282",
            "get_energy_expenditure" to "804dedc0d2e3c69d32665f090b96bc81cb1f5ef897fe8911fad4671334085d0f",
            "update_health_profile" to "b13de51a0c9f82e4420948395f4d8ca0b866d7e03463fad0cff4d7b03e08227a",
            "get_nutrition_report" to "011128024821c7d1baaeef89db864887db7a4716ab5fdeb74d873fed08a0489b",
            "get_day" to "1da5637646dcafae4bf6919d55ca551402b7c0bb1833b41f34a0dc14a7340046",
            "get_goal_progress" to "2ebf4b7c46a8da3ec7468e20ef0363f688f576b06589e5a9f64f8c1cd8f768d8",
            "set_nutrition_goals" to "ca8f7d9c9f655bccad9e52849fff64f43d791dc1fd2aa0bad4f9fc68c4ca956d",
            "lookup_barcode" to "420ac1d52ecb83a2812460535e08d9d74f005f610e9a5164b1a55c6219e9bfc5",
            "search_food" to "b3f8fc59c068e5103d9a5ff7ce046275c21317fef8931390772644c3c5256141",
            "bulk_import_meals" to "2ca0a41a592d9399553c289d327188c79e2008c96a1e0a6bc620d66305298769",
            "export_all_data" to "948c93eae8068a7a9c597235af7dd552d3a847fa40ae422d2fb06bef6d90f91e",
            "log_meals" to "8ef7ca01426b174c6907e1ec741433dbbd18c2de0e5c1d73d82a0d33b492a62f",
            "update_meal" to "c5ce043841f847b1c1d0e7889485e2f9f7f46457633eee1cf7862f2e232aaea0",
            "delete_meal" to "5bb6c25ca9225224da389632ee7f10e3eb3354b32a32c5d32b520b41757687cf",
            "get_meals_by_date_range" to "99e78fed426d59f623cebf41d2a4466f3d706d731928f827ce5acc871642d99e",
            "search_meals" to "b8e067e1e4e6c7eb56bc94d0b039117e562183cde63038ade2a29ece95d3511f",
            "get_insights" to "e3d6e1e924c672463bb9b4bce75b07c1d92d8ee3630fae7fe0f0b0b3528ca82b",
            "get_goal_suggestions" to "5940ed79d72c43426ffef79bbdbd324ead33e32a8b5f7c6d729f42f205f78f0a",
        )

        private val HOUSEHOLD_GOLDEN = mapOf(
            "get_shopping_list" to "b8a123b6c01a1168d160e3d055922639c8f6a52843655bf251fec3afa54abf9f",
            "add_shopping_item" to "b093a3c421bf3afd667efd15529cc9e6b3c1a422382e348010a50c5fd3cb7bb9",
            "update_shopping_item" to "79f807c96a2a953762b9baebd9f85367c08b902d84cb1d05ab49b7fdfd71b31b",
            "set_shopping_item_purchased" to "5bb07d69ba0ea1d8299ecb2691d3b3e779c07c8d955ae85f6c441fa0f4096715",
            "remove_shopping_item" to "01514bc26fbf8231f3182a9dfaf3c3f12a14734b37278013b9361281d3f20770",
            "clear_purchased_items" to "f3cb69f504a373d15a9db38c88d628dd87dd3cac0fa98fe6ddaba5b1d685bfa4",
            "merge_shopping_products" to "f3ad76c3b0584cf711ec6c75d74519512f72880d340835b3513f94c76ec88938",
            "search_products" to "e191f2b81d933674e4cfb9c071767e635f67bcfbe72e09ea6520494bbe11281b",
            "get_recipes" to "7d51387bd0957273d7e180ea394fba2ea6ef7467e637462de3a7f44de362f182",
            "get_recipe" to "ded191c4117e36f60e610a4a5dd7d90046ff8ac0a322c7bfaccd91b07e7b1fad",
            "create_recipe" to "9d76bedc4e0d62bbdcabf573013d252f972ead52dcc5824aa15602f012389aa5",
            "update_recipe" to "65939b1dd153181d99f5ec1b8ec812353158fe1393b5742054349180f4d0b557",
            "delete_recipe" to "64f3a4231853ef196f3e51da3ee13dbb68bc36cab731cfc47674b154ff0adeaa",
            "get_needed_ingredients" to "6beac63bdcdbf093f6ec7b6281322af762ab3757ff1a729aa493318cc13035c1",
            "add_needed_to_shopping_list" to "bc1aeb4857506e8a782d37192b2b23eaefdd48d5262c0211103134561deaf48f",
            "get_menu_plan" to "2661a331890f39cd63b5f856d7a1eead6c4c47a2a383a33ed299177d06c5e59d",
            "set_menu_slot" to "6685489dfbbd34497aa57c2b3ee4e1bb6381dc5ce521ea8eb3ad3c79b5d53355",
            "set_menu_slots" to "581e16d8cf1bbb1290327c30e1eaf59b6dd964117ee5c3934d845f8dc4c979b5",
            "log_menu_slot" to "478fb3c5e7a40c986968ce92f7bf2ddbfeb268be4fe7c4636d334ed9d1423780",
            "clear_menu_slot" to "ce89d11aa91c79d716a98198ec99e2c6e9a5a843d0151ff0787b9821e21026b3",
            "get_recent_changes" to "a6f4a7a71bd89921878b3db292f7c0969a8756756504a9093c8641efac3deb81",
            "undo_recent_change" to "1decb9bfd61710af9f0d5a3b11538d155c3a300bf1171aa89b908cefc51a1948",
        )
    }
}
