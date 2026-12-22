package app.frank.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsToggleable
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExpressiveListItemTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `toggle item merges title into a single toggleable switch target`() {
        rule.setContent {
            FrankTheme {
                ExpressiveToggleItem(
                    title = "Widgets",
                    subtitle = "Show widgets",
                    checked = true,
                    onCheckedChange = {},
                )
            }
        }
        rule.onAllNodes(isToggleable()).assertCountEquals(1)
        rule.onNodeWithText("Widgets")
            .assertIsToggleable()
            .assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
    }

    @Test
    fun `tapping the toggle item fires once with the flipped value`() {
        var clicks = 0
        var last: Boolean? = null
        rule.setContent {
            FrankTheme {
                ExpressiveToggleItem(
                    title = "Widgets",
                    subtitle = "Show widgets",
                    checked = false,
                    onCheckedChange = { last = it; clicks++ },
                )
            }
        }
        rule.onNodeWithText("Widgets").performClick()
        assertEquals(1, clicks)
        assertEquals(true, last)
    }

    @Test
    fun `toggle item accessibility clicks follow current state`() {
        val checked = mutableStateOf(false)
        val changes = mutableListOf<Boolean>()
        rule.setContent {
            FrankTheme {
                ExpressiveToggleItem(
                    title = "Widgets",
                    checked = checked.value,
                    onCheckedChange = {
                        checked.value = it
                        changes += it
                    },
                )
            }
        }

        val row = rule.onNodeWithText("Widgets")
        row.performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(checked.value)
        row.performSemanticsAction(SemanticsActions.OnClick)
        assertFalse(checked.value)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi", fontScale = 2f)
    fun `toggle + detail title wraps without overflow at 200 percent`() {
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(280.dp)) {
                    ExpressiveToggleItem(
                        title = "Health profile",
                        checked = true,
                        onCheckedChange = {},
                        onClick = {},
                        showChevron = true,
                    )
                }
            }
        }

        val layout = textLayout("Health profile")
        assertEquals(2, layout.lineCount)
        assertFalse(layout.hasVisualOverflow)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h1200dp-mdpi", fontScale = 2f)
    fun `group form row and toggle labels fully reflow at 200 percent`() {
        val group = "A long group heading that must remain readable"
        val form = "A long form heading that must remain readable"
        val row = "A long list label wraps fully"
        val supporting = "A long supporting label that must remain readable"
        val toggle = "A long toggle label that must remain readable"
        rule.setContent {
            FrankTheme {
                Column(Modifier.width(280.dp)) {
                    ExpressiveGroupHeader(group)
                    ExpressiveFormRow(
                        title = form,
                        subtitle = supporting,
                        position = StackedListItemPosition.SINGLE,
                        field = {},
                    )
                    ExpressiveListItem(headline = row)
                    ExpressiveToggleItem(title = toggle, checked = false, onCheckedChange = {})
                }
            }
        }

        listOf(group, form, row, supporting, toggle).forEach { text ->
            val layout = textLayout(text)
            assertTrue(
                "$text stayed on one line: size=${layout.size} constraints=" +
                    "${layout.layoutInput.constraints}",
                layout.lineCount > 1,
            )
            assertFalse(
                "$text was truncated: lines=${layout.lineCount} size=${layout.size} " +
                    "constraints=${layout.layoutInput.constraints}",
                layout.hasVisualOverflow,
            )
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        }
    }

    @Test
    fun `toggle + detail row exposes the toggle as a custom action`() {
        var toggled: Boolean? = null
        var opened = 0
        rule.setContent {
            FrankTheme {
                ExpressiveToggleItem(
                    title = "Profile context",
                    subtitle = "Include the profile",
                    checked = true,
                    onCheckedChange = { toggled = it },
                    onClick = { opened++ },
                    showChevron = true,
                )
            }
        }

        val node = rule.onNodeWithText("Profile context")
        val action = node.fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Turn off", action.label)
        action.action()
        assertEquals(false, toggled)
        assertEquals(0, opened)

        node.performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `dropdown item labels both click and long click as change selection`() {
        rule.setContent {
            FrankTheme {
                ExpressiveDropdownItem(
                    title = "Theme",
                    subtitle = "System",
                    options = listOf(MenuOption("system", "System")).toImmutableList(),
                    selectedKey = "system",
                    onSelectRequest = {},
                    tagPrefix = "theme",
                )
            }
        }

        val node = rule.onNodeWithTag("theme-row").fetchSemanticsNode()
        assertEquals("Change selection", node.config[SemanticsActions.OnClick].label)
        assertEquals("Change selection", node.config[SemanticsActions.OnLongClick].label)
    }

    @Test
    fun `titled stack header is a heading and not a click target`() {
        rule.setContent {
            FrankTheme {
                ExpressiveStackedList(
                    items = listOf(
                        ExpressiveListItemModel(headline = "Row", onClick = {}),
                    ).toImmutableList(),
                    title = "Group",
                )
            }
        }

        val header = rule.onNodeWithText("Group").fetchSemanticsNode()
        assertTrue(header.config.contains(SemanticsProperties.Heading))
        assertFalse(header.config.contains(SemanticsActions.OnClick))
    }

    @Test
    fun `selected row exposes the radio role and selected state`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Model",
                    selected = true,
                    selectionRole = Role.RadioButton,
                    onClick = {},
                )
            }
        }

        rule.onNodeWithText("Model")
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    }

    @Test
    fun `ordinary row does not claim a selection state`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(headline = "Open", onClick = {})
            }
        }

        val node = rule.onNodeWithText("Open").fetchSemanticsNode()
        assertFalse(node.config.contains(SemanticsProperties.Selected))
    }

    @Test
    fun `one-line row keeps the M3 56dp minimum height`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Row",
                    modifier = Modifier.testTag("one-line-row"),
                )
            }
        }

        rule.onNodeWithTag("one-line-row").assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun `hub tile is one clickable card target`() {
        var clicks = 0
        rule.setContent {
            FrankTheme {
                HubTile(
                    title = "Goals",
                    value = "2,200 kcal",
                    onClick = { clicks++ },
                    testTag = "hub-tile",
                )
            }
        }

        rule.onNodeWithTag("hub-tile").performClick()
        assertEquals(1, clicks)
        rule.onNodeWithText("2,200 kcal").assertExists()
    }

    @Test
    fun `selectable row opens its leading slot with the M3 control`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Model",
                    selected = true,
                    selectionRole = Role.RadioButton,
                    selectionControlTag = "row-control",
                    onClick = {},
                    modifier = Modifier.testTag("row"),
                )
            }
        }

        val row = rule.onNodeWithTag("row").fetchSemanticsNode()
        val control = rule.onNodeWithTag("row-control", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(
            "the selection control must sit in the leading slot",
            control.boundsInRoot.left < row.boundsInRoot.center.x,
        )
        rule.onNodeWithText("Model").assertIsSelected()
    }

    @Test
    fun `multi-select row carries the checkbox state on the row itself`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Milk",
                    selected = true,
                    selectionRole = Role.Checkbox,
                    selectionControlTag = "row-control",
                    onClick = {},
                    modifier = Modifier.testTag("row"),
                )
            }
        }

        rule.onNodeWithTag("row")
            .assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        rule.onNodeWithTag("row-control", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `overline adds the M3 three-line meta row`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Milk",
                    overlineText = "Needed for curry",
                    supportingText = "1 L",
                    modifier = Modifier.testTag("three-line"),
                )
            }
        }

        rule.onNodeWithText("Needed for curry").assertExists()
        rule.onNodeWithTag("three-line").assertHeightIsAtLeast(88.dp)
    }

    @Test
    fun `stack positions map to the M3 segmented corner set`() {
        val shapes = mutableMapOf<StackedListItemPosition, CornerBasedShape>()
        rule.setContent {
            FrankTheme {
                StackedListItemPosition.entries.forEach { position ->
                    shapes[position] = stackedListItemShapes(position).shape as CornerBasedShape
                }
            }
        }

        val outer = CornerSize(16.dp)
        val inner = CornerSize(4.dp)
        with(shapes.getValue(StackedListItemPosition.SINGLE)) {
            assertEquals(outer, topStart)
            assertEquals(outer, bottomEnd)
        }
        with(shapes.getValue(StackedListItemPosition.TOP)) {
            assertEquals(outer, topStart)
            assertEquals(inner, bottomStart)
        }
        with(shapes.getValue(StackedListItemPosition.MIDDLE)) {
            assertEquals(inner, topStart)
            assertEquals(inner, bottomEnd)
        }
        with(shapes.getValue(StackedListItemPosition.BOTTOM)) {
            assertEquals(inner, topStart)
            assertEquals(outer, bottomEnd)
        }
    }

    @Test
    fun `selection control stays centred on a three-line row`() {
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Spinach",
                    overlineText = "for the chicken noodle soup",
                    supportingText = "200 g",
                    selectionRole = Role.Checkbox,
                    selectionControlTag = "row-control",
                    onClick = {},
                    modifier = Modifier.testTag("row"),
                )
            }
        }

        val row = rule.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot
        val control = rule.onNodeWithTag("row-control", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "control should keep the row's centre on a three-line row " +
                "(row=${row.center.y} control=${control.center.y})",
            kotlin.math.abs(row.center.y - control.center.y) < 4f,
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi", fontScale = 2f)
    fun `overline reflows with large text instead of truncating`() {
        val reason = "for the chicken noodle soup with extra noodles on the side"
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(280.dp)) {
                    ExpressiveListItem(
                        headline = "Spinach",
                        overlineText = reason,
                        supportingText = "200 g",
                    )
                }
            }
        }

        val layout = textLayout(reason)
        assertTrue("overline stayed on one line: ${layout.size}", layout.lineCount > 1)
        assertFalse("overline was truncated", layout.hasVisualOverflow)
        assertEquals(reason.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
    }

    @Test
    fun `labelled row fires its click action through semantics`() {
        var clicks = 0
        rule.setContent {
            FrankTheme {
                ExpressiveListItem(
                    headline = "Open",
                    onClick = { clicks++ },
                    onClickLabel = "Open the row",
                    modifier = Modifier.testTag("row"),
                )
            }
        }

        val node = rule.onNodeWithTag("row")
        assertEquals(
            "Open the row",
            node.fetchSemanticsNode().config[SemanticsActions.OnClick].label,
        )
        node.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, clicks)
    }

    @Test
    fun `color resolver keeps the row ground and applies palette overrides`() {
        val overrideContainer = Color(0xFF010203)
        val overrideLeading = Color(0xFF123456)
        val overrideTrailing = Color(0xFF654321)
        val overrideOverline = Color(0xFF0A0B0C)
        val overrideSelected = Color(0xFF223344)
        val explicitContent = Color(0xFF334455)
        val explicitSupporting = Color(0xFF445566)
        var ground = Color.Unspecified
        var resolved: ListItemColors? = null
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                ground = MaterialTheme.colorScheme.surfaceContainer
                resolved = expressiveListItemColors(
                    rowBackground = ground,
                    contentColor = explicitContent,
                    supportingContentColor = explicitSupporting,
                    colors = ListItemDefaults.segmentedColors(
                        containerColor = overrideContainer,
                        contentColor = Color(0xFF556677),
                        leadingContentColor = overrideLeading,
                        trailingContentColor = overrideTrailing,
                        overlineContentColor = overrideOverline,
                        supportingContentColor = Color(0xFF667788),
                        selectedContainerColor = overrideSelected,
                    ),
                )
            }
        }
        rule.waitForIdle()
        val colors = resolved!!
        assertEquals(ground, colors.containerColor)
        assertEquals(ground, colors.disabledContainerColor)
        assertFalse(colors.containerColor == overrideContainer)
        assertEquals(overrideLeading, colors.leadingContentColor)
        assertEquals(overrideTrailing, colors.trailingContentColor)
        assertEquals(overrideOverline, colors.overlineContentColor)
        assertEquals(overrideSelected, colors.selectedContainerColor)
        assertEquals(explicitContent, colors.contentColor)
        assertEquals(explicitSupporting, colors.supportingContentColor)
    }

    @Test
    fun `sparse palette fills unspecified state slots from segmented defaults`() {
        var defaults: ListItemColors? = null
        var resolved: ListItemColors? = null
        var ground = Color.Unspecified
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                defaults = ListItemDefaults.segmentedColors()
                ground = MaterialTheme.colorScheme.surfaceContainer
                val sparse = ListItemDefaults.segmentedColors().copy(
                    containerColor = Color(0xFF111111),
                    contentColor = Color(0xFF222222),
                    leadingContentColor = Color(0xFF333333),
                    overlineContentColor = Color(0xFF444444),
                    supportingContentColor = Color(0xFF555555),
                    trailingContentColor = Color(0xFF666666),
                    disabledContentColor = Color(0xFF777777),
                    disabledLeadingContentColor = Color(0xFF888888),
                    disabledTrailingContentColor = Color(0xFF999999),
                )
                resolved = expressiveListItemColors(
                    rowBackground = ground,
                    colors = sparse,
                )
            }
        }
        rule.waitForIdle()
        val colors = resolved!!
        val stock = defaults!!
        assertEquals(ground, colors.containerColor)
        assertEquals(ground, colors.disabledContainerColor)
        assertEquals(stock.selectedContainerColor, colors.selectedContainerColor)
        assertEquals(stock.draggedContainerColor, colors.draggedContainerColor)
        assertEquals(stock.disabledSupportingContentColor, colors.disabledSupportingContentColor)
        assertTrue(colors.selectedContainerColor != Color.Unspecified)
    }

    @Test
    fun `disabled row paints the enclosing stack ground`() {
        val expectedGround = Color(0xFF336699)
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                CompositionLocalProvider(LocalExpressiveListRowBackground provides expectedGround) {
                    ExpressiveListItem(
                        headline = "Unavailable",
                        enabled = false,
                        modifier = Modifier.testTag("disabled-row"),
                    )
                }
            }
        }
        rule.waitForIdle()
        val image = rule.onNodeWithTag("disabled-row").captureToImage().asAndroidBitmap()
        val pixel = image.getPixel(image.width - 4, image.height / 2)
        assertTrue(
            "disabled row pixel=${Integer.toHexString(pixel)} expected=" +
                Integer.toHexString(expectedGround.toArgb()),
            androidColorMatches(pixel, expectedGround.toArgb()),
        )
    }

    @Test
    fun `custom contentPadding shifts the row text column`() {
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                ExpressiveListItem(
                    headline = "Padded row",
                    contentPadding = PaddingValues(horizontal = 32.dp),
                    modifier = Modifier.testTag("padded-row"),
                )
            }
        }
        rule.waitForIdle()
        val row = rule.onNodeWithTag("padded-row").fetchSemanticsNode().boundsInRoot
        val text = rule.onNodeWithText("Padded row", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val expected = with(rule.density) { 32.dp.toPx() }
        assertTrue(
            "text inset=${text.left - row.left} expected=$expected",
            kotlin.math.abs((text.left - row.left) - expected) < 2f,
        )
    }

    @Test
    fun `selectable group flag marks the group container`() {
        rule.setContent {
            FrankTheme {
                ExpressiveStackedGroup(
                    modifier = Modifier.testTag("radio-group"),
                    selectableGroup = true,
                ) {
                    ExpressiveListItem(
                        headline = "Option",
                        selectionRole = Role.RadioButton,
                        selected = true,
                        onClick = {},
                    )
                }
            }
        }
        rule.onNodeWithTag("radio-group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
    }

    @Test
    fun `stacked group defaults without selectable group semantics`() {
        rule.setContent {
            FrankTheme {
                ExpressiveStackedGroup(Modifier.testTag("plain-group")) {
                    ExpressiveListItem(headline = "Row")
                }
            }
        }
        val node = rule.onNodeWithTag("plain-group").fetchSemanticsNode()
        assertFalse(node.config.contains(SemanticsProperties.SelectableGroup))
    }

    @Test
    fun `stacked list forwards selectable group flag`() {
        rule.setContent {
            FrankTheme {
                ExpressiveStackedList(
                    items = listOf(ExpressiveListItemModel(headline = "Row")).toImmutableList(),
                    modifier = Modifier.testTag("stacked-list"),
                    selectableGroup = true,
                )
            }
        }
        rule.onNodeWithTag("stacked-list")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
    }

    @Test
    fun `stacked positions match M3 segmented shapes for real counts`() {
        var mismatches: List<String> = emptyList()
        rule.setContent {
            FrankTheme {
                val errors = mutableListOf<String>()
                for (count in 1..5) {
                    for (index in 0 until count) {
                        val untitled =
                            stackedListItemShapes(stackedListItemPosition(index, count))
                        val expectedUntitled =
                            ListItemDefaults.segmentedShapes(index = index, count = count)
                        if (untitled != expectedUntitled) errors += "untitled $index/$count"
                        val titled =
                            stackedListItemShapes(titledStackedListItemPosition(index, count))
                        val expectedTitled = ListItemDefaults.segmentedShapes(
                            index = index + 1,
                            count = count + 1,
                        )
                        if (titled != expectedTitled) errors += "titled $index/$count"
                    }
                }
                mismatches = errors
            }
        }
        rule.waitForIdle()
        assertTrue("shape mismatches: $mismatches", mismatches.isEmpty())
    }

    private fun androidColorMatches(pixel: Int, expected: Int, tolerance: Int = 2): Boolean =
        kotlin.math.abs(AndroidColor.red(pixel) - AndroidColor.red(expected)) <= tolerance &&
            kotlin.math.abs(AndroidColor.green(pixel) - AndroidColor.green(expected)) <= tolerance &&
            kotlin.math.abs(AndroidColor.blue(pixel) - AndroidColor.blue(expected)) <= tolerance

    private fun textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        assertTrue("No text layout for $text", layouts.isNotEmpty())
        return layouts.single()
    }
}
