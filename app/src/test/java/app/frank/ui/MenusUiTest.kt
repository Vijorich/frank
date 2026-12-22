package app.frank.ui

import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.frank.ui.Dimens
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalMaterial3Api::class)
class MenusUiTest {

    @get:Rule
    val rule = createComposeRule()

    private class RecordingHaptics : HapticFeedback {
        val events = mutableListOf<HapticFeedbackType>()

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            events += hapticFeedbackType
        }
    }

    @Test
    fun `action menu dismisses first and then fires the action`() {
        var dismissed = false
        var fired = false
        rule.setContent {
            FrankTheme {
                AppActionsMenu(
                    expanded = true,
                    onDismissRequest = { dismissed = true },
                    actions = listOf(MenuAction("Rename") { fired = true }).toImmutableList(),
                )
            }
        }
        rule.onNodeWithText("Rename").performClick()
        assertTrue(dismissed)
        assertTrue(fired)
    }

    @Test
    fun `disabled action renders disabled`() {
        rule.setContent {
            FrankTheme {
                AppActionsMenu(
                    expanded = true,
                    onDismissRequest = {},
                    actions = listOf(MenuAction("Models", enabled = false) {}).toImmutableList(),
                )
            }
        }
        rule.onNodeWithText("Models").assertIsNotEnabled()
    }

    @Test
    fun `selection menu reports the picked option after dismissal`() {
        var dismissed = false
        var picked: String? = null
        rule.setContent {
            FrankTheme {
                AppSelectionMenu(
                    expanded = true,
                    onDismissRequest = { dismissed = true },
                    options = listOf(MenuOption("a", "A"), MenuOption("b", "B")).toImmutableList(),
                    selectedKey = "a",
                    onSelectRequest = { picked = it },
                )
            }
        }
        rule.onNodeWithText("B").performClick()
        assertTrue(dismissed)
        assertEquals("b", picked)
    }

    @Test
    fun `picking an option does not repaint the closing popup`() {
        var expanded by mutableStateOf(true)
        var selected by mutableStateOf("a")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FrankTheme {
                Box {
                    AppSelectionMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        options = listOf(MenuOption("a", "A"), MenuOption("b", "B"))
                            .toImmutableList(),
                        selectedKey = selected,
                        onSelectRequest = { selected = it },
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(400)

        rule.onNodeWithText("B").performClick()
        rule.mainClock.advanceTimeBy(48)

        // The pick applied at once, but the popup is still animating out and keeps the
        // picture it opened with: repainting it here flips the selected row's container,
        // text colour and item shape mid-exit.
        assertEquals("b", selected)
        rule.onNodeWithText("A").assertIsSelected()
        rule.onNodeWithText("B").assertIsNotSelected()

        // The next opening shows the applied choice.
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { expanded = true }
        rule.waitForIdle()
        rule.onNodeWithText("B").assertIsSelected()
        rule.onNodeWithText("A").assertIsNotSelected()
    }

    @Test
    fun `reopening paints the applied choice on its first frame`() {
        var expanded by mutableStateOf(false)
        var selected by mutableStateOf("a")
        // Every value the opening composition ever paints, in composition order.
        val composed = mutableListOf<String?>()
        rule.setContent {
            FrankTheme {
                val shown = rememberSelectionWhileOpen(expanded, selected)
                composed += shown
                Box {
                    AppSelectionMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        options = listOf(MenuOption("a", "A"), MenuOption("b", "B"))
                            .toImmutableList(),
                        selectedKey = shown,
                        onSelectRequest = { selected = it },
                    )
                }
            }
        }

        rule.runOnIdle { expanded = true }
        rule.onNodeWithText("B").performClick()
        rule.waitForIdle()

        rule.runOnIdle { composed.clear() }
        rule.runOnIdle { expanded = true }
        rule.waitForIdle()

        // Not `last()`: a late refresh would also end up correct, but it would first
        // flash the previous choice. The opening frame itself must carry it.
        assertEquals("b", composed.first())
        rule.onNodeWithText("B").assertIsSelected()
    }

    @Test
    fun `anchored selection menu fires selection and dismissal`() {
        var expandedState = true
        var picked: String? = null
        rule.setContent {
            FrankTheme {
                Box {
                    AppSelectionMenu(
                        expanded = expandedState,
                        onDismissRequest = { expandedState = false },
                        options = listOf(
                            MenuOption("k1", "Kind 1"),
                            MenuOption("k2", "Kind 2", "https://example.com")
                        ).toImmutableList(),
                        selectedKey = "k2",
                        onSelectRequest = { picked = it },
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("https://example.com").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Kind 1").performClick()
        assertEquals("k1", picked)
        assertTrue(!expandedState)
    }

    @Test
    fun `action menu renders disabled placeholder`() {
        rule.setContent {
            FrankTheme {
                AppActionsMenu(
                    expanded = true,
                    onDismissRequest = {},
                    actions = listOf(
                        MenuAction(
                            "No matches",
                            enabled = false
                        ) {}).toImmutableList(),
                )
            }
        }
        rule.onNodeWithText("No matches").assertIsNotEnabled()
    }

    @Test
    fun `menus use M3 geometry with fully rounded lone items`() {
        fun radii(shape: Shape): List<Float> {
            val o = shape.createOutline(
                androidx.compose.ui.geometry.Size(300f, 300f),
                LayoutDirection.Ltr,
                Density(1f),
            ) as Outline.Rounded
            return listOf(
                o.roundRect.topLeftCornerRadius.x,
                o.roundRect.topRightCornerRadius.x,
                o.roundRect.bottomLeftCornerRadius.x,
                o.roundRect.bottomRightCornerRadius.x,
            )
        }

        lateinit var loneItem: androidx.compose.material3.MenuItemShapes
        lateinit var leadingItem: androidx.compose.material3.MenuItemShapes
        lateinit var trailingItem: androidx.compose.material3.MenuItemShapes
        lateinit var group: androidx.compose.material3.MenuGroupShapes
        rule.setContent {
            FrankTheme {
                loneItem = appMenuItemShapes(index = 0, count = 1)
                leadingItem = appMenuItemShapes(index = 0, count = 2)
                trailingItem = appMenuItemShapes(index = 1, count = 2)
                group = appMenuGroupShapes(index = 0, count = 1)
            }
        }

        // A lone item is both first and last: full CornerMedium rounding, unlike the
        // library's 4dp standalone shape, so its hover band reads as rounded.
        assertEquals(listOf(12f, 12f, 12f, 12f), radii(loneItem.shape))
        assertEquals(listOf(12f, 12f, 12f, 12f), radii(loneItem.selectedShape))
        assertEquals(listOf(12f, 12f, 4f, 4f), radii(leadingItem.shape))
        assertEquals(listOf(4f, 4f, 12f, 12f), radii(trailingItem.shape))
        assertEquals(listOf(16f, 16f, 16f, 16f), radii(group.shape))
        assertEquals(listOf(8f, 8f, 8f, 8f), radii(group.inactiveShape))
    }

    /** The popup window's screen position is not modelled by Robolectric, so the drag
     *  geometry can only be exercised in one window: the row and the same menu rows and
     *  drag effect the popup uses are composed together, and the real gesture is injected. */
    @Composable
    private fun DragSelectHarness(
        state: RowMenuState,
        onDismiss: () -> Unit,
        enabled: Boolean = true,
        onRowClick: (() -> Unit)? = null,
        haptics: RecordingHaptics? = null,
        onDragFire: (() -> Unit)? = null,
        onFire: () -> Unit,
    ) {
        val resolvedHaptics = haptics ?: LocalHapticFeedback.current
        CompositionLocalProvider(LocalHapticFeedback provides resolvedHaptics) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.padding(top = 200.dp)) {
                    ExpressiveListItem(
                        headline = "Action",
                        modifier = Modifier.testTag("menu-row"),
                        menuState = state,
                        onClick = onRowClick,
                        onLongClickLabel = "More",
                    )
                    if (state.expanded) {
                        MenuDragSelectEffect(state) { index ->
                            onDismiss()
                            if (index == 0 && enabled) (onDragFire ?: onFire)()
                        }
                        AppMenuPlate {
                            AppMenuActionRow(
                                index = 0,
                                count = 1,
                                label = "Action",
                                onClick = {
                                    onDismiss()
                                    if (enabled) onFire()
                                },
                                enabled = enabled,
                                dragState = state,
                                modifier = Modifier.testTag("menu-item"),
                            )
                        }
                    }
                }
            }
        }
    }

    /** Opens the row's menu with the finger still down and lets the composition settle
     *  so the menu rows have reported their bounds. */
    private fun longPressRow() {
        rule.onNodeWithTag("menu-row").performTouchInput { down(center) }
        // The long-press timeout runs on the main clock, not the event timeline.
        rule.mainClock.advanceTimeBy(ViewConfiguration.getLongPressTimeout().toLong() + 100)
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    private fun dragRow(block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("menu-row").performTouchInput(block)
        rule.waitForIdle()
    }

    /** Holds an item in an already-open menu long enough to arm drag-select. */
    private fun holdMenuItem() {
        rule.onNodeWithTag("menu-item").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(ViewConfiguration.getLongPressTimeout().toLong() + 100)
        rule.waitForIdle()
    }

    private fun dragMenuItem(block: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("menu-item").performTouchInput(block)
        rule.waitForIdle()
    }

    @Test
    fun `drag over an item highlights it and release fires the action`() {
        var dismissed = false
        var dragFires = 0
        var clickFires = 0
        val haptics = RecordingHaptics()
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = {
                        dismissed = true
                        state.close()
                    },
                    haptics = haptics,
                    onDragFire = { dragFires++ },
                    onFire = { clickFires++ },
                )
            }
        }

        longPressRow()
        assertTrue(state.expanded)
        dragRow { moveBy(Offset(0f, 60.dp.toPx())) }
        assertEquals(0, state.hoveredItem)
        assertTrue(haptics.events.contains(HapticFeedbackType.SegmentTick))

        dragRow { up() }
        assertTrue(dismissed)
        assertEquals(1, dragFires)
        assertEquals(0, clickFires)
        assertTrue(!state.expanded)
        assertEquals(HapticFeedbackType.Confirm, haptics.events.last())
    }

    @Test
    fun `release over a disabled action closes without hover or confirmation`() {
        var fired = false
        val haptics = RecordingHaptics()
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    enabled = false,
                    onDismiss = { state.close() },
                    haptics = haptics,
                    onFire = { fired = true },
                )
            }
        }

        longPressRow()
        dragRow { moveBy(Offset(0f, 60.dp.toPx())) }
        assertNull(state.hoveredItem)
        assertTrue(haptics.events.none { it == HapticFeedbackType.SegmentTick })

        dragRow { up() }
        assertTrue(!fired)
        assertTrue(!state.expanded)
        assertTrue(haptics.events.none { it == HapticFeedbackType.SegmentTick })
        assertTrue(haptics.events.none { it == HapticFeedbackType.Confirm })
    }

    @Test
    fun `release between items closes without firing anything`() {
        var fired = false
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onFire = { fired = true },
                )
            }
        }

        longPressRow()
        // The row is 48dp tall; the menu starts below it, so 20dp stays in the gap.
        dragRow { moveBy(Offset(0f, 20.dp.toPx())) }
        assertEquals(null, state.hoveredItem)

        dragRow { up() }
        assertTrue(!fired)
        assertTrue(!state.expanded)
    }

    @Test
    fun `menu opened by tap still selects after a hold and drag`() {
        var fired = false
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onRowClick = { state.openAtLastPress() },
                    onFire = { fired = true },
                )
            }
        }

        rule.onNodeWithTag("menu-row").performClick()
        assertTrue(state.expanded)

        // A fresh press that starts inside the already-open menu must drag-select too.
        holdMenuItem()
        dragMenuItem { moveBy(Offset(0f, 20.dp.toPx())) }
        assertEquals(0, state.hoveredItem)

        dragMenuItem { up() }
        assertTrue(fired)
        assertTrue(!state.expanded)
    }

    @Test
    fun `ordinary tap on a drag-enabled item still fires exactly once`() {
        var fires = 0
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onRowClick = { state.openAtLastPress() },
                    onFire = { fires++ },
                )
            }
        }

        rule.onNodeWithTag("menu-row").performClick()
        rule.onNodeWithTag("menu-item").performClick()
        rule.waitForIdle()

        assertEquals(1, fires)
        assertTrue(!state.expanded)
    }

    @Test
    fun `quick swipe inside a tap-opened menu does not drag-select`() {
        var dragFires = 0
        var clickFires = 0
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onRowClick = { state.openAtLastPress() },
                    onDragFire = { dragFires++ },
                    onFire = { clickFires++ },
                )
            }
        }

        rule.onNodeWithTag("menu-row").performClick()
        rule.onNodeWithTag("menu-item").performTouchInput {
            down(center)
            moveBy(Offset(0f, 40.dp.toPx()))
            up()
        }
        rule.waitForIdle()

        assertEquals(0, dragFires)
        assertEquals(0, clickFires)
    }

    @Test
    fun `release resolves at the up position without a final move event`() {
        var fired = false
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onFire = { fired = true },
                )
            }
        }

        longPressRow()
        // ACTION_UP carries a new position but no ACTION_MOVE follows it.
        dragRow {
            updatePointerTo(0, center + Offset(0f, 60.dp.toPx()))
            up()
        }

        assertTrue(fired)
        assertTrue(!state.expanded)
    }

    @Test
    fun `a closed-row swipe leaves no cancellation for the next opening`() {
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onRowClick = { state.openAtLastPress() },
                    onFire = {},
                )
            }
        }

        rule.onNodeWithTag("menu-row").performTouchInput {
            down(center)
            moveBy(Offset(0f, 80.dp.toPx()))
            up()
        }
        rule.waitForIdle()
        assertNull(state.pendingSelection)

        rule.onNodeWithTag("menu-row").performClick()
        rule.waitForIdle()
        assertTrue(state.expanded)
    }

    @Test
    fun `closing during a drag resets the gesture before the next press`() {
        val state = RowMenuState()
        rule.setContent {
            FrankTheme {
                DragSelectHarness(
                    state = state,
                    onDismiss = { state.close() },
                    onFire = {},
                )
            }
        }

        longPressRow()
        dragRow { moveBy(Offset(0f, 60.dp.toPx())) }
        assertTrue(state.isDragging)

        rule.runOnIdle { state.close() }
        assertTrue(!state.isDragging)
        dragRow { up() }
    }

    @Test
    fun `long selection menu scrolls to its last option`() {
        val options = (0 until 30).map { MenuOption(it, "Option $it") }.toImmutableList()
        rule.setContent {
            FrankTheme {
                Box(Modifier.fillMaxSize()) {
                    AppSelectionMenu(
                        expanded = true,
                        onDismissRequest = {},
                        options = options,
                        selectedKey = 0,
                        onSelectRequest = {},
                    )
                }
            }
        }

        rule.onNodeWithText("Option 29").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `quick swipe in a scrollable menu scrolls without selecting`() {
        var picked: Int? = null
        val options = (0 until 30).map { MenuOption(it, "Option $it") }.toImmutableList()
        rule.setContent {
            FrankTheme {
                Box(Modifier.fillMaxSize()) {
                    AppSelectionMenu(
                        expanded = true,
                        onDismissRequest = {},
                        options = options,
                        selectedKey = 0,
                        onSelectRequest = { picked = it },
                    )
                }
            }
        }

        rule.onNodeWithText("Option 10").performTouchInput {
            down(center)
            moveBy(Offset(0f, -200.dp.toPx()))
            up()
        }
        rule.waitForIdle()

        assertNull(picked)
        rule.onNodeWithText("Option 29").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `field geometry pins the plate and its rows to the field width`() {
        rule.setContent {
            FrankTheme {
                Box(Modifier.fillMaxSize()) {
                    AppSelectionMenu(
                        expanded = true,
                        onDismissRequest = {},
                        options = listOf(MenuOption("a", "A"), MenuOption("b", "B"))
                            .toImmutableList(),
                        selectedKey = "a",
                        onSelectRequest = {},
                        geometry = MenuGeometry.Field,
                        menuWidth = 300.dp,
                    )
                }
            }
        }
        rule.waitForIdle()

        // The plate is pinned to 300dp; a selectable row paints inside M3's 4dp
        // horizontal item inset, so its own node is 8dp narrower. Without the pin the
        // row would be content-sized (112dp-280dp), so this proves the field width.
        val rowWidth = rule.onNodeWithText("B").fetchSemanticsNode().size.width
        assertEquals(with(rule.density) { 292.dp.roundToPx() }, rowWidth)
    }

    @Test
    fun `grouped menu shapes use the native active and inactive geometry`() {
        lateinit var leading: androidx.compose.material3.MenuGroupShapes
        lateinit var trailing: androidx.compose.material3.MenuGroupShapes
        rule.setContent {
            FrankTheme {
                leading = appMenuGroupShapes(index = 0, count = 2)
                trailing = appMenuGroupShapes(index = 1, count = 2)
            }
        }

        assertEquals(true, leading.shape != leading.inactiveShape)
        assertTrue(trailing.shape != trailing.inactiveShape)
    }

    @Test
    fun `grouped action menu renders its labels and fires its rows`() {
        var fired: String? = null
        rule.setContent {
            FrankTheme {
                AppActionsMenu(
                    expanded = true,
                    onDismissRequest = {},
                    groups = listOf(
                        MenuActionGroup(
                            label = "Chat",
                            actions = listOf(
                                MenuAction("Rename") { fired = "rename" },
                            ).toImmutableList(),
                        ),
                        MenuActionGroup(
                            label = "Coach",
                            actions = listOf(
                                MenuAction("Model") { fired = "model" },
                            ).toImmutableList(),
                        ),
                    ).toImmutableList(),
                )
            }
        }

        rule.onNodeWithText("Chat").assertIsDisplayed()
        rule.onNodeWithText("Coach").assertIsDisplayed()
        rule.onNodeWithText("Model").performClick()
        assertEquals("model", fired)
    }

    @Test
    fun `selection menu keeps its action group as a second plate`() {
        var picked: String? = null
        var actionFired = false
        rule.setContent {
            FrankTheme {
                AppSelectionMenu(
                    expanded = true,
                    onDismissRequest = {},
                    options = listOf(MenuOption("a", "A"), MenuOption("b", "B")).toImmutableList(),
                    selectedKey = "a",
                    onSelectRequest = { picked = it },
                    actions = listOf(MenuAction("Manage") { actionFired = true }).toImmutableList(),
                )
            }
        }

        rule.onNodeWithText("Manage").performClick()
        assertTrue(actionFired)
        assertNull(picked)
    }

    @Test
    fun `a cascading row opens its child and the child pick fires only the child`() {
        var picked: String? = null
        var parentFired = false
        rule.setContent {
            FrankTheme {
                Box(Modifier.fillMaxSize()) {
                    AppActionsMenu(
                        expanded = true,
                        onDismissRequest = {},
                        groups = listOf(
                            MenuActionGroup(
                                label = "Coach",
                                actions = listOf(
                                    MenuAction(
                                        label = "Persona",
                                        submenu = { scope ->
                                            AppSelectionMenuContent(
                                                options = listOf(
                                                    MenuOption("a", "Alpha"),
                                                    MenuOption("b", "Beta"),
                                                ).toImmutableList(),
                                                selectedKey = "a",
                                                onSelectRequest = { picked = it },
                                                onDismissRequest = { scope.dismiss() },
                                                dragState = scope.menuState,
                                            )
                                        },
                                        onClick = { parentFired = true },
                                    ),
                                ).toImmutableList(),
                            ),
                        ).toImmutableList(),
                    )
                }
            }
        }

        // The row carries a spoken affordance for what it opens.
        rule.onNodeWithContentDescription("Opens submenu").assertExists()

        // The parent row opens the child instead of firing.
        rule.onNodeWithText("Persona").performClick()
        assertTrue(!parentFired)
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Beta").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Beta").performClick()
        assertEquals("b", picked)
        assertTrue(!parentFired)
        // The pick closed the child, and the parent menu stays open behind it.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Beta").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, rule.onAllNodesWithText("Persona").fetchSemanticsNodes().size)
    }

    @Test
    fun `drag indices run across groups in order`() {
        val groups = listOf(
            MenuActionGroup(
                label = "Chat",
                actions = listOf(
                    MenuAction("Rename") {},
                    MenuAction("History") {},
                ).toImmutableList(),
            ),
            MenuActionGroup(
                label = "Coach",
                actions = listOf(
                    MenuAction("Persona") {},
                    MenuAction("Model") {},
                    MenuAction("Knowledge") {},
                ).toImmutableList(),
            ),
        )

        // The second group's first row is index 2: the first group's two rows come first.
        assertEquals(listOf(0, 2, 5), menuGroupDragBases(groups))
    }

    @Test
    fun `selector opens a plate as wide as its field`() {
        var selected by mutableStateOf<String?>("a")
        rule.setContent {
            FrankTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(Dimens.space24)
                ) {
                    DropdownSelector(
                        options = listOf("a" to "Alpha", "b" to "Beta").toImmutableList(),
                        selected = selected,
                        onSelect = { selected = it },
                        label = "Choice",
                    )
                }
            }
        }

        // The field's own text leaves the a11y tree; the tap overlay is its single node.
        rule.onNodeWithContentDescription("Choice: Alpha").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Beta").fetchSemanticsNodes().isNotEmpty()
        }

        // The plate is pinned to the field: a row is the field's width minus its own
        // 2x4dp selectable inset. A content-sized menu would stop at 280dp instead.
        val fieldWidth = rule.onNodeWithContentDescription("Choice: Alpha")
            .fetchSemanticsNode()
            .size
            .width
        val rowWidth = rule.onNodeWithText("Beta").fetchSemanticsNode().size.width
        assertEquals(fieldWidth - with(rule.density) { 8.dp.roundToPx() }, rowWidth)
    }
}
