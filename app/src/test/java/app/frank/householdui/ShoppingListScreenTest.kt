package app.frank.householdui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.ShoppingItem
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ShoppingListScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun deps(): ShoppingListScreenDeps {
        val dir = Files.createTempDirectory("shopping").toFile()
        return ShoppingListScreenDeps(HouseholdRepository(TestStores.household(TestDb.forDir(dir))))
    }

    @Test
    fun `empty list shows the empty state`() {
        rule.setContent { FrankTheme { ShoppingListPane(deps = deps()) } }
        rule.waitForIdle()
        rule.onNodeWithText("Nothing to buy yet").assertExists()
    }

    @Test
    fun `a remounted populated list starts the hero progress committed`() {
        val d = deps()
        val active = d.householdRepo.addItem("Bread").item
        val purchased = d.householdRepo.addItem("Milk").item
        d.householdRepo.purchaseItem(purchased.id)
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            val node = rule.onNodeWithTag("shoppingHeroProgress", useUnmergedTree = true)
                .fetchSemanticsNode()
            val range = runCatching {
                node.config[SemanticsProperties.ProgressBarRangeInfo]
            }.getOrNull() ?: node.children.firstNotNullOf { child ->
                runCatching { child.config[SemanticsProperties.ProgressBarRangeInfo] }.getOrNull()
            }
            assertEquals(0.5f, range.current, 0.01f)
            rule.onNodeWithText("1 item to buy").assertExists()
            rule.onNodeWithText("1 of 2 purchased").assertExists()
            // Keep the fixture referenced so the test documents its populated seed.
            rule.onNodeWithTag("shopping-row-${active.id}").assertExists()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `populated list shows current items instead of an initial empty state`() {
        val d = deps()
        val active = d.householdRepo.addItem("Bread").item
        val purchased = d.householdRepo.addItem("Milk").item
        d.householdRepo.purchaseItem(purchased.id)
        val vm = ShoppingListViewModel(d)

        rule.setContent { FrankTheme { ShoppingListPane(deps = d, vm = vm) } }

        rule.onNodeWithText("Nothing to buy yet").assertDoesNotExist()
        rule.onNodeWithTag("shopping-row-${active.id}").assertExists()
        rule.onNodeWithTag("shopping-row-${purchased.id}").assertExists()
    }

    @Test
    fun `add dialog stores the item and shows it as a row`() {
        val d = deps()
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shoppingAddButton").performClick()
        rule.onNodeWithTag("shoppingNameField").performTextInput("Молоко")
        rule.onNodeWithTag("shoppingAddConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.shoppingItems.value.isNotEmpty() }
        rule.onNodeWithText("Молоко").assertExists()
    }

    @Test
    fun `the edit button opens the quantity dialog and row tap toggles purchased`() {
        val d = deps()
        val added = d.householdRepo.addItem("Eggs", quantity = 10.0, unit = "pcs")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        // Row body toggles (the checklist gesture); editing lives in the row's
        // trailing overflow.
        rule.onNodeWithTag("shopping-menu-${added.item.id}").performClick()
        rule.onNodeWithTag("shopping-edit-${added.item.id}").performClick()
        rule.onNodeWithTag("shoppingQuantityField").performTextClearance()
        rule.onNodeWithTag("shoppingQuantityField").performTextInput("6")
        rule.onNodeWithTag("shoppingQuantityConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.shoppingItems.value.single().quantity == 6.0 }
        rule.onNodeWithText("6 pcs").assertExists()
    }

    @Test
    fun `checking the row marks it purchased and moves it to the bought section`() {
        val d = deps()
        val added = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        // The whole row is the checklist toggle now.
        rule.onNodeWithTag("shopping-row-${added.item.id}").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.single().purchasedAtIso != null
        }
        rule.onNodeWithText("Purchased (1)").assertExists()
        rule.onNodeWithTag("shoppingHeroProgress").assertExists()
        assertEquals(1, d.householdRepo.shoppingItems.value.size)
    }

    @Test
    fun `clear purchased cancel keeps every bought row`() {
        val d = deps()
        val first = d.householdRepo.addItem("Bread")
        val second = d.householdRepo.addItem("Milk")
        d.householdRepo.purchaseItem(first.item.id)
        d.householdRepo.purchaseItem(second.item.id)
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shoppingClearPurchased").performClick()

        rule.onNodeWithText("Remove 2 purchased items?").assertExists()
        assertEquals(2, d.householdRepo.shoppingItems.value.size)
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithTag("shoppingClearPurchasedConfirm").assertDoesNotExist()
        assertEquals(2, d.householdRepo.shoppingItems.value.size)
    }

    @Test
    fun `clear purchased confirmation removes rows and undo restores them`() {
        val d = deps()
        val first = d.householdRepo.addItem("Bread")
        val second = d.householdRepo.addItem("Milk")
        d.householdRepo.purchaseItem(first.item.id)
        d.householdRepo.purchaseItem(second.item.id)
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shoppingClearPurchased").performClick()
        assertEquals(2, d.householdRepo.shoppingItems.value.size)
        rule.onNodeWithTag("shoppingClearPurchasedConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.isEmpty()
        }
        rule.onNodeWithText("2 removed").assertExists()
        // The 5s undo window is the only recovery for the bulk delete.
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.size == 2
        }
        assertTrue(d.householdRepo.shoppingItems.value.all { it.isPurchased })
    }

    @Test
    fun `unchecking a bought row returns it to the active list`() {
        val d = deps()
        val added = d.householdRepo.addItem("Bread")
        d.householdRepo.purchaseItem(added.item.id)
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shopping-row-${added.item.id}").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.single().purchasedAtIso == null
        }
        rule.onNodeWithText("Bread").assertExists()
    }

    @Test
    fun `deleting from the edit sheet removes the row and undo restores it`() {
        val d = deps()
        val added = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shopping-menu-${added.item.id}").performClick()
        rule.onNodeWithTag("shopping-edit-${added.item.id}").performClick()
        rule.onNodeWithTag("shoppingDeleteItem").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.shoppingItems.value.isEmpty() }
        rule.onNodeWithText("Item removed").assertExists()
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            d.householdRepo.shoppingItems.value.size == 1
        }
    }

    @Test
    fun `active and purchased rows label missing products as unavailable`() {
        val active = ShoppingItem(
            id = "active",
            productId = "missing",
            quantity = 1.0,
            addedBy = HouseholdActor.USER,
            createdAtIso = "2026-01-01T00:00:00Z",
        )
        val purchased = active.copy(id = "purchased", purchasedAtIso = active.createdAtIso)
        rule.setContent {
            FrankTheme {
                Column {
                    ShoppingTodoRow(
                        index = 0,
                        count = 1,
                        item = active,
                        product = null,
                        dragging = false,
                        dragOffsetProvider = { 0f },
                        onDragStart = {},
                        onDragDelta = {},
                        onDragEnd = {},
                        onTogglePurchased = {},
                        onEdit = {},
                        onDelete = {},
                    )
                    PurchasedRow(
                        index = 0,
                        count = 1,
                        item = purchased,
                        product = null,
                        onTogglePurchased = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
            }
        }

        rule.onNodeWithTag("shopping-row-active")
            .assertTextContains("Product unavailable", substring = true)
        rule.onNodeWithTag("shopping-row-purchased")
            .assertTextContains("Product unavailable", substring = true)
    }

    @Test
    fun `coach-added item shows its reason`() {
        val d = deps()
        val added = d.householdRepo.addItem("Milk", actor = HouseholdActor.COACH, reason = "out of milk")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()
        // The reason is the row's overline and the quantity its supporting line, so a
        // long reason never truncates the amount away — and the old combined
        // "quantity · reason" line is gone.
        rule.onNodeWithText("out of milk", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("1 · out of milk").assertDoesNotExist()
    }

    @Test
    fun `shopping row action label names the product`() {
        val d = deps()
        val added = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()
        val node = rule.onNodeWithTag("shopping-row-${added.item.id}").fetchSemanticsNode()
        assertEquals(
            "Mark Bread purchased",
            node.config[SemanticsActions.OnClick].label,
        )
    }

    @Test
    fun `a no-op merge keeps the hint dialog open and says why`() {        val d = deps()
        d.householdRepo.addItem("Молоко")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shoppingAddButton").performClick()
        rule.onNodeWithTag("shoppingNameField").performTextInput("молоко 2.5%")
        rule.onNodeWithTag("shoppingAddConfirm").performClick()
        rule.onNodeWithText("Similar product exists").assertExists()

        // A concurrent merge removes the just-added product before the user taps Merge.
        val created = d.householdRepo.products.value.first { it.normalizedName == "молоко 2.5%" }
        val looksLike = d.householdRepo.products.value.first { it.normalizedName == "молоко" }
        assertTrue(d.householdRepo.mergeProducts(created.id, looksLike.id))
        rule.waitForIdle()

        rule.onNodeWithTag("mergeConfirm").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Similar product exists").assertExists()
        rule.onNodeWithText("Couldn't merge: the products changed").assertExists()
    }

    @Test
    fun `look-alike name shows the merge hint and merging repoints the rows`() {
        val d = deps()
        d.householdRepo.addItem("Молоко")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.onNodeWithTag("shoppingAddButton").performClick()
        rule.onNodeWithTag("shoppingNameField").performTextInput("молоко 2.5%")
        rule.onNodeWithTag("shoppingAddConfirm").performClick()

        rule.onNodeWithText("Similar product exists").assertExists()
        rule.onNodeWithTag("mergeConfirm").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { d.householdRepo.products.value.size == 1 }
        assertTrue(d.householdRepo.shoppingItems.value.all { it.productId == d.householdRepo.products.value.single().id })
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    private fun topOf(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `the dragging flag drives a paired drag interaction on a hoisted source`() {
        val item = ShoppingItem(
            id = "row",
            productId = "product",
            quantity = 1.0,
            addedBy = HouseholdActor.USER,
            createdAtIso = "2026-01-01T00:00:00Z",
        )
        val dragging = mutableStateOf(false)
        val source = MutableInteractionSource()
        val interactions = mutableListOf<Interaction>()
        rule.setContent {
            FrankTheme {
                LaunchedEffect(source) { source.interactions.collect { interactions += it } }
                ShoppingTodoRow(
                    index = 0,
                    count = 1,
                    item = item,
                    product = null,
                    dragging = dragging.value,
                    dragOffsetProvider = { 0f },
                    onDragStart = {},
                    onDragDelta = {},
                    onDragEnd = {},
                    onTogglePurchased = {},
                    onEdit = {},
                    onDelete = {},
                    interactionSource = source,
                )
            }
        }
        rule.waitForIdle()

        dragging.value = true
        rule.waitForIdle()
        val start = interactions.filterIsInstance<DragInteraction.Start>().single()

        dragging.value = false
        rule.waitForIdle()
        val stop = interactions.filterIsInstance<DragInteraction.Stop>().single()
        assertSame(start, stop.start)
    }

    @Test
    fun `dragging after the list changed keeps the current active rows`() {
        setAnimatorScale(1f)
        val d = deps()
        val first = d.householdRepo.addItem("Apples")
        val second = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()
        // A first touch pins the handle's pointer-input coroutine, which keeps the
        // drag callbacks of this composition; the later add must not be read through
        // those stale closures. The move stays inside the long-press wait and past
        // touch slop, so the row's tap does not toggle the item.
        rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
            .performTouchInput {
                down(center)
                moveBy(Offset(0f, 40f))
                up()
            }
        rule.waitForIdle()
        // Added after the handle's gesture handler was pinned: a stale drag callback
        // would base the drag on the old two-row order, so the new row would vanish
        // mid-drag.
        val third = d.householdRepo.addItem("Carrots")
        rule.waitForIdle()
        rule.onNodeWithTag("shopping-row-${third.item.id}").assertExists()
        rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true).assertExists()

        val firstTop = topOf("shopping-row-${first.item.id}")
        val pitch = topOf("shopping-row-${second.item.id}") - firstTop

        rule.mainClock.autoAdvance = false
        try {
            val handle = rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
            handle.performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(700)
            handle.performTouchInput { moveBy(Offset(0f, pitch * 1.2f)) }
            rule.mainClock.advanceTimeByFrame()

            rule.onNodeWithTag("shopping-row-${third.item.id}").assertExists()

            handle.performTouchInput { up() }
            rule.mainClock.advanceTimeBy(3_000)
            assertEquals(
                listOf(second.item.id, first.item.id, third.item.id),
                d.householdRepo.shoppingItems.value.filterNot { it.isPurchased }
                    .sortedBy { it.sortIndex }.map { it.id },
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `a second pointer's long press takes the drag over`() {
        setAnimatorScale(1f)
        val d = deps()
        val first = d.householdRepo.addItem("Apples")
        val second = d.householdRepo.addItem("Bread")
        val third = d.householdRepo.addItem("Carrots")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        val firstTop = topOf("shopping-row-${first.item.id}")
        val secondTop = topOf("shopping-row-${second.item.id}")
        val pitch = secondTop - firstTop
        val firstHandle = rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center
        val secondHandle = rule.onNodeWithTag("shopping-drag-${second.item.id}", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center

        rule.mainClock.autoAdvance = false
        try {
            // Pick the app root (a collapsed menu popup is a second root).
            val roots = rule.onAllNodes(isRoot())
            val rootIndex = roots.fetchSemanticsNodes()
                .indexOfFirst { it.boundsInRoot.contains(firstHandle) }
            val root = roots[rootIndex]
            root.performTouchInput { down(0, firstHandle) }
            rule.mainClock.advanceTimeBy(700)
            root.performTouchInput { moveBy(0, Offset(0f, 4f)) }
            rule.mainClock.advanceTimeByFrame()
            assertTrue(
                "the first row must be following its pointer",
                topOf("shopping-row-${first.item.id}") > firstTop + 1f,
            )

            // A second pointer long-presses another row while the first is held: the
            // newest gesture becomes the drag owner and the old row drops back.
            root.performTouchInput { down(1, secondHandle) }
            rule.mainClock.advanceTimeBy(700)
            root.performTouchInput { moveBy(1, Offset(0f, pitch * 1.2f)) }
            rule.mainClock.advanceTimeByFrame()

            assertEquals(
                "the superseded row must drop back to its slot",
                firstTop,
                topOf("shopping-row-${first.item.id}"),
                1f,
            )
            assertTrue(
                "the new owner must follow its pointer (start=$secondTop " +
                    "now=${topOf("shopping-row-${second.item.id}")})",
                topOf("shopping-row-${second.item.id}") > secondTop + pitch * 0.5f,
            )

            root.performTouchInput { up(1) }
            root.performTouchInput { up(0) }
            rule.mainClock.advanceTimeBy(3_000)
            assertEquals(
                listOf(first.item.id, third.item.id, second.item.id),
                d.householdRepo.shoppingItems.value.filterNot { it.isPurchased }
                    .sortedBy { it.sortIndex }.map { it.id },
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `dragging a row moves its sibling through an intermediate position`() {
        setAnimatorScale(1f)
        val d = deps()
        val first = d.householdRepo.addItem("Apples")
        val second = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        val firstTop = topOf("shopping-row-${first.item.id}")
        val secondTop = topOf("shopping-row-${second.item.id}")
        val pitch = secondTop - firstTop
        assertTrue("rows must stack vertically (first=$firstTop second=$secondTop)", pitch > 0f)

        rule.mainClock.autoAdvance = false
        try {
            val handle = rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
            handle.performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(700)
            handle.performTouchInput { moveBy(Offset(0f, pitch * 1.2f)) }
            rule.mainClock.advanceTimeByFrame()

            val draggedTop = topOf("shopping-row-${first.item.id}")
            assertTrue(
                "the dragged row must follow the finger (start=$firstTop mid=$draggedTop)",
                draggedTop > firstTop + pitch * 0.5f,
            )

            // The displaced row travels from its old slot into the freed one; the
            // sample must contain an intermediate position, not just the endpoints.
            val siblingTops = mutableListOf<Float>()
            repeat(20) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                siblingTops.add(topOf("shopping-row-${second.item.id}"))
            }
            assertTrue(
                "the displaced row must sit between its old and new slots " +
                    "(before=$secondTop samples=$siblingTops target=${secondTop - pitch})",
                siblingTops.any { it < secondTop - 0.5f && it > secondTop - pitch + 0.5f },
            )
            assertEquals(secondTop - pitch, siblingTops.last(), 1f)

            handle.performTouchInput { up() }
            rule.mainClock.advanceTimeBy(3_000)
            assertEquals(
                listOf(second.item.id, first.item.id),
                d.householdRepo.shoppingItems.value.filterNot { it.isPurchased }.sortedBy { it.sortIndex }.map { it.id },
            )
            assertEquals(secondTop - pitch, topOf("shopping-row-${second.item.id}"), 1f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `releasing between slots settles the dragged row instead of jumping`() {
        setAnimatorScale(1f)
        val d = deps()
        val first = d.householdRepo.addItem("Apples")
        val second = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        val firstTop = topOf("shopping-row-${first.item.id}")
        val pitch = topOf("shopping-row-${second.item.id}") - firstTop

        rule.mainClock.autoAdvance = false
        try {
            val handle = rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
            handle.performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(700)
            // Half a slot: no reorder, only a residual offset to settle.
            handle.performTouchInput { moveBy(Offset(0f, pitch * 0.45f)) }
            rule.mainClock.advanceTimeByFrame()
            handle.performTouchInput { up() }
            rule.mainClock.advanceTimeByFrame()
            val releaseTop = topOf("shopping-row-${first.item.id}")
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            val midTop = topOf("shopping-row-${first.item.id}")
            rule.mainClock.advanceTimeBy(3_000)
            val settledTop = topOf("shopping-row-${first.item.id}")

            assertTrue(
                "the released row must not jump back in the release frame (start=$firstTop " +
                    "release=$releaseTop settled=$settledTop)",
                releaseTop > settledTop + 1f,
            )
            assertTrue(
                "the residual must settle through an intermediate frame " +
                    "(release=$releaseTop mid=$midTop settled=$settledTop)",
                midTop < releaseTop - 0.5f && midTop > settledTop + 0.5f,
            )
            assertEquals(firstTop, settledTop, 1f)
            assertEquals(
                listOf(first.item.id, second.item.id),
                d.householdRepo.shoppingItems.value.filterNot { it.isPurchased }.sortedBy { it.sortIndex }.map { it.id },
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `checking a row moves the next active row through an intermediate frame`() {
        setAnimatorScale(1f)
        val d = deps()
        val first = d.householdRepo.addItem("Apples")
        val second = d.householdRepo.addItem("Bread")
        d.householdRepo.addItem("Carrots")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        val secondTop = topOf("shopping-row-${second.item.id}")
        rule.mainClock.autoAdvance = false
        val tops = mutableListOf<Float>()
        try {
            rule.onNodeWithTag("shopping-row-${first.item.id}").performClick()
            repeat(20) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                rule.onAllNodesWithTag("shopping-row-${second.item.id}")
                    .fetchSemanticsNodes().firstOrNull()?.let { tops.add(it.boundsInRoot.top) }
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        val settled = tops.last()
        assertTrue(
            "the next active row must move up (start=$secondTop settled=$settled)",
            settled < secondTop - 1f,
        )
        assertTrue(
            "the row must move through an intermediate frame (samples=$tops)",
            tops.any { it > settled + 0.5f && it < secondTop - 0.5f },
        )
        assertTrue(
            d.householdRepo.shoppingItems.value.single { it.id == first.item.id }.isPurchased,
        )
    }

    @Test
    fun `holding the drag handle reorders without opening the row menu`() {
        setAnimatorScale(1f)
        val d = deps()
        val first = d.householdRepo.addItem("Apples")
        val second = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()
        val firstTop = topOf("shopping-row-${first.item.id}")
        val pitch = topOf("shopping-row-${second.item.id}") - firstTop

        rule.mainClock.autoAdvance = false
        try {
            val handle = rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
            handle.performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(700)
            rule.onNodeWithTag("shopping-edit-${first.item.id}").assertDoesNotExist()
            handle.performTouchInput { moveBy(Offset(0f, pitch * 1.2f)) }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("shopping-edit-${first.item.id}").assertDoesNotExist()
            handle.performTouchInput { up() }
            rule.mainClock.advanceTimeBy(3_000)
            assertEquals(
                listOf(second.item.id, first.item.id),
                d.householdRepo.shoppingItems.value.filterNot { it.isPurchased }
                    .sortedBy { it.sortIndex }.map { it.id },
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `holding the row body still opens the row menu`() {
        val d = deps()
        val added = d.householdRepo.addItem("Bread")
        rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
        rule.waitForIdle()

        rule.mainClock.autoAdvance = false
        try {
            val row = rule.onNodeWithTag("shopping-row-${added.item.id}")
            row.performTouchInput { down(center) }
            rule.mainClock.advanceTimeBy(700)
            rule.onNodeWithTag("shopping-edit-${added.item.id}").assertExists()
            row.performTouchInput { up() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion drops the released offset without a settle`() {        setAnimatorScale(0f)
        try {
            val d = deps()
            val first = d.householdRepo.addItem("Apples")
            val second = d.householdRepo.addItem("Bread")
            rule.setContent { FrankTheme { ShoppingListPane(deps = d) } }
            rule.waitForIdle()

            val firstTop = topOf("shopping-row-${first.item.id}")
            val pitch = topOf("shopping-row-${second.item.id}") - firstTop

            rule.mainClock.autoAdvance = false
            try {
                val handle = rule.onNodeWithTag("shopping-drag-${first.item.id}", useUnmergedTree = true)
                handle.performTouchInput { down(center) }
                rule.mainClock.advanceTimeBy(700)
                handle.performTouchInput { moveBy(Offset(0f, pitch * 0.45f)) }
                rule.mainClock.advanceTimeByFrame()
                handle.performTouchInput { up() }
                rule.mainClock.advanceTimeByFrame()
                assertEquals(firstTop, topOf("shopping-row-${first.item.id}"), 1f)
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

}
