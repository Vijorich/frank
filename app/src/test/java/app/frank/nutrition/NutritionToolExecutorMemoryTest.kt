package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.tools.ToolConfirmationGate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NutritionToolExecutorMemoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repo(): NutritionRepository =
        TestRepos.nutrition()

    private fun executor(store: NutritionRepository) = NutritionToolExecutor(
        repo = store,
        widgets = object : WidgetsDisplayPort {
            override fun isEnabled(): Boolean = false
            override fun setEnabled(on: Boolean) {}
        },
        exportDir = tmp.newFolder(),
    )

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: kotlinx.serialization.json.JsonObject
    ): ToolResultData {
        return exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args.toString())))
    }

    @Test
    fun `remember_fact stores a fact and dedups the replay`() = runTest {
        val store = repo()
        val exec = executor(store)
        val first = run(exec, "remember_fact", buildJsonObject { put("fact", "likes oats") })
        assertFalse(first.isError)
        assertTrue(first.contentText.startsWith("Remembered (id: "))
        val entry = store.memory.value.single()
        assertEquals("likes oats", entry.text)

        val replay = run(exec, "remember_fact", buildJsonObject { put("fact", " likes   oats ") })
        assertFalse(replay.isError)
        assertTrue(replay.contentText.startsWith("Already remembered"))
        assertEquals(1, store.memory.value.size)
    }

    @Test
    fun `remember_fact rejects blank and oversized facts`() = runTest {
        val store = repo()
        val exec = executor(store)
        val blank = run(exec, "remember_fact", buildJsonObject { put("fact", "   ") })
        assertTrue(blank.isError)
        val oversized = run(exec, "remember_fact", buildJsonObject { put("fact", "x".repeat(501)) })
        assertTrue(oversized.isError)
        assertEquals(0, store.memory.value.size)
    }

    @Test
    fun `update_fact rewords an entry by full id or short prefix`() = runTest {
        val store = repo()
        val exec = executor(store)
        val entry = store.addMemory("likes oats").entry

        val byPrefix = run(
            exec,
            "update_fact",
            buildJsonObject { put("id", entry.shortId); put("fact", "loves oatmeal") },
        )
        assertFalse(byPrefix.isError)
        assertTrue(byPrefix.contentText.startsWith("Updated (id: ${entry.id})"))
        assertEquals("loves oatmeal", store.memory.value.single().text)
    }

    @Test
    fun `update_fact onto existing text is reported as no-op`() = runTest {
        val store = repo()
        val exec = executor(store)
        val a = store.addMemory("likes oats").entry
        store.addMemory("prefers tea")

        val result = run(
            exec,
            "update_fact",
            buildJsonObject { put("id", a.id); put("fact", "prefers tea") },
        )
        assertFalse(result.isError)
        assertTrue(result.contentText.startsWith("Not updated"))
        assertEquals("likes oats", store.memory.value.first { it.id == a.id }.text)
    }

    @Test
    fun `forget_fact resolves short prefix and unknown ids error out`() = runTest {
        val store = repo()
        val exec = executor(store)
        val entry = store.addMemory("likes oats").entry

        // The confirm gate fires before id resolution, so the unknown-id error only
        // surfaces once the user's confirmation is presented in the next turn.
        ToolConfirmationGate.onUserTurnStart()
        val unknown = run(exec, "forget_fact", buildJsonObject {
            put("id", "zzzzzzzz")
            put("confirm", true)
        })
        assertTrue(unknown.isError)
        ToolConfirmationGate.onUserTurnStart()
        val unknownConfirmed = run(exec, "forget_fact", buildJsonObject {
            put("id", "zzzzzzzz")
            put("confirm", true)
        })
        assertTrue(unknownConfirmed.isError)
        assertTrue(unknownConfirmed.contentText.endsWith("Memory entry not found: zzzzzzzz"))

        // Destructive gate: refused without confirmation (error-tinted refusal, like
        // every registry's destructive tools), deleted with confirm=true on the next turn.
        val refused = run(exec, "forget_fact", buildJsonObject { put("id", entry.shortId) })
        assertTrue(refused.isError)
        assertTrue(refused.contentText.startsWith("Error: Refused:"))
        assertEquals(1, store.memory.value.size)

        // A new user turn is what makes confirm:true admissible again.
        ToolConfirmationGate.onUserTurnStart()
        val ok = run(exec, "forget_fact", buildJsonObject {
            put("id", entry.shortId)
            put("confirm", true)
        })
        assertFalse(ok.isError)
        assertTrue(ok.contentText.startsWith("Forgotten (id: ${entry.id})"))
        assertEquals(0, store.memory.value.size)
    }

    @Test
    fun `list_memories formats entries with ids`() = runTest {
        val store = repo()
        val exec = executor(store)
        val empty = run(exec, "list_memories", buildJsonObject { })
        assertTrue(empty.contentText.contains("no stored memories"))

        val entry = store.addMemory("likes oats").entry
        val listed = run(exec, "list_memories", buildJsonObject { })
        assertTrue(listed.contentText.contains("- [${entry.id}] likes oats"))
    }

    @Test
    fun `list_memories filters by a case-insensitive query`() = runTest {
        val store = repo()
        val exec = executor(store)
        val oats = store.addMemory("likes oats").entry
        store.addMemory("prefers tea")

        val hit = run(exec, "list_memories", buildJsonObject { put("query", "OATS") })
        assertFalse(hit.isError)
        assertTrue(hit.contentText.contains("- [${oats.id}] likes oats"))
        assertFalse(hit.contentText.contains("prefers tea"))

        val miss = run(exec, "list_memories", buildJsonObject { put("query", "sushi") })
        assertFalse(miss.isError)
        assertEquals("No stored memories match \"sushi\".", miss.contentText)
    }

    @Test
    fun `memory descriptions carry mechanics without restating the policy`() = runTest {
        val exec = executor(repo())
        val defs = exec.registry.defs().associateBy { it.function.name }
        val remember = defs.getValue("remember_fact").function.description
        assertFalse(remember.contains("allergies"))
        assertFalse(remember.contains("medical conditions"))
        val properties = defs.getValue("list_memories").function.parameters
            .getValue("properties").jsonObject
        assertTrue(properties.containsKey("query"))
    }
}
