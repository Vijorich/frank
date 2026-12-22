package app.frank.householdui

import androidx.compose.material3.SnackbarHost
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.ChangeJournalEntry
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.RecipeDraft
import app.frank.ui.ScreenSnackbar
import app.frank.ui.rememberScreenSnackbar
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import java.nio.file.Files
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HouseholdUndoTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo(): HouseholdRepository {
        val dir = Files.createTempDirectory("household-undo").toFile()
        return HouseholdRepository(
            TestStores.household(TestDb.forDir(dir)),
            zone = { ZoneId.of("UTC") })
    }

    /** A recipe planned for tomorrow, returning the journal mark before the next write. */
    private fun planned(r: HouseholdRepository): Long {
        val recipeId = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0), IngredientInput("Масло", 10.0, "g")),
                steps = listOf("Жарить."),
            ),
        ).recipe.id
        val date = java.time.LocalDate.now(ZoneId.of("UTC")).plusDays(1).toString()
        r.setPlanSlot(date, MealSlot.BREAKFAST, recipeId = recipeId)
        return journalMark(r)
    }

    @Test
    fun `journal mark tracks the newest entry and finds the first after it`() {
        val r = repo()
        val mark = journalMark(r)
        assertNull("no new entries after a fresh mark", firstEntryAfter(r, mark))

        r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
        )
        val afterSeed = journalMark(r)
        assertTrue("seeding wrote journal entries", afterSeed > mark)
        assertNull(firstEntryAfter(r, afterSeed))
    }

    @Test
    fun `rolling back to the first new entry reverts a whole multi-item stock-up`() {
        val r = repo()
        val mark = planned(r)
        val shoppingBefore = r.shoppingItems.value
        val journalBefore = r.journal.value.map { it.seq }

        val result = r.addPlanNeedsToShoppingList(actor = HouseholdActor.USER)
        assertEquals(2, result.newCount + result.mergedCount)
        assertTrue(r.shoppingItems.value.size > shoppingBefore.size)

        val firstNew = firstEntryAfter(r, mark)
        assertNotNull(firstNew)
        runBlocking { r.rollbackTo(firstNew!!.id) }

        assertEquals(
            shoppingBefore.map { it.id to it.quantity },
            r.shoppingItems.value.map { it.id to it.quantity })
        assertEquals(journalBefore, r.journal.value.map { it.seq })
    }

    @Test
    fun `rollbackRange spares a coach write that landed after the announced action`() {
        val r = repo()
        val mark = planned(r)
        val journalBefore = r.journal.value.map { it.seq }
        r.addPlanNeedsToShoppingList(actor = HouseholdActor.USER)
        val marks = JournalMarks(mark, journalMark(r))

        // The undo snackbar is on screen: a concurrent coach write lands in that window.
        val coach = r.addItem(
            "Молоко",
            quantity = 1.0,
            unit = "l",
            actor = HouseholdActor.COACH,
            reason = "ran out"
        )
        val coachSeq = r.journal.value.last().seq

        val result = runBlocking { r.rollbackRange(marks.before, marks.after) }
        assertTrue(result is HouseholdRepository.RollbackResult.RolledBack)
        assertEquals(listOf(coach.item.id), r.shoppingItems.value.map { it.id })
        assertEquals(journalBefore + coachSeq, r.journal.value.map { it.seq })
    }

    @Test
    fun `rollbackRange with an evicted window is reported, not thrown`() {
        val r = repo()
        r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        assertEquals(
            HouseholdRepository.RollbackResult.BeyondWindow,
            runBlocking { r.rollbackRange(0L, 0L) },
        )
        assertEquals(1, r.shoppingItems.value.size)
    }

    @Test
    fun `rollback of an entry outside the retained window is reported, not thrown`() {
        val r = repo()
        r.addItem("Молоко", quantity = 1.0, unit = "l")
        assertEquals(
            HouseholdRepository.RollbackResult.BeyondWindow,
            runBlocking { r.rollbackTo("no-such-entry-id") },
        )
    }

    @Test
    fun `the offered snackbar undo rolls the batch back and spares a later coach write`() {
        val r = repo()
        var snackbar: ScreenSnackbar? = null
        rule.setContent {
            val s = rememberScreenSnackbar()
            snackbar = s
            SnackbarHost(s.host)
        }
        rule.waitForIdle()

        val mark = planned(r)
        r.addPlanNeedsToShoppingList(actor = HouseholdActor.USER)
        val marks = JournalMarks(mark, journalMark(r))
        val coach = r.addItem(
            "Молоко",
            quantity = 1.0,
            unit = "l",
            actor = HouseholdActor.COACH,
            reason = "ran out"
        )
        val coachSeq = r.journal.value.last().seq
        var rollbackSucceeded = false
        offerJournalUndo(
            snackbar!!, r, marks, "Change saved", "Undo", "Nothing was undone",
            onSuccess = { rollbackSucceeded = true },
        )

        rule.waitUntil(timeoutMillis = 5_000) { snackbar.host.currentSnackbarData != null }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { r.shoppingItems.value.size == 1 }
        assertEquals(listOf(coach.item.id), r.shoppingItems.value.map { it.id })
        assertEquals(coachSeq, r.journal.value.last().seq)
        rule.waitUntil(timeoutMillis = 5_000) { rollbackSucceeded }
        assertTrue(rollbackSucceeded)
    }

    @Test
    fun `an undo whose window left the journal is surfaced on the snackbar`() {
        val r = repo()
        var snackbar: ScreenSnackbar? = null
        rule.setContent {
            val s = rememberScreenSnackbar()
            snackbar = s
            SnackbarHost(s.host)
        }
        rule.waitForIdle()

        val mark = journalMark(r)
        r.addItem("Молоко", quantity = 1.0, unit = "l")
        val marks = JournalMarks(mark, journalMark(r))
        offerJournalUndo(snackbar!!, r, marks, "Change saved", "Undo", "Nothing was undone")
        rule.waitUntil(timeoutMillis = 5_000) { snackbar.host.currentSnackbarData != null }

        // The journal window rolled past the offered entries before the user tapped.
        repeat(1005) { i -> r.addItem("product-$i") }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            snackbar.host.currentSnackbarData?.visuals?.message == "Nothing was undone"
        }
        assertNotNull(r.shoppingItems.value.firstOrNull { r.productById(it.productId)?.name == "Молоко" })
    }

    @Test
    fun `a failed undo commit is reported on the snackbar instead of thrown into the UI coroutine`() {
        val dir = Files.createTempDirectory("household-undo-fail").toFile()
        val armed = AtomicBoolean(false)
        val store = TestStores.household(
            TestDb.forDir(dir),
            faultInjector = { if (armed.get()) throw IOException("disk full (injected)") },
        )
        val r = HouseholdRepository(store, zone = { ZoneId.of("UTC") })
        var snackbar: ScreenSnackbar? = null
        rule.setContent {
            val s = rememberScreenSnackbar()
            snackbar = s
            SnackbarHost(s.host)
        }
        rule.waitForIdle()

        val mark = journalMark(r)
        r.addItem("Молоко", quantity = 1.0, unit = "l")
        val marks = JournalMarks(mark, journalMark(r))
        val itemsBefore = r.shoppingItems.value
        val journalBefore = r.journal.value

        var rollbackSucceeded = false
        armed.set(true)
        offerJournalUndo(
            snackbar!!, r, marks, "Change saved", "Undo", "Nothing was undone",
            onSuccess = { rollbackSucceeded = true },
        )
        rule.waitUntil(timeoutMillis = 5_000) { snackbar.host.currentSnackbarData != null }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            snackbar.host.currentSnackbarData?.visuals?.message == "Nothing was undone"
        }

        assertEquals(itemsBefore, r.shoppingItems.value)
        assertEquals(journalBefore, r.journal.value)
        assertFalse(rollbackSucceeded)
    }
}

/** Test probe mirroring JournalMarks: the first journal entry appended after [markBefore]. */
internal fun firstEntryAfter(repo: HouseholdRepository, markBefore: Long): ChangeJournalEntry? =
    repo.journal.value.filter { it.seq > markBefore }.minByOrNull { it.seq }
