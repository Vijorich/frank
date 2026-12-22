package app.frank.chat

import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSuggestionsTest {

    @Test
    fun `breakfast prompt before 11 and no meal prompt for logged days`() {
        val morning = chatSuggestionSpecs(emptyList(), hour = 8, hasMealsToday = false, hasWeightThisWeek = true)
        assertTrue(morning.any { it is ChatSuggestion.Prompt && it.resId == R.string.suggestion_breakfast })

        val logged = chatSuggestionSpecs(emptyList(), hour = 8, hasMealsToday = true, hasWeightThisWeek = true)
        assertTrue(logged.any { it is ChatSuggestion.Prompt && it.resId == R.string.suggestion_eat })
    }

    @Test
    fun `weight prompt appears only when the week has no weight`() {
        val missing = chatSuggestionSpecs(emptyList(), hour = 12, hasMealsToday = true, hasWeightThisWeek = false)
        assertTrue(missing.any { it is ChatSuggestion.Prompt && it.resId == R.string.suggestion_weight })

        val present = chatSuggestionSpecs(emptyList(), hour = 12, hasMealsToday = true, hasWeightThisWeek = true)
        assertTrue(present.none { it is ChatSuggestion.Prompt && it.resId == R.string.suggestion_weight })
    }

    @Test
    fun `custom suggestions replace defaults and keep the photo action`() {
        val result = chatSuggestionSpecs(listOf("Alpha", "Beta"), 9, false, false)
        assertEquals(3, result.size)
        assertEquals("Alpha", (result[0] as ChatSuggestion.Text).text)
        assertEquals("Beta", (result[1] as ChatSuggestion.Text).text)
        assertTrue(result.last().photo)
    }
}
