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
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class HouseholdRepositoryTest {

    private fun repo(): HouseholdRepository {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        return HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
    }

    private fun HouseholdRepository.activeItems() =
        shoppingItems.value.filter { it.purchasedAtIso == null }

    @Test
    fun `addItem creates the product on first mention and journals it`() {
        val r = repo()
        val added = r.addItem("Молоко", quantity = 2.0, unit = "l", atIso = "2026-09-02T10:00:00Z")
        assertTrue(added.createdProduct)
        assertFalse(added.mergedIntoExisting)
        assertNull(added.mergeHint)
        assertEquals("Молоко", added.product.name)
        assertEquals("молоко", added.product.normalizedName)
        assertEquals(1, r.products.value.size)
        assertEquals(1, r.activeItems().size)
        val entry = r.journal.value.single()
        assertEquals(HouseholdActor.USER, entry.actor)
        assertNull(entry.reason)
        val op = entry.op as ChangeOp.AddItem
        assertEquals(added.item.id, op.item.id)
        assertNotNull(op.newProduct)
    }

    @Test
    fun `re-adding the same normalized name sums into the active item`() {
        val r = repo()
        r.addItem("Milk", quantity = 1.0, atIso = "2026-09-02T10:00:00Z")
        val second = r.addItem("  milk ", quantity = 2.0, atIso = "2026-09-02T10:05:00Z")
        assertFalse(second.createdProduct)
        assertTrue(second.mergedIntoExisting)
        assertEquals(1, r.products.value.size)
        val item = r.activeItems().single()
        assertEquals(3.0, item.quantity, 0.0)
        assertEquals(2, r.journal.value.size)
        assertTrue(r.journal.value[0].op is ChangeOp.AddItem)
        val bump = r.journal.value[1].op as ChangeOp.UpdateItemQuantity
        assertEquals(1.0, bump.oldQuantity, 0.0)
        assertEquals(3.0, bump.newQuantity, 0.0)
    }

    @Test
    fun `adding a look-alike name returns a merge hint`() {
        val r = repo()
        r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val lookAlike = r.addItem("молоко 2.5%", atIso = "2026-09-02T10:05:00Z")
        assertTrue(lookAlike.createdProduct)
        assertEquals("Молоко", lookAlike.mergeHint?.name)
        val typo = r.addItem("Moloko", atIso = "2026-09-02T10:06:00Z")
        assertNull(typo.mergeHint)
        val milk = r.addItem("Milk", atIso = "2026-09-02T10:07:00Z")
        val milch = r.addItem("Milch", atIso = "2026-09-02T10:08:00Z")
        assertEquals(milk.product.id, milch.mergeHint?.id)
    }

    @Test
    fun `exact normalized match produces no merge hint and no new product`() {
        val r = repo()
        r.addItem("Olive oil", atIso = "2026-09-02T10:00:00Z")
        val again = r.addItem("OLIVE OIL", atIso = "2026-09-02T10:05:00Z")
        assertNull(again.mergeHint)
        assertFalse(again.createdProduct)
        assertEquals(1, r.products.value.size)
    }

    @Test
    fun `mergeProducts repoints items and removes the source product`() {
        val r = repo()
        val target = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val source = r.addItem("молоко 2.5%", atIso = "2026-09-02T10:05:00Z")
        assertTrue(
            r.mergeProducts(
                source.product.id,
                target.product.id,
                atIso = "2026-09-02T10:10:00Z"
            )
        )
        assertEquals(listOf(target.product.id), r.products.value.map { it.id })
        assertTrue(r.shoppingItems.value.all { it.productId == target.product.id })
        val op = r.journal.value.last().op as ChangeOp.MergeProducts
        assertEquals(source.product.id, op.source.id)
        assertEquals(target.product.id, op.targetId)
        assertEquals(listOf(source.item.id), op.repointedItemIds)
    }

    @Test
    fun `rollback of a merge restores the source product and repoints back`() {
        val r = repo()
        val target = r.addItem("Молоко", atIso = "2026-09-02T10:00:00Z")
        val source = r.addItem("молоко 2.5%", atIso = "2026-09-02T10:05:00Z")
        r.mergeProducts(source.product.id, target.product.id, atIso = "2026-09-02T10:10:00Z")
        val mergeEntry = r.journal.value.last()

        val result = runBlocking { r.rollbackTo(mergeEntry.id) }
        assertEquals(HouseholdRepository.RollbackResult.RolledBack(1), result)
        assertEquals(2, r.products.value.size)
        assertEquals(
            source.product.id,
            r.shoppingItems.value.first { it.id == source.item.id }.productId
        )
        assertFalse(r.journal.value.contains(mergeEntry))
    }

    @Test
    fun `purchaseItem moves the item out of the active list into history`() {
        val r = repo()
        val added = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z")
        val purchased = r.purchaseItem(added.item.id, atIso = "2026-09-02T12:00:00Z")!!
        assertEquals("2026-09-02T12:00:00Z", purchased.purchasedAtIso)
        assertTrue(r.activeItems().isEmpty())
        assertEquals(1, r.shoppingItems.value.size)
        val op = r.journal.value.last().op as ChangeOp.PurchaseItem
        assertEquals(added.item.id, op.itemId)
        assertEquals("Bread", op.productName)
    }

    @Test
    fun `purchaseItem on a purchased item returns null`() {
        val r = repo()
        val added = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z")
        r.purchaseItem(added.item.id, atIso = "2026-09-02T12:00:00Z")
        assertNull(r.purchaseItem(added.item.id, atIso = "2026-09-02T13:00:00Z"))
    }

    @Test
    fun `returning a purchased item journals the cleared stamp and rollback re-purchases it`() {
        val r = repo()
        val added = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z")
        val purchased = r.purchaseItem(added.item.id, atIso = "2026-09-02T12:00:00Z")!!
        val returned = r.returnShoppingItem(
            added.item.id,
            actor = HouseholdActor.COACH,
            reason = "bought by mistake",
            atIso = "2026-09-02T12:05:00Z",
        )!!

        assertNull(returned.purchasedAtIso)
        assertTrue(r.activeItems().contains(returned))
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("bought by mistake", entry.reason)
        val op = entry.op as ChangeOp.ReturnItem
        assertEquals(added.item.id, op.itemId)
        assertEquals("Bread", op.productName)
        assertEquals(purchased.purchasedAtIso, op.purchasedAtIso)

        runBlocking { r.rollbackTo(entry.id) }
        assertEquals("2026-09-02T12:00:00Z", r.shoppingItems.value.single().purchasedAtIso)
    }

    @Test
    fun `returning an item that is not purchased returns null without journaling`() {
        val r = repo()
        val added = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z")
        assertNull(r.returnShoppingItem(added.item.id, atIso = "2026-09-02T10:05:00Z"))
        assertEquals(1, r.journal.value.size)
    }

    @Test
    fun `updateItemQuantity journals old and new values`() {
        val r = repo()
        val added = r.addItem("Eggs", quantity = 10.0, unit = "pcs", atIso = "2026-09-02T10:00:00Z")
        val updated =
            r.updateItemQuantity(added.item.id, 6.0, "pcs", atIso = "2026-09-02T11:00:00Z")!!
        assertEquals(6.0, updated.quantity, 0.0)
        val op = r.journal.value.last().op as ChangeOp.UpdateItemQuantity
        assertEquals(10.0, op.oldQuantity, 0.0)
        assertEquals(6.0, op.newQuantity, 0.0)
        assertEquals("Eggs", op.productName)
    }

    @Test
    fun `updateItemQuantity on a purchased item returns null`() {
        val r = repo()
        val added = r.addItem("Eggs", atIso = "2026-09-02T10:00:00Z")
        r.purchaseItem(added.item.id, atIso = "2026-09-02T11:00:00Z")
        assertNull(r.updateItemQuantity(added.item.id, 3.0, null, atIso = "2026-09-02T12:00:00Z"))
    }

    @Test
    fun `removeItem deletes the active row and journals actor and reason`() {
        val r = repo()
        val added = r.addItem("Молоко", quantity = 2.0, atIso = "2026-09-02T10:00:00Z")
        val removed = r.removeItem(
            added.item.id,
            actor = HouseholdActor.COACH,
            reason = "user said they already bought it",
            atIso = "2026-09-02T10:05:00Z",
        )!!
        assertEquals(added.item, removed)
        assertTrue(r.activeItems().isEmpty())
        assertEquals(2, r.journal.value.size)
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("user said they already bought it", entry.reason)
        val op = entry.op as ChangeOp.RemoveItem
        assertEquals(added.item, op.item)
        assertEquals("Молоко", op.productName)
    }

    @Test
    fun `removeItem deletes purchased rows too and only an unknown id returns null`() {
        val r = repo()
        val added = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z")
        r.purchaseItem(added.item.id, atIso = "2026-09-02T10:05:00Z")
        val removed = r.removeItem(added.item.id, atIso = "2026-09-02T10:06:00Z")
        assertEquals(added.item.id, removed!!.id)
        assertTrue(removed.isPurchased)
        assertNull(r.removeItem("no-such-id", atIso = "2026-09-02T10:07:00Z"))
        assertTrue(r.shoppingItems.value.isEmpty())
        assertEquals(3, r.journal.value.size)
        val op = r.journal.value.last().op as ChangeOp.RemoveItem
        assertTrue(op.item.isPurchased)
    }

    @Test
    fun `rollback of a remove restores the exact row`() {
        val r = repo()
        val added = r.addItem(
            "Молоко",
            quantity = 2.0,
            unit = "l",
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            atIso = "2026-09-02T10:00:00Z",
        )
        r.removeItem(added.item.id, atIso = "2026-09-02T10:05:00Z")
        val removeEntry = r.journal.value.last()

        val result = runBlocking { r.rollbackTo(removeEntry.id) }
        assertEquals(HouseholdRepository.RollbackResult.RolledBack(1), result)
        assertEquals(listOf(added.item), r.shoppingItems.value)
    }

    @Test
    fun `journal records actor and reason for coach and user`() {
        val r = repo()
        r.addItem(
            "Milk",
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            atIso = "2026-09-02T10:00:00Z"
        )
        r.addItem("Bread", atIso = "2026-09-02T10:05:00Z")
        val coachEntry = r.journal.value[0]
        assertEquals(HouseholdActor.COACH, coachEntry.actor)
        assertEquals("out of milk", coachEntry.reason)
        val coachItem = (coachEntry.op as ChangeOp.AddItem).item
        assertEquals("out of milk", coachItem.reason)
        val userEntry = r.journal.value[1]
        assertEquals(HouseholdActor.USER, userEntry.actor)
        assertNull(userEntry.reason)
        assertNull((userEntry.op as ChangeOp.AddItem).item.reason)
    }

    @Test
    fun `coach adds require a reason`() {
        val r = repo()
        var thrown = false
        try {
            r.addItem("Milk", actor = HouseholdActor.COACH, atIso = "2026-09-02T10:00:00Z")
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
        assertTrue(r.activeItems().isEmpty())
    }

    @Test
    fun `blank names and non-positive quantities are rejected`() {
        val r = repo()
        assertThrows<IllegalArgumentException> { r.addItem("   ", atIso = "2026-09-02T10:00:00Z") }
        assertThrows<IllegalArgumentException> {
            r.addItem(
                "Milk",
                quantity = 0.0,
                atIso = "2026-09-02T10:00:00Z"
            )
        }
        assertThrows<IllegalArgumentException> {
            r.addItem(
                "Milk",
                quantity = -2.0,
                atIso = "2026-09-02T10:00:00Z"
            )
        }
        assertTrue(r.activeItems().isEmpty())
        assertTrue(r.journal.value.isEmpty())
    }

    @Test
    fun `cascade rollback inverts the picked entry and everything after it`() {
        val r = repo()
        val a = r.addItem("Milk", atIso = "2026-09-02T10:00:00Z")
        val b = r.addItem("Bread", atIso = "2026-09-02T10:01:00Z")
        r.purchaseItem(a.item.id, atIso = "2026-09-02T10:02:00Z")
        r.updateItemQuantity(b.item.id, 3.0, null, atIso = "2026-09-02T10:03:00Z")
        assertEquals(4, r.journal.value.size)
        val purchaseEntry = r.journal.value[2]

        val result = runBlocking { r.rollbackTo(purchaseEntry.id) }
        assertEquals(HouseholdRepository.RollbackResult.RolledBack(2), result)
        assertNull(r.shoppingItems.value.first { it.id == a.item.id }.purchasedAtIso)
        assertEquals(1.0, r.shoppingItems.value.first { it.id == b.item.id }.quantity, 0.0)
        assertEquals(2, r.journal.value.size)
        assertEquals(2, r.activeItems().size)
    }

    @Test
    fun `rollback truncates the future and new actions append after`() {
        val r = repo()
        r.addItem("Milk", atIso = "2026-09-02T10:00:00Z")
        r.addItem("Bread", atIso = "2026-09-02T10:01:00Z")
        val firstEntry = r.journal.value.first()
        runBlocking { r.rollbackTo(firstEntry.id) }
        assertTrue(r.journal.value.isEmpty())
        assertTrue(r.activeItems().isEmpty())

        r.addItem("Eggs", atIso = "2026-09-02T10:05:00Z")
        assertEquals(listOf("Eggs"), r.activeItems().map { r.productById(it.productId)!!.name })
        assertEquals(1, r.journal.value.size)
        assertTrue(r.journal.value.single().op is ChangeOp.AddItem)
    }

    @Test
    fun `journal trims to the window and beyond-window rollback is refused`() {
        val r = repo()
        var firstKeptId: String? = null
        repeat(JOURNAL_WINDOW + 5) { i ->
            r.addItem("product-$i", atIso = "2026-09-02T10:00:00Z")
            if (i == 5) firstKeptId = r.journal.value.last().id
        }
        assertEquals(JOURNAL_WINDOW, r.journal.value.size)
        assertEquals(
            HouseholdRepository.RollbackResult.BeyondWindow,
            runBlocking { r.rollbackTo("no-such-entry") },
        )
        val result = runBlocking { r.rollbackTo(firstKeptId!!) }
        assertTrue(result is HouseholdRepository.RollbackResult.RolledBack)
    }

    @Test
    fun `rollbackRange inverts only the announced window and keeps later entries`() {
        val r = repo()
        val beforeSeq = r.journal.value.maxOfOrNull { it.seq } ?: 0L
        r.addItem("Milk", atIso = "2026-09-02T10:00:00Z")
        val throughSeq = r.journal.value.maxOf { it.seq }
        val coach = r.addItem(
            "Bread",
            actor = HouseholdActor.COACH,
            reason = "out of bread",
            atIso = "2026-09-02T10:01:00Z"
        )

        val result = runBlocking { r.rollbackRange(beforeSeq, throughSeq) }
        assertEquals(HouseholdRepository.RollbackResult.RolledBack(1), result)
        assertEquals(listOf(coach.item.id), r.shoppingItems.value.map { it.id })
        assertEquals(listOf("bread"), r.products.value.map { it.normalizedName })
        assertEquals(listOf(coach.item.id), r.activeItems().map { it.id })
        assertEquals(1, r.journal.value.size)
    }

    @Test
    fun `rollbackRange whose window no longer holds entries is refused`() {
        val r = repo()
        r.addItem("Milk", atIso = "2026-09-02T10:00:00Z")
        assertEquals(
            HouseholdRepository.RollbackResult.BeyondWindow,
            runBlocking { r.rollbackRange(0L, 0L) },
        )
        assertEquals(1, r.shoppingItems.value.size)
    }

    @Test
    fun `reorder applies the dragged order and keeps an item added mid-drag`() {
        val r = repo()
        val first = r.addItem("Milk", atIso = "2026-09-02T10:00:00Z").item
        val second = r.addItem("Bread", atIso = "2026-09-02T10:01:00Z").item
        // The drag captured [second, first]; a concurrent write landed before release.
        val later = r.addItem("Eggs", atIso = "2026-09-02T10:02:00Z").item

        assertTrue(r.reorderActiveShoppingItems(listOf(second.id, first.id)))
        assertEquals(
            listOf(second.id, first.id, later.id),
            r.shoppingItems.value.sortedWith(ActiveShoppingOrder).map { it.id },
        )
    }

    @Test
    fun `idempotent replays dedupe without new journal entries`() {
        val r = repo()
        val first = r.addItem(
            "Milk",
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            idempotencyKey = "k1",
            atIso = "2026-09-02T10:00:00Z"
        )
        val replay = r.addItem(
            "Milk",
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            idempotencyKey = "k1",
            atIso = "2026-09-02T10:01:00Z"
        )
        assertFalse(first.deduplicated)
        assertTrue(replay.deduplicated)
        assertEquals(first.item.id, replay.item.id)
        assertEquals(1, r.activeItems().size)
        assertEquals(1, r.journal.value.size)
    }

    @Test
    fun `idempotent replay after a merge into an active item does not sum twice`() {
        val r = repo()
        r.addItem("Milk", quantity = 1.0, atIso = "2026-09-02T09:00:00Z")
        val first = r.addItem(
            "Milk",
            quantity = 2.0,
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            idempotencyKey = "k1",
            atIso = "2026-09-02T10:00:00Z"
        )
        assertTrue(first.mergedIntoExisting)
        val replay = r.addItem(
            "Milk",
            quantity = 2.0,
            actor = HouseholdActor.COACH,
            reason = "out of milk",
            idempotencyKey = "k1",
            atIso = "2026-09-02T10:01:00Z"
        )
        assertTrue(replay.deduplicated)
        assertEquals(first.item.id, replay.item.id)
        assertEquals(3.0, r.activeItems().single().quantity, 0.0)
    }

    @Test
    fun `rollback of an item add removes the product it created`() {
        val r = repo()
        r.addItem("Milk", atIso = "2026-09-02T10:00:00Z")
        val addEntry = r.journal.value.single()
        runBlocking { r.rollbackTo(addEntry.id) }
        assertTrue(r.products.value.isEmpty())
        assertTrue(r.shoppingItems.value.isEmpty())
    }

    @Test
    fun `a rollback transaction that fails leaves DB, read models and journal untouched`() {
        val dir = File.createTempFile("hstore", "test").apply { delete(); mkdirs() }
        val armed = AtomicBoolean(false)
        val store = TestStores.household(
            TestDb.forDir(dir),
            faultInjector = { if (armed.get()) throw IOException("disk full (injected)") },
        )
        val r = HouseholdRepository(store)
        r.addItem("Milk", atIso = "2026-09-02T10:00:00Z")
        r.addItem("Bread", atIso = "2026-09-02T10:01:00Z")
        runBlocking { store.flush() }
        val productsBefore = r.products.value
        val shoppingBefore = r.shoppingItems.value
        val journalBefore = r.journal.value

        armed.set(true)
        val result = runBlocking { r.rollbackTo(journalBefore.first().id) }
        armed.set(false)
        assertTrue(
            "a failed commit must report Failed, not throw",
            result is HouseholdRepository.RollbackResult.Failed
        )

        assertEquals(productsBefore, r.products.value)
        assertEquals(shoppingBefore, r.shoppingItems.value)
        assertEquals(journalBefore, r.journal.value)
        // The persisted rows must match the untouched read models exactly.
        val reloaded = HouseholdRepository(TestStores.household(TestDb.forDir(dir)))
        assertEquals(productsBefore.sortedBy { it.id }, reloaded.products.value.sortedBy { it.id })
        assertEquals(
            shoppingBefore.sortedBy { it.id },
            reloaded.shoppingItems.value.sortedBy { it.id })
    }

    @Test
    fun `formatQuantity drops trailing zeros`() {
        assertEquals("2", HouseholdRepository.formatQuantity(2.0))
        assertEquals("0.5", HouseholdRepository.formatQuantity(0.5))
        assertEquals("1.56", HouseholdRepository.formatQuantity(1.56))
        assertEquals("2.5", HouseholdRepository.formatQuantity(2.50))
    }

    @Test
    fun `formatQuantity keeps the explicit token for a non-finite quantity`() {
        // Tool text must say what it got, not show the UI's "no value" dash.
        assertEquals("NaN", HouseholdRepository.formatQuantity(Double.NaN))
        assertEquals("Infinity", HouseholdRepository.formatQuantity(Double.POSITIVE_INFINITY))
        assertEquals("-Infinity", HouseholdRepository.formatQuantity(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun `normalizeProductName folds case and whitespace`() {
        assertEquals("молоко 2.5%", HouseholdRepository.normalizeProductName("  МоЛоко   2.5% "))
        assertEquals("olive oil", HouseholdRepository.normalizeProductName("Olive  Oil"))
    }

    @Test
    fun `adding a different unit for the same product keeps separate rows instead of mis-summing`() {
        val r = repo()
        r.addItem("Rice", quantity = 3.0, unit = "kg", atIso = "2026-09-02T10:00:00Z")
        val second = r.addItem("rice", quantity = 2.0, unit = "pcs", atIso = "2026-09-02T10:05:00Z")
        assertFalse(second.mergedIntoExisting)
        assertEquals(1, r.products.value.size)
        assertEquals(listOf(3.0, 2.0), r.activeItems().map { it.quantity })
        r.addItem("RICE", quantity = 1.0, unit = "KG", atIso = "2026-09-02T10:06:00Z")
        assertEquals(4.0, r.activeItems().first { it.unit == "kg" }.quantity, 0.0)
    }

    @Test
    fun `coach mutations beyond adds carry the journal reason`() {
        val r = repo()
        val added = r.addItem(
            "Milk",
            actor = HouseholdActor.COACH,
            reason = "low stock",
            idempotencyKey = "k0",
            atIso = "2026-09-02T10:00:00Z"
        )
        val purchased = r.purchaseItem(
            added.item.id,
            actor = HouseholdActor.COACH,
            reason = "bought at market",
            atIso = "2026-09-02T11:00:00Z"
        )!!
        assertTrue(purchased.isPurchased)
        val entry = r.journal.value.last()
        assertEquals(HouseholdActor.COACH, entry.actor)
        assertEquals("bought at market", entry.reason)
        var thrown = false
        try {
            r.addItem("Bread", actor = HouseholdActor.COACH, atIso = "2026-09-02T11:05:00Z")
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    @Test
    fun `isPurchased is the single Purchased state check`() {
        val r = repo()
        val added = r.addItem("Bread", atIso = "2026-09-02T10:00:00Z")
        assertFalse(added.item.isPurchased)
        val purchased = r.purchaseItem(added.item.id, atIso = "2026-09-02T12:00:00Z")!!
        assertTrue(purchased.isPurchased)
        assertTrue(r.shoppingItems.value.none { !it.isPurchased })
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
