package app.frank.tools

import app.frank.chatvm.ToolResultData
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionToolExecutor
import app.frank.nutrition.WidgetsDisplayPort
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The destructive-confirmation gate: any destructive call is refused in the turn it
 *  is proposed (even if it carries confirm:true), recorded as pending, and only the
 *  NEXT user turn ([onUserTurnStart]) makes confirmation of that exact call
 *  admissible. A turn that already refused a call refuses confirm:true for the rest
 *  of the turn. */
@RunWith(RobolectricTestRunner::class)
class ToolConfirmationGateTest {

    @get:Rule
    val tmp = TemporaryFolder()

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
        args: String
    ): ToolResultData =
        exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args)))

    /** Logs one waist measurement and returns its id: a manual (non-Health-Connect)
     *  metric, so delete_measurement accepts it. */
    private suspend fun waistId(exec: NutritionToolExecutor, store: NutritionRepository): String {
        val logged = run(
            exec,
            "log_measurement",
            buildJsonObject {
                put("metric", "waist"); put("value", 83.0); put("unit", "cm")
            }.toString(),
        )
        assertFalse(logged.contentText, logged.isError)
        return store.measurements.value.single().id
    }

    @Test
    fun `confirm after a refusal in the same turn is rejected`() = runTest {
        val store = TestRepos.nutrition()
        val exec = executor(store)
        ToolConfirmationGate.onUserTurnStart()
        val id = waistId(exec, store)

        val refused = run(exec, "delete_measurement", buildJsonObject { put("id", id) }.toString())
        assertTrue(refused.isError)

        // The very next round, same turn: confirm:true must NOT slip through.
        val selfConfirmed = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", id); put("confirm", true) }.toString(),
        )
        assertTrue(selfConfirmed.isError)
        assertTrue(selfConfirmed.contentText.contains(ToolSchemas.SELF_CONFIRM_REFUSAL))
        assertEquals(1, store.measurements.value.size)
    }

    @Test
    fun `a refusal blocks confirmation of a different tool too`() = runTest {
        val store = TestRepos.nutrition()
        val exec = executor(store)
        ToolConfirmationGate.onUserTurnStart()
        val id = waistId(exec, store)

        // One refused destructive call, then a confirm:true for a DIFFERENT destructive
        // tool in the same turn. The refusal is turn-wide, so this is the model
        // confirming itself through another tool: it must not reach the tool (a per-tool
        // scope would let delete_water run and answer "entry not found" instead).
        assertTrue(
            run(exec, "delete_measurement", buildJsonObject { put("id", id) }.toString()).isError
        )
        val otherTool = run(
            exec,
            "delete_water",
            buildJsonObject { put("id", "no-such-water"); put("confirm", true) }.toString(),
        )
        assertTrue(otherTool.isError)
        assertTrue(otherTool.contentText.contains(ToolSchemas.SELF_CONFIRM_REFUSAL))
        assertEquals(1, store.measurements.value.size)
    }

    @Test
    fun `a new user turn makes confirmation admissible again`() = runTest {
        val store = TestRepos.nutrition()
        val exec = executor(store)
        ToolConfirmationGate.onUserTurnStart()
        val id = waistId(exec, store)

        assertTrue(
            run(exec, "delete_measurement", buildJsonObject { put("id", id) }.toString()).isError
        )
        ToolConfirmationGate.onUserTurnStart()
        val ok = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", id); put("confirm", true) }.toString()
        )
        assertTrue(ok.contentText, !ok.isError)
        assertEquals("Measurement entry deleted (id: $id).", ok.contentText)
    }

    @Test
    fun `a direct confirm without a prior request is refused until the next user turn`() = runTest {
        val store = TestRepos.nutrition()
        val exec = executor(store)
        ToolConfirmationGate.onUserTurnStart()
        val id = waistId(exec, store)

        // A prompt-injected model cannot skip the request and self-confirm on the
        // first call: the gate refuses and records the request as pending.
        val refused = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", id); put("confirm", true) }.toString()
        )
        assertTrue(refused.isError)
        assertTrue(refused.contentText.contains(ToolSchemas.SELF_CONFIRM_REFUSAL))
        assertEquals(1, store.measurements.value.size)

        // Only the next user turn may confirm the exact same call.
        ToolConfirmationGate.onUserTurnStart()
        val ok = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", id); put("confirm", true) }.toString()
        )
        assertTrue(ok.contentText, !ok.isError)
        assertEquals(0, store.measurements.value.size)
    }

    @Test
    fun `confirmation must match the exact previously requested arguments`() = runTest {
        val store = TestRepos.nutrition()
        val exec = executor(store)
        ToolConfirmationGate.onUserTurnStart()
        val id = waistId(exec, store)

        assertTrue(
            run(exec, "delete_measurement", buildJsonObject { put("id", id) }.toString()).isError
        )
        ToolConfirmationGate.onUserTurnStart()
        val wrong = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", "other-id"); put("confirm", true) }.toString()
        )
        assertTrue(wrong.isError)
        assertTrue(wrong.contentText.contains(ToolSchemas.SELF_CONFIRM_REFUSAL))
        assertEquals(1, store.measurements.value.size)

        // A mismatch poisons that turn; a fresh request + user turn is required.
        ToolConfirmationGate.onUserTurnStart()
        assertTrue(
            run(
                exec,
                "delete_measurement",
                buildJsonObject { put("id", id); put("confirm", true) }.toString()
            ).isError
        )
        ToolConfirmationGate.onUserTurnStart()
        val ok = run(
            exec,
            "delete_measurement",
            buildJsonObject { put("id", id); put("confirm", true) }.toString()
        )
        assertTrue(ok.contentText, !ok.isError)
        assertEquals(0, store.measurements.value.size)
    }
}
