package app.frank.personas

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitUntil
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@OptIn(ExperimentalTestApi::class)
class PersonaEditScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun host(personaId: String?) {
        val repo = PersonaRepository(TestStores.personas(TestDb.inMemory()))
        rule.setContent {
            PersonaEditScreen(
                personaId = personaId,
                onBack = {},
                deps = PersonaEditScreenDeps(repo),
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `fresh new persona shows no name error`() {
        host(personaId = null)
        assertFalse(
            rule.onNodeWithTag("personaNameField").fetchSemanticsNode()
                .config.contains(SemanticsProperties.Error),
        )
    }

    @Test
    fun `whitespace-only name shows the error`() {
        host(personaId = null)
        rule.onNodeWithTag("personaNameField").performTextInput("   ")
        rule.waitForIdle()
        assertEquals(
            "Name can't be blank",
            rule.onNodeWithTag("personaNameField").fetchSemanticsNode()
                .config[SemanticsProperties.Error],
        )
    }

    @Test
    fun `save bar exists only while there are unsaved changes`() {
        host(personaId = null)
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
        rule.onNodeWithTag("personaNameField").performTextInput("Coach")
        rule.waitForIdle()
        rule.onNodeWithTag("dirtySaveBar").assertExists()
    }

    @Test
    fun `save bar commits the persona and exits`() {
        val repo = PersonaRepository(TestStores.personas(TestDb.inMemory()))
        var backed = false
        rule.setContent {
            PersonaEditScreen(
                personaId = null,
                onBack = { backed = true },
                deps = PersonaEditScreenDeps(repo),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("personaNameField").performTextInput("Coach Bar")
        rule.waitForIdle()
        rule.onNodeWithTag("dirtySaveBar").performClick()
        // The save pipeline hops Main (viewModelScope) → IO (Room write) → effects
        // channel → the shell's LaunchedEffect collector on Main. waitUntil only
        // advances the compose test clock; it never drains Dispatchers.Main (the
        // Robolectric looper), so pump idle between polls or the chain stalls
        // right after the click.
        awaitUntil("persona save commits and onBack fires") {
            rule.waitForIdle()
            backed
        }
        assertTrue(repo.personas.value.any { it.name == "Coach Bar" })
    }

    @Test
    fun `guide button opens the persona prompt guide`() {
        host(personaId = null)
        rule.onNodeWithTag("personaGuideButton").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("personaGuideDialog").assertExists()
        rule.onNodeWithText("How to write a persona prompt", substring = true).assertExists()
        rule.onNodeWithText("What to avoid", substring = true).assertExists()
    }

    @Test
    fun `default persona editor is read-only and has no save bar`() {
        val repo = PersonaRepository(TestStores.personas(TestDb.inMemory()))
        runBlocking { repo.store.awaitReady() }
        rule.setContent {
            PersonaEditScreen(
                personaId = repo.store.getDefault().id,
                onBack = {},
                deps = PersonaEditScreenDeps(repo),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("personaNameField").assertIsNotEnabled()
        // The prompt stays enabled so the long default prompt can scroll; readOnly
        // prevents editing (asserted in the next test).
        rule.onNodeWithTag("personaPromptField").assertIsEnabled()
        rule.onNodeWithTag("personaEmojiPicker").assertIsNotEnabled()
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
    }

    @Test
    fun `default persona prompt is enabled read-only and scrollable`() {
        val repo = PersonaRepository(TestStores.personas(TestDb.inMemory()))
        runBlocking { repo.store.awaitReady() }
        rule.setContent {
            PersonaEditScreen(
                personaId = repo.store.getDefault().id,
                onBack = {},
                deps = PersonaEditScreenDeps(repo),
            )
        }
        rule.waitForIdle()
        val prompt = rule.onNodeWithTag("personaPromptField")
        prompt.assertIsEnabled()
        // The field is enabled for scrolling but lacks the SetText semantics action,
        // so readOnly is honored (typing through the test framework is rejected).
        assertFalse(
            prompt.fetchSemanticsNode().config.contains(SemanticsActions.SetText)
        )

        // Scrollable: a swipe-up gesture must not crash and the field must remain usable.
        prompt.performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -500f))
            up()
        }
        rule.waitForIdle()
        prompt.assertIsEnabled()
    }

    @Test
    fun `emoji picker updates the emoji and reveals the save bar`() {
        host(personaId = null)
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
        rule.onNodeWithTag("personaEmojiPicker").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("personaEmojiOption-🦁").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("personaEmojiPicker").assertExists()
        rule.onNodeWithTag("dirtySaveBar").assertExists()
    }
}
