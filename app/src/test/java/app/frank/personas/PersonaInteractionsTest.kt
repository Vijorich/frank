package app.frank.personas

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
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
class PersonaInteractionsTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo(): PersonaRepository =
        PersonaRepository(TestStores.personas(TestDb.inMemory()))

    private fun addCustom(
        repo: PersonaRepository,
        name: String = "Coach B",
        emoji: String = "🏋"
    ): Persona {
        val p = Persona(name = name, emoji = emoji, systemPrompt = "x")
        repo.store.upsert(p)
        return p
    }

    private class Flags(var added: Boolean = false, var edited: String? = null)

    private fun host(
        repo: PersonaRepository,
        flags: Flags = Flags(),
        editingPersonaId: String? = null,
    ) {
        rule.setContent {
            PersonasScreen(
                onAddPersona = { flags.added = true },
                onEditPersona = { flags.edited = it },
                editingPersonaId = editingPersonaId,
                deps = PersonasScreenDeps(repo),
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `tap selects persona and moves the check anchor`() {
        val repo = repo()
        val default = repo.store.getDefault()
        val custom = addCustom(repo)
        host(repo)
        rule.onNodeWithTag("persona-row-${default.id}").assertIsSelected()
        rule.onNodeWithTag("persona-row-${custom.id}").performClick()
        rule.waitForIdle()
        assertEquals(custom.id, repo.selected.value)
        rule.onNodeWithTag("persona-row-${custom.id}").assertIsSelected()
        rule.onNodeWithTag("persona-row-${default.id}").assertIsNotSelected()
    }

    @Test
    fun `selection is shown by the anchor only, never by explanatory text`() {
        val repo = repo()
        val custom = addCustom(repo)
        repo.select(custom.id)
        host(repo)
        rule.onNodeWithTag("persona-row-${custom.id}").assertIsSelected()
        rule.onNodeWithText("Use for new chats").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h800dp")
    fun `expanded list selects the editor route not the active coach`() {
        val repo = repo()
        val default = repo.store.getDefault()
        val custom = addCustom(repo)
        repo.select(default.id)
        rule.setContent {
            CompositionLocalProvider(LocalWidthClass provides WidthClass.EXPANDED) {
                PersonasScreen(
                    onEditPersona = {},
                    editingPersonaId = custom.id,
                    deps = PersonasScreenDeps(repo),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("persona-row-${custom.id}").assertIsSelected()
        rule.onNodeWithTag("persona-row-${default.id}").assertIsNotSelected()
    }

    @Test
    fun `long-press opens menu and edit triggers callback`() {
        val repo = repo()
        val custom = addCustom(repo, name = "Coach C", emoji = "🚴")
        val before = repo.selected.value
        val flags = Flags()
        host(repo, flags)
        rule.onNodeWithTag("persona-row-${custom.id}").performTouchInput { longClick() }
        rule.onNodeWithText("Edit").performClick()
        rule.waitForIdle()
        assertEquals(custom.id, flags.edited)
        assertEquals(before, repo.selected.value)
    }

    @Test
    fun `fab triggers add persona`() {
        val repo = repo()
        val flags = Flags()
        host(repo, flags)
        rule.onNodeWithTag("personas-add-fab").performClick()
        rule.waitForIdle()
        assertTrue(flags.added)
    }

    @Test
    fun `delete action opens confirm dialog and removes the persona`() {
        val repo = repo()
        val custom = addCustom(repo, name = "Coach D", emoji = "🥊")
        host(repo)
        rule.onNodeWithTag("persona-row-${custom.id}")
            .performCustomAccessibilityActionWithLabel("Delete")
        rule.waitForIdle()
        rule.onNodeWithText("Delete persona “Coach D”?").assertExists()
        rule.onNodeWithText("Delete").performClick()
        // The delete runs off-main (PersonaStore persists under a lock); await it.
        rule.waitUntil(timeoutMillis = 5_000) { repo.personas.value.none { it.id == custom.id } }
        assertFalse(repo.personas.value.any { it.id == custom.id })
    }

    @Test
    fun `deleting the selected persona reselects the default`() {
        val repo = repo()
        val default = repo.store.getDefault()
        val custom = addCustom(repo, name = "Coach E", emoji = "🥋")
        repo.select(custom.id)
        host(repo)
        rule.onNodeWithTag("persona-row-${custom.id}")
            .performCustomAccessibilityActionWithLabel("Delete")
        rule.waitForIdle()
        rule.onNodeWithText("Delete persona “Coach E”?").assertExists()
        rule.onNodeWithText("Delete").performClick()
        // The delete runs off-main (PersonaStore persists under a lock); await it.
        rule.waitUntil(timeoutMillis = 5_000) { repo.personas.value.none { it.id == custom.id } }
        // waitUntil polls without pumping the paused main looper, so the coroutine's
        // Main-side continuation (the reselect) needs an explicit idle to run.
        val deadline = System.currentTimeMillis() + 5_000
        while (repo.selected.value != default.id && System.currentTimeMillis() < deadline) {
            rule.waitForIdle()
            Thread.sleep(20)
        }
        assertEquals(default.id, repo.selected.value)
    }

    @Test
    fun `default persona offers edit but not delete`() {
        val repo = repo()
        val default = repo.store.getDefault()
        host(repo)
        val node = rule.onNodeWithTag("persona-row-${default.id}").fetchSemanticsNode()
        val labels = if (node.config.contains(SemanticsActions.CustomActions)) {
            node.config[SemanticsActions.CustomActions].map { it.label }
        } else {
            emptyList()
        }
        assertTrue("Edit" in labels)
        assertFalse("Delete" in labels)
    }
}
