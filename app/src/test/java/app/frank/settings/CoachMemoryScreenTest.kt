package app.frank.settings

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.nutrition.NutritionRepository
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CoachMemoryScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun deps(): CoachMemoryScreenDeps {
        val db = TestDb.inMemory()
        return CoachMemoryScreenDeps(
            NutritionRepository(TestStores.nutrition(db)),
        )
    }

    @Test
    fun `memory screen shows the empty state`() {
        rule.setContent { FrankTheme { CoachMemoryScreen(onBack = {}, deps = deps()) } }
        rule.waitForIdle()
        rule.onNodeWithText("Coach memory").assertExists()
        rule.onNodeWithText("Nothing stored yet", substring = true).assertExists()
    }

    @Test
    fun `stored facts render as rows`() {
        val d = deps()
        d.nutritionRepo.addMemory("Loves salmon", createdByUser = true)
        rule.setContent { FrankTheme { CoachMemoryScreen(onBack = {}, deps = d) } }
        rule.waitForIdle()
        rule.onNodeWithText("Loves salmon").assertExists()
        rule.onNodeWithText("You", substring = true).assertExists()
    }

    @Test
    fun `add button opens the dialog and saving stores the fact`() {
        val d = deps()
        rule.setContent { FrankTheme { CoachMemoryScreen(onBack = {}, deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("memoryAddButton").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("Runs at dawn")
        rule.onNodeWithText("Save").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.nutritionRepo.memory.value.isNotEmpty() }
        assertEquals("Runs at dawn", d.nutritionRepo.memory.value.single().text)
    }

    @Test
    fun `memory screen warns when only some facts reach the prompt`() {
        val d = deps()
        repeat(60) { d.nutritionRepo.addMemory("Fact $it", createdByUser = true) }
        rule.setContent { FrankTheme { CoachMemoryScreen(onBack = {}, deps = d) } }
        rule.waitForIdle()
        rule.onNodeWithTag("memoryPromptLimited").assertExists()
        rule.onNodeWithText("Only the newest 50 of 60 facts reach the coach prompt.").assertExists()
    }

    @Test
    fun `delete undo restores the exact original entry`() {
        val d = deps()
        val original = d.nutritionRepo.addMemory("Loves salmon", createdByUser = false).entry
        rule.setContent { FrankTheme { CoachMemoryScreen(onBack = {}, deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("memory-row-${original.id}").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { d.nutritionRepo.memory.value.isEmpty() }

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { d.nutritionRepo.memory.value.isNotEmpty() }
        assertEquals(listOf(original), d.nutritionRepo.memory.value)
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `deleting a memory moves the next row through an intermediate frame`() {
        val d = deps()
        val first = d.nutritionRepo.addMemory("Loves salmon", createdByUser = true)
        val second = d.nutritionRepo.addMemory("Runs at dawn", createdByUser = true)
        rule.setContent { FrankTheme { CoachMemoryScreen(onBack = {}, deps = d) } }
        rule.waitForIdle()

        val ordered = listOf(first.entry.id, second.entry.id)
            .associateWith { rule.onNodeWithTag("memory-row-$it").fetchSemanticsNode().boundsInRoot.top }
            .entries
            .sortedBy { it.value }
        val deleted = ordered.first().key
        val survivor = ordered.last().key
        val survivorTop = ordered.last().value

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.runOnIdle { d.nutritionRepo.deleteMemory(deleted) }
            sampleTop("memory-row-$survivor")
        } finally {
            rule.mainClock.autoAdvance = true
        }
        val settled = tops.last()
        assertTrue(
            "the surviving fact must move up (start=$survivorTop settled=$settled)",
            settled < survivorTop - 1f,
        )
        assertTrue(
            "the row must move through an intermediate frame (samples=$tops)",
            tops.any { it > settled + 0.5f && it < survivorTop - 0.5f },
        )
        assertEquals(1, d.nutritionRepo.memory.value.size)
        rule.onNodeWithTag("memory-row-$deleted").assertDoesNotExist()

        // Restoring the fact brings a row back under the same list contract.
        val deletedText = if (deleted == first.entry.id) "Loves salmon" else "Runs at dawn"
        val restored = d.nutritionRepo.addMemory(deletedText, createdByUser = true)
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("memory-row-${restored.entry.id}").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
