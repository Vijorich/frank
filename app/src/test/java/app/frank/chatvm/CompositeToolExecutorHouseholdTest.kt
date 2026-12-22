package app.frank.chatvm

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.HouseholdToolExecutor
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.NutritionToolExecutor
import app.frank.nutrition.WidgetsDisplayPort
import app.frank.nutrition.TestRepos
import app.frank.tools.ToolSchemas
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class CompositeToolExecutorHouseholdTest {

    private fun newDir(prefix: String): File =
        File.createTempFile(prefix + "-dir", "test").apply { delete(); mkdirs() }

    private val widgets = object : WidgetsDisplayPort {
        override fun isEnabled(): Boolean = false
        override fun setEnabled(on: Boolean) {}
    }

    private fun composite(): Pair<CompositeToolExecutor, HouseholdRepository> {
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(newDir("hh"))))
        val nutrition = NutritionToolExecutor(
            // Water tracking on: the routing probe uses log_water as its
            // locally-handled nutrition tool.
            repo = TestRepos.nutrition()
                .apply { updateSettings { it.copy(waterTrackingEnabled = true) } },
            widgets = widgets,
            exportDir = newDir("exp"),
        )
        val composite = CompositeToolExecutor(
            nutrition = nutrition,
            nutritionRegistry = nutrition.registry,
            householdProvider = { HouseholdToolExecutor(repo) },
        )
        return composite to repo
    }

    private fun call(name: String, args: String) =
        ToolCall(id = "t1", function = FunctionCall(name, args))

    @Test
    fun `household calls route to the household executor and land in the repository`() = runTest {
        val (composite, repo) = composite()
        val args = buildJsonObject {
            putJsonArray("items") {
                add(
                    buildJsonObject {
                        put("name", "Молоко"); put("quantity", 2.0)
                    },
                )
            }
            put("reason", "out of milk")
        }
        val res = composite.execute(call("add_shopping_item", args.toString()))
        assertFalse(res.contentText, res.isError)
        assertEquals(1, repo.shoppingItems.value.size)
        assertEquals(HouseholdActor.COACH, repo.shoppingItems.value.single().addedBy)
    }

    @Test
    fun `nutrition names still route locally and unknown names fail with an error`() = runTest {
        val (composite, repo) = composite()
        val water = composite.execute(
            call(
                "log_water",
                buildJsonObject {
                    putJsonArray("entries") { add(buildJsonObject { put("amount_ml", 250) }) }
                }.toString(),
            ),
        )
        assertFalse(water.contentText, water.isError)
        assertTrue(repo.shoppingItems.value.isEmpty())

        val unknown = composite.execute(call("some_unknown_tool", "{}"))
        assertTrue(unknown.isError)
        assertEquals(ToolResultText.unknownTool("some_unknown_tool"), unknown.contentText)
    }

    @Test
    fun `the confirmation gate holds through the chat routing`() = runTest {
        val (composite, repo) = composite()
        val refused = composite.execute(
            call("clear_purchased_items", buildJsonObject { put("reason", "nothing to keep") }.toString()),
        )
        assertTrue(refused.isError)
        // The refusal is a failure result: it carries the stable error prefix.
        assertTrue(refused.contentText.startsWith(ToolSchemas.ERROR_PREFIX + "Refused:"))

        // Same turn, confirm:true: the model confirming itself, not the user.
        val selfConfirmed = composite.execute(
            call(
                "clear_purchased_items",
                buildJsonObject { put("reason", "cleanup"); put("confirm", true) }.toString(),
            ),
        )
        assertTrue(selfConfirmed.isError)
        assertTrue(selfConfirmed.contentText.contains(ToolSchemas.SELF_CONFIRM_REFUSAL))
        assertEquals(0, repo.shoppingItems.value.size)
    }
}
