package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class JournalToolsTest {

    private fun executor(): Pair<HouseholdToolExecutor, HouseholdRepository> {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val repo = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        return HouseholdToolExecutor(repo) to repo
    }

    private fun call(name: String, args: String = "{}") =
        ToolCall(id = "t1", function = FunctionCall(name, args))

    @Test
    fun `get_recent_changes lists the newest first with what, when and reason`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        repo.addItem(
            "Молоко",
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            atIso = "2026-09-02T10:00:00Z",
        )
        repo.addItem("Хлеб", atIso = "2026-09-02T10:05:00Z")

        val res = executor.execute(call("get_recent_changes"))
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("Recent changes (2, newest first"))
        assertTrue(res.contentText.contains("1. Added «Хлеб» to the Shopping list"))
        assertTrue(res.contentText.contains("2. Added «Молоко» to the Shopping list"))
        assertTrue(res.contentText.contains("reason: out of milk"))
        assertTrue(res.contentText.contains("by coach"))
        assertTrue(res.contentText.contains("session-scoped"))
    }

    @Test
    fun `get_recent_changes honours its limit`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        repo.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        repo.addItem("Хлеб", atIso = "2026-09-02T10:05:00Z")

        val res = executor.execute(
            call("get_recent_changes", buildJsonObject { put("limit", 1) }.toString()),
        )
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("Recent changes (1, newest first"))
        assertTrue(res.contentText.contains("Хлеб"))
        assertFalse(res.contentText.contains("Молоко"))
    }

    @Test
    fun `get_recent_changes on an empty journal says it is session-scoped`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, _) = executor()
        val res = executor.execute(call("get_recent_changes"))
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("No changes in this app session"))
        assertTrue(res.contentText.contains("session-scoped"))
    }

    @Test
    fun `undo_recent_change rolls back only the newest entry`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        repo.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        repo.addItem("Хлеб", atIso = "2026-09-02T10:05:00Z")

        val res = executor.execute(call("undo_recent_change"))
        assertFalse(res.isError)
        assertEquals("Undid: Added «Хлеб» to the Shopping list.", res.contentText)
        assertEquals(listOf("Молоко"), repo.shoppingItems.value.map { repo.productById(it.productId)!!.name })
        assertEquals(1, repo.journal.value.size)
    }

    @Test
    fun `undo_recent_change restores a cleared plan slot`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, repo) = executor()
        val recipe = repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
        ).recipe
        repo.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id)
        repo.clearPlanSlot("2026-09-03", MealSlot.BREAKFAST)
        assertTrue(repo.planFor("2026-09-03").isEmpty())

        val res = executor.execute(call("undo_recent_change"))
        assertFalse(res.isError)
        assertEquals(
            "Undid: Cleared 2026-09-03 breakfast («Омлет»).",
            res.contentText,
        )
        assertEquals(1, repo.planFor("2026-09-03").size)
    }

    @Test
    fun `undo_recent_change with an empty journal says there is nothing to undo`() = runTest {
        ToolConfirmationGate.onUserTurnStart()
        val (executor, _) = executor()
        val res = executor.execute(call("undo_recent_change"))
        assertFalse(res.isError)
        assertTrue(res.contentText.contains("Nothing to undo"))
        assertTrue(res.contentText.contains("session-scoped"))
    }
}
