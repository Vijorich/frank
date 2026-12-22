package app.frank.household

import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class HouseholdRepositoryMenuPlanTest {

    private fun repo(): HouseholdRepository {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        return HouseholdRepository(
            TestStores.household(TestDb.forDir(dir)),
            zone = { ZoneId.of("UTC") })
    }

    private fun HouseholdRepository.activeItems() = shoppingItems.value.filter { !it.isPurchased }

    private fun seedOmelet(r: HouseholdRepository): Recipe =
        r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0), IngredientInput("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe

    @Test
    fun `setting a recipe slot plans it and journals the set`() {
        val r = repo()
        val recipe = seedOmelet(r)
        val journaled = r.journal.value.size

        val result = r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id)
        assertFalse(result.unchanged)
        assertNull(result.newProduct)
        assertNull(result.mergeHint)

        val day = r.planFor("2026-09-03")
        assertEquals(1, day.size)
        assertEquals(MealSlot.BREAKFAST, day.single().slot)
        assertEquals(recipe.id, day.single().recipeId)
        assertEquals(MenuPlanSlotStatus.PLANNED, day.single().status)
        assertEquals("Омлет", r.planSlotTitle(day.single()))

        assertEquals(journaled + 1, r.journal.value.size)
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.USER, entry.actor)
        val op = entry.op as ChangeOp.SetPlanSlot
        assertNull(op.before)
        assertEquals("Омлет", op.title)
    }

    @Test
    fun `setting a product slot creates the product with quantity and unit`() {
        val r = repo()
        val result = r.setPlanSlot(
            "2026-09-03",
            MealSlot.SNACK,
            productName = "Йогурт",
            quantity = 2.0,
            unit = "pcs",
        )
        assertNotNull(result.newProduct)
        assertEquals("Йогурт", result.newProduct!!.name)

        val slot = r.planFor("2026-09-03").single()
        assertEquals(result.newProduct.id, slot.productId)
        assertEquals(2.0, slot.quantity, 0.0)
        assertEquals("pcs", slot.unit)
        assertEquals("Йогурт", r.planSlotTitle(slot))
    }

    @Test
    fun `an exact product name reuses the product and a look-alike hints a merge`() {
        val r = repo()
        r.addItem("Молоко", quantity = 1.0, unit = "l", atIso = "2026-09-02T09:00:00Z")

        val exact = r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, productName = "молоко")
        assertNull(exact.newProduct)
        assertNull(exact.mergeHint)

        val alike = r.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "молоко 2.5%")
        assertNotNull(alike.newProduct)
        assertNotNull(alike.mergeHint)
        assertEquals("Молоко", alike.mergeHint!!.name)
    }

    @Test
    fun `a slot needs exactly one content side, a real date and a known recipe`() {
        val r = repo()
        val recipe = seedOmelet(r)
        assertThrows<IllegalArgumentException> {
            r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipe.id, productName = "Каша")
        }
        assertThrows<IllegalArgumentException> {
            r.setPlanSlot("2026-09-03", MealSlot.LUNCH)
        }
        assertThrows<IllegalArgumentException> {
            r.setPlanSlot("tomorrow", MealSlot.LUNCH, productName = "Каша")
        }
        assertThrows<IllegalArgumentException> {
            r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = "no-such-id")
        }
        assertTrue(r.planFor("2026-09-03").isEmpty())
        assertTrue(r.journal.value.all { it.op is ChangeOp.AddRecipe || it.op is ChangeOp.AddItem })
    }

    @Test
    fun `a coach set without a reason is refused`() {
        val r = repo()
        val recipe = seedOmelet(r)
        assertThrows<IllegalArgumentException> {
            r.setPlanSlot(
                "2026-09-03",
                MealSlot.LUNCH,
                recipeId = recipe.id,
                actor = HouseholdActor.COACH
            )
        }
        assertTrue(r.planFor("2026-09-03").isEmpty())
    }

    @Test
    fun `rewriting identical content is a no-op without journaling`() {
        val r = repo()
        val recipe = seedOmelet(r)
        r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipe.id)
        val journaled = r.journal.value.size

        val replay = r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipe.id)
        assertTrue(replay.unchanged)
        assertEquals(journaled, r.journal.value.size)
    }

    @Test
    fun `editing a slot replaces its content and reopens a completed one`() {
        val r = repo()
        val recipe = seedOmelet(r)
        val planned = r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipe.id)
        r.completePlanSlotById(planned.slot.id, atIso = "2026-09-03T13:00:00Z")

        val reopened = r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipe.id)
        assertFalse(reopened.unchanged)
        assertEquals(MenuPlanSlotStatus.PLANNED, reopened.slot.status)

        r.setPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipe.id)
        r.clearPlanSlot("2026-09-03", MealSlot.LUNCH)
        assertTrue(r.planFor("2026-09-03").none { it.slot == MealSlot.LUNCH })
        assertEquals(
            recipe.id,
            r.planFor("2026-09-03").single { it.slot == MealSlot.DINNER }.recipeId
        )
    }

    @Test
    fun `clearing a slot removes it and journals the before-image`() {
        val r = repo()
        seedOmelet(r).let { r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = it.id) }
        val journaled = r.journal.value.size

        val cleared = r.clearPlanSlot("2026-09-03", MealSlot.LUNCH)!!
        assertEquals(MealSlot.LUNCH, cleared.slot)
        assertTrue(r.planFor("2026-09-03").isEmpty())
        assertEquals(journaled + 1, r.journal.value.size)
        val op = r.journal.value.last().op as ChangeOp.ClearPlanSlot
        assertEquals("Омлет", op.title)

        assertNull(r.clearPlanSlot("2026-09-03", MealSlot.LUNCH))
        assertEquals(journaled + 1, r.journal.value.size)
    }

    @Test
    fun `completing a slot closes it as completed — the close-on-add step`() {
        val r = repo()
        seedOmelet(r).let { r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = it.id) }
        val journaled = r.journal.value.size

        val entry = r.planFor("2026-09-03").single { it.slot == MealSlot.BREAKFAST }
        val completed = r.completePlanSlotById(
            entry.id,
            actor = HouseholdActor.COACH,
            reason = "added to the diary",
            atIso = "2026-09-03T08:00:00Z",
        )!!
        assertEquals(MenuPlanSlotStatus.COMPLETED, completed.status)
        assertEquals(journaled + 1, r.journal.value.size)
        val journalEntry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, journalEntry.actor)
        assertEquals("added to the diary", journalEntry.reason)
        val op = journalEntry.op as ChangeOp.SetPlanSlot
        assertEquals(MenuPlanSlotStatus.PLANNED, op.before!!.status)
        assertEquals(MenuPlanSlotStatus.COMPLETED, op.after.status)

        val again = r.completePlanSlotById(entry.id)
        assertEquals(MenuPlanSlotStatus.COMPLETED, again!!.status)
        assertEquals(journaled + 1, r.journal.value.size)

        assertNull(r.completePlanSlotById("missing"))
    }

    @Test
    fun `planFor scopes to one day and getPlan reads a window in order`() {
        val r = repo()
        val recipe = seedOmelet(r)
        r.setPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipe.id)
        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id)
        r.setPlanSlot("2026-09-04", MealSlot.LUNCH, productName = "Каша")

        assertEquals(
            listOf(MealSlot.BREAKFAST, MealSlot.DINNER),
            r.planFor("2026-09-03").map { it.slot },
        )
        assertEquals(listOf(MealSlot.LUNCH), r.planFor("2026-09-04").map { it.slot })
        assertTrue(r.planFor("2026-09-05").isEmpty())

        val window = r.getPlan(startDateIso = "2026-09-03", endDateIso = "2026-09-04")
        assertEquals(3, window.size)
        assertEquals("2026-09-03", window[0].date)
        assertEquals(MealSlot.BREAKFAST, window[0].slot)
        assertEquals("2026-09-04", window[2].date)
    }

    @Test
    fun `plan needs marks ingredients already on the shopping list`() {
        val r = repo()
        r.addItem("Яйца", quantity = 2.0, atIso = "2026-09-02T09:00:00Z")
        val recipe = seedOmelet(r)
        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id)

        val needed = r.computePlanNeeds(startDateIso = "2026-09-03", endDateIso = "2026-09-03")
        assertEquals(2, needed.size)
        val eggs = needed.single { it.productName == "Яйца" }
        assertFalse(eggs.onList)
        assertEquals(3.0, eggs.quantity, 0.0)
        assertEquals(2.0, eggs.coveredQuantity, 0.0)
        assertEquals(1.0, eggs.shortfallQuantity, 0.0)
        assertFalse(needed.single { it.productName == "Молоко" }.onList)
        assertEquals(0.2, needed.single { it.productName == "Молоко" }.quantity, 0.0)
    }

    @Test
    fun `plan needs aggregates repeated dishes and adds product slots as need-quantity`() {
        val r = repo()
        val recipe = seedOmelet(r)
        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipe.id)
        r.setPlanSlot("2026-09-04", MealSlot.BREAKFAST, recipeId = recipe.id)
        r.setPlanSlot("2026-09-03", MealSlot.SNACK, productName = "Йогурт", quantity = 2.0)

        val needed = r.computePlanNeeds().associateBy { it.productName }
        assertEquals(6.0, needed.getValue("Яйца").quantity, 0.0)
        assertEquals(2.0, needed.getValue("Йогурт").quantity, 0.0)
        assertEquals(0.4, needed.getValue("Молоко").quantity, 1e-9)
    }

    @Test
    fun `adding plan needs skips ingredients covered by the list`() {
        val r = repo()
        val porridge = r.createRecipe(
            RecipeDraft(
                title = "Каша",
                ingredients = listOf(
                    IngredientInput("Молоко", 1.0, "l"),
                    IngredientInput("Овсянка", 80.0, "g")
                ),
                steps = listOf("Сварить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe
        r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = porridge.id)
        r.addItem("Молоко", quantity = 1.0, unit = "l", atIso = "2026-09-02T10:30:00Z")

        val result = r.addPlanNeedsToShoppingList(
            startDateIso = "2026-09-03",
            endDateIso = "2026-09-03",
            atIso = "2026-09-03T09:00:00Z",
        )
        assertFalse(result.allOnList)
        assertEquals(1, result.newCount)
        assertEquals(0, result.mergedCount)
        assertEquals(
            listOf("Молоко", "Овсянка"),
            r.activeItems().map { r.productById(it.productId)!!.name }.sorted(),
        )
        val oats = r.activeItems().single { r.productById(it.productId)!!.name == "Овсянка" }
        val reason = oats.reason!!
        assertTrue("reason must name the dish: $reason", reason.contains("Каша"))
        assertTrue("reason must name the plan: $reason", reason.contains("Menu plan"))
    }

    @Test
    fun `a fully covered plan adds nothing and journals nothing`() {
        val r = repo()
        r.addItem("Яйца", quantity = 5.0, atIso = "2026-09-02T09:00:00Z")
        seedOmelet(r).let { r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = it.id) }
        r.addItem("Молоко", quantity = 1.0, unit = "l", atIso = "2026-09-02T09:00:00Z")

        val journaled = r.journal.value.size
        val result = r.addPlanNeedsToShoppingList(
            startDateIso = "2026-09-03",
            endDateIso = "2026-09-03",
        )
        assertTrue(result.allOnList)
        assertTrue(result.added.isEmpty())
        assertEquals(journaled, r.journal.value.size)
    }

    @Test
    fun `a coach plan add without a reason is refused`() {
        val r = repo()
        seedOmelet(r).let { r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = it.id) }
        assertThrows<IllegalArgumentException> {
            r.addPlanNeedsToShoppingList(actor = HouseholdActor.COACH)
        }
        assertTrue(r.activeItems().isEmpty())
    }

    @Test
    fun `one plan add journals one entry per missing line and rollback inverts them`() {
        val r = repo()
        seedOmelet(r).let { r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = it.id) }
        val journaled = r.journal.value.size

        r.addPlanNeedsToShoppingList(startDateIso = "2026-09-03", endDateIso = "2026-09-03")
        assertEquals(journaled + 2, r.journal.value.size)
        assertTrue(r.journal.value.takeLast(2).all { it.op is ChangeOp.AddItem })
        assertEquals(2, r.activeItems().size)
        r.activeItems().forEach { item ->
            val reason = item.reason!!
            assertTrue("reason must name the dish: $reason", reason.contains("Омлет"))
            assertTrue("reason must name the plan: $reason", reason.contains("Menu plan"))
        }

        runBlocking { r.rollbackTo(r.journal.value[journaled].id) }
        assertTrue(r.activeItems().isEmpty())
    }

    @Test
    fun `rollback of a set restores the before-image and drops a created product`() {
        val r = repo()
        val recipe = seedOmelet(r)
        val first = r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = recipe.id)
        assertNull(first.newProduct)
        r.setPlanSlot("2026-09-03", MealSlot.LUNCH, productName = "Каша")
        assertNotNull(r.products.value.singleOrNull { it.name == "Каша" })

        val setEntry = r.journal.value.last { it.op is ChangeOp.SetPlanSlot }
        runBlocking { r.rollbackTo(setEntry.id) }
        val restored = r.planFor("2026-09-03").single()
        assertEquals(recipe.id, restored.recipeId)
        assertNull(r.products.value.singleOrNull { it.name == "Каша" })
    }

    @Test
    fun `rollback of a clear re-adds the slot and rollback of a complete reopens it`() {
        val r = repo()
        val planned = seedOmelet(r).let {
            r.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = it.id)
        }
        val setEntry = r.journal.value.last()
        r.completePlanSlotById(planned.slot.id)
        val completeEntry = r.journal.value.last()
        r.clearPlanSlot("2026-09-03", MealSlot.LUNCH)
        val clearEntry = r.journal.value.last()

        runBlocking { r.rollbackTo(clearEntry.id) }
        assertEquals(MenuPlanSlotStatus.COMPLETED, r.planFor("2026-09-03").single().status)

        runBlocking { r.rollbackTo(completeEntry.id) }
        assertEquals(MenuPlanSlotStatus.PLANNED, r.planFor("2026-09-03").single().status)

        runBlocking { r.rollbackTo(setEntry.id) }
        assertTrue(r.planFor("2026-09-03").isEmpty())
    }

    @Test
    fun `merging products repoints plan slots and rollback points them back`() {
        val r = repo()
        r.addItem("Молоко", quantity = 1.0, unit = "l", atIso = "2026-09-02T09:00:00Z")
        val planned = r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, productName = "молоко 2.5%")
        val sourceId = planned.slot.productId!!
        val target = r.products.value.single { it.name == "Молоко" }

        assertTrue(r.mergeProducts(sourceId, target.id, atIso = "2026-09-03T10:00:00Z"))
        assertEquals(target.id, r.planFor("2026-09-03").single().productId)
        val op = r.journal.value.last().op as ChangeOp.MergeProducts
        assertEquals(listOf(planned.slot.id), op.repointedPlanSlotIds)

        runBlocking { r.rollbackTo(r.journal.value.last().id) }
        assertEquals(sourceId, r.planFor("2026-09-03").single().productId)
        assertNotNull(r.products.value.singleOrNull { it.id == sourceId })
    }

    @Test
    fun `the plan survives a store reload`() {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val store = TestStores.household(TestDb.forDir(dir))
        val first = HouseholdRepository(store)
        seedOmelet(first).let {
            first.setPlanSlot(
                "2026-09-03",
                MealSlot.BREAKFAST,
                recipeId = it.id
            )
        }
        first.setPlanSlot("2026-09-03", MealSlot.SNACK, productName = "Йогурт", quantity = 2.0)
        runBlocking { store.flush() }

        val second = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        val day = second.planFor("2026-09-03")
        assertEquals(2, day.size)
        assertEquals("Омлет", second.planSlotTitle(day.single { it.slot == MealSlot.BREAKFAST }))
        assertEquals("Йогурт", second.planSlotTitle(day.single { it.slot == MealSlot.SNACK }))
        assertEquals(1, second.computePlanNeeds().count { it.productName == "Йогурт" })
    }

    @Test
    fun `completed slots are skipped and planned recipe servings scale ingredients`() {
        val r = repo()
        val omelet = r.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0), IngredientInput("Молоко", 0.2, "l")),
                steps = listOf("Жарить."),
                servings = 2.0,
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe
        val planned = r.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = omelet.id, quantity = 2.0)
        r.setPlanSlot("2026-09-04", MealSlot.BREAKFAST, recipeId = omelet.id, quantity = 1.0)
        r.completePlanSlotById(planned.slot.id, atIso = "2026-09-03T08:00:00Z")

        val needs = r.computePlanNeeds().associateBy { it.productName }
        assertEquals(1.5, needs.getValue("Яйца").quantity, 0.0)
        assertEquals(0.1, needs.getValue("Молоко").quantity, 1e-9)
    }

    @Test
    fun `the repository plan read default is bounded by DEFAULT_PLAN_LIMIT`() {
        val r = repo()
        val recipe = seedOmelet(r)
        repeat(MenuPlanOps.DEFAULT_PLAN_LIMIT + 6) { index ->
            r.setPlanSlot(
                LocalDate.of(2026, 9, 1).plusDays(index.toLong()).toString(),
                MealSlot.BREAKFAST,
                recipeId = recipe.id,
            )
        }

        assertEquals(14, MenuPlanOps.DEFAULT_PLAN_LIMIT)
        assertEquals(MenuPlanOps.DEFAULT_PLAN_LIMIT, r.getPlan().size)
    }

    @Test
    fun `a meal slot holds several ordered entries and edits move one without touching siblings`() {
        val r = repo()
        val recipe = seedOmelet(r)
        val dinner = r.addPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipe.id, quantity = 1.0)
        val salad = r.addPlanSlot(
            "2026-09-03",
            MealSlot.DINNER,
            productName = "Салат",
            quantity = 2.0,
            unit = "pcs",
        )
        assertTrue(dinner.slot.id.isNotBlank())
        assertTrue(salad.slot.id.isNotBlank())
        assertTrue(dinner.slot.id != salad.slot.id)
        assertEquals(listOf(0, 1), r.planFor("2026-09-03").map { it.position })

        r.updatePlanSlot(
            id = dinner.slot.id,
            dateIso = "2026-09-03",
            slot = MealSlot.LUNCH,
            recipeId = recipe.id,
            quantity = 2.0,
            note = "double",
        )
        val day = r.planFor("2026-09-03")
        assertEquals(listOf(MealSlot.LUNCH, MealSlot.DINNER), day.map { it.slot })
        assertEquals("double", day.first { it.id == dinner.slot.id }.note)
        assertEquals(2.0, day.first { it.id == dinner.slot.id }.quantity, 0.0)
        assertEquals(salad.slot.id, day.first { it.slot == MealSlot.DINNER }.id)

        r.clearPlanSlotById(salad.slot.id)
        assertEquals(listOf(dinner.slot.id), r.planFor("2026-09-03").map { it.id })
    }

    @Test
    fun `skipping excludes an entry from shopping and reopening starts a new log attempt`() {
        val r = repo()
        val recipe = seedOmelet(r)
        val planned = r.setPlanSlot(
            "2026-09-03",
            MealSlot.BREAKFAST,
            recipeId = recipe.id,
            quantity = 1.0,
        ).slot
        assertEquals(2, r.computePlanNeeds("2026-09-03", "2026-09-03").size)

        val skipped = r.skipPlanSlotById(planned.id)!!
        assertEquals(MenuPlanSlotStatus.SKIPPED, skipped.status)
        assertTrue(r.computePlanNeeds("2026-09-03", "2026-09-03").isEmpty())

        val reopened = r.reopenPlanSlotById(planned.id)!!
        assertEquals(MenuPlanSlotStatus.PLANNED, reopened.status)
        assertEquals(planned.logSequence + 1, reopened.logSequence)
        assertEquals(2, r.computePlanNeeds("2026-09-03", "2026-09-03").size)
    }

    @Test
    fun `legacy slot replacement restores removed sibling entries on undo`() {
        val r = repo()
        val recipe = seedOmelet(r)
        val first = r.addPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipe.id).slot
        val second = r.addPlanSlot(
            "2026-09-03",
            MealSlot.DINNER,
            productName = "Салат",
            quantity = 1.0,
        ).slot
        r.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "Суп")
        assertEquals(1, r.planFor("2026-09-03").size)

        val setEntry = r.journal.value.last()
        assertTrue(setEntry.op is ChangeOp.SetPlanSlot)
        runBlocking { r.rollbackTo(setEntry.id) }
        assertEquals(setOf(first.id, second.id), r.planFor("2026-09-03").map { it.id }.toSet())
    }

    @Test
    fun `plan ranges reject an inverted start and end`() {
        val r = repo()
        assertThrows<IllegalArgumentException> {
            r.getPlan(startDateIso = "2026-09-04", endDateIso = "2026-09-03")
        }
        assertThrows<IllegalArgumentException> {
            r.computePlanNeeds(startDateIso = "2026-09-04", endDateIso = "2026-09-03")
        }
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw AssertionError("Expected ${T::class.simpleName}, got ${e::class.simpleName}", e)
        }
        throw AssertionError("Expected ${T::class.simpleName}, nothing was thrown")
    }
}
