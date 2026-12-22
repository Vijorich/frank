package app.frank.chat

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EmptyChatStateUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context
        get() = ApplicationProvider.getApplicationContext()

    private val suggestions: List<String> by lazy {
        DEFAULT_SUGGESTIONS.map { ctx.getString(it.resId) }
    }

    @Test
    fun `renders suggestion buttons`() {
        rule.setContent { EmptyChatState(onSuggestion = {}, onPickPhoto = {}) }
        suggestions.forEach { rule.onNodeWithText(it).assertExists() }
        assertEquals(3, suggestions.size)
    }

    @Test
    fun `button tap fires suggestion with button text`() {
        val tapped = mutableListOf<String>()
        rule.setContent { EmptyChatState(onSuggestion = { tapped += it }, onPickPhoto = {}) }
        rule.onNodeWithTag("suggestionButton0").performClick()
        assertEquals(listOf("What should I eat today?"), tapped)
        rule.onNodeWithTag("suggestionButton2").performClick()
        assertEquals("How much water do I need?", tapped.last())
    }

    @Test
    fun `the photo suggestion opens the picker instead of sending text`() {
        val tapped = mutableListOf<String>()
        var picked = 0
        rule.setContent {
            EmptyChatState(onSuggestion = { tapped += it }, onPickPhoto = { picked++ })
        }
        rule.onNodeWithTag("suggestionButton1").performClick()
        assertEquals(0, tapped.size)
        assertEquals(1, picked)
    }

    @Test
    fun `all button tags resolve`() {
        rule.setContent { EmptyChatState(onSuggestion = {}, onPickPhoto = {}) }
        suggestions.forEachIndexed { i, text ->
            rule.onNodeWithTag("suggestionButton$i").assertExists()
            rule.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun `empty chat asks how it can help`() {
        rule.setContent { EmptyChatState(onSuggestion = {}, onPickPhoto = {}) }
        rule.onNodeWithText(ctx.getString(R.string.chat_empty_title)).assertExists()
    }
}
