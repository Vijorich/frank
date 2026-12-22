package app.frank.chatvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.context.ContextSettings
import app.frank.context.ContextSettingsSnapshot
import app.frank.llm.ChatEvent
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import app.frank.nutrition.NutritionRepository
import app.frank.todayNoonIso
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RunnerSafetyTest : ChatTurnHarness() {

    @Test
    fun `memory tools are refused at the executor when the memory block is off`() = runTest {
        val h = connectedHarness()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val contextSettings = ContextSettings(ctx).apply {
            replaceAll(ContextSettingsSnapshot())
            setMemoryContextEnabled(false)
        }
        val runtime = h.runtime(contextSettingsOverride = contextSettings)
        val chat = store.create()
        val call = ToolCall(
            id = "c1",
            function = FunctionCall("remember_fact", """{"fact":"likes oats"}"""),
        )
        val llm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Done("ok", emptyList(), "stop")),
        )
        val vm = chatVmOver(h.manager(store, this, llm, runtimeOverride = runtime), chat.id)
        vm.sendAndWait("remember that")

        val toolMsg = store.get(chat.id)!!.messages.first { it.role == "tool" }
        assertTrue(toolMsg.isError)
        assertTrue(toolMsg.text.contains("Unknown tool"))
        assertTrue(runtime.nutritionRepo.memory.value.isEmpty())
    }

    @Test
    fun `runner confirmation requires the next user turn even if the same turn retries`() = runTest {
        val h = connectedHarness()
        val runtime = h.runtime()
        runtime.nutritionRepo.logMeal(
            NutritionRepository.MealFields(
                description = "Oats",
                mealType = "breakfast",
                calories = 300.0,
                proteinG = 10.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            todayNoonIso(),
            "k1",
        )
        val mealId = runtime.nutritionRepo.meals.value.single().id
        val unconfirmed = buildJsonObject { put("id", mealId) }.toString()
        val confirmed = buildJsonObject { put("id", mealId); put("confirm", true) }.toString()
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Done(
                    "",
                    listOf(ToolCall("c1", function = FunctionCall("delete_meal", unconfirmed))),
                    "tool_calls",
                ),
            ),
            listOf(
                ChatEvent.Done(
                    "",
                    listOf(ToolCall("c2", function = FunctionCall("delete_meal", confirmed))),
                    "tool_calls",
                ),
            ),
            listOf(ChatEvent.Done("waiting", emptyList(), "stop")),
            listOf(
                ChatEvent.Done(
                    "",
                    listOf(ToolCall("c3", function = FunctionCall("delete_meal", confirmed))),
                    "tool_calls",
                ),
            ),
            listOf(ChatEvent.Done("deleted", emptyList(), "stop")),
        )
        val vm = chatVmOver(h.manager(store, this, llm, runtimeOverride = runtime), chat.id)

        vm.sendAndWait("delete it")
        val toolResults = store.get(chat.id)!!.messages.filter { it.role == "tool" }
        assertEquals(2, toolResults.size)
        assertTrue(toolResults.all { it.isError })
        assertTrue(toolResults[1].text.contains("Refused:"))
        assertEquals(1, runtime.nutritionRepo.meals.value.size)

        vm.sendAndWait("yes, confirm")
        assertTrue(runtime.nutritionRepo.meals.value.isEmpty())
    }
}
