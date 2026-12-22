package app.frank.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import app.frank.ui.AppMenuActionRow
import app.frank.ui.AppMenuPlate
import app.frank.ui.AppSelectionMenuContent
import app.frank.ui.Dimens
import app.frank.ui.MenuAction
import app.frank.ui.MenuGeometry
import app.frank.ui.MenuOption
import androidx.compose.runtime.remember
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The menu plates at review size. The popup itself is a separate window that this
 * host cannot rasterize, so the captures render the same content composables the
 * popup wraps ([AppSelectionMenuContent], [AppMenuPlate]) inside a plate-width box:
 * that is where the group labels, the group gap and the field row insets live.
 *
 * Opt-in through [VisualReviewGate] like every review class.
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
@OptIn(ExperimentalMaterial3Api::class)
class MenusVisualReview {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `menu groups`() {
        rule.setContent {
            ReviewChrome {
                MenuStage(width = 320.dp) {
                    AppSelectionMenuContent(
                        options = listOf(
                            MenuOption("a", "Friendly coach", "Warm, encouraging tone"),
                            MenuOption("b", "Clinical coach", "Numbers first"),
                            MenuOption("c", "No-nonsense coach"),
                        ).toImmutableList(),
                        selectedKey = "a",
                        onSelectRequest = {},
                        onDismissRequest = {},
                        actions = listOf(
                            MenuAction("Manage personas"),
                            MenuAction("Delete persona", destructive = true),
                        ).toImmutableList(),
                    )
                }
            }
        }
        rule.snap("menu_groups")
    }

    @Test
    fun `menu field geometry`() {
        rule.setContent {
            ReviewChrome {
                // A field-anchored plate is pinned to its field's width, so the
                // options line up with the value above them.
                MenuStage(width = 344.dp) {
                    AppSelectionMenuContent(
                        options = listOf(
                            MenuOption("m", "Moderately active"),
                            MenuOption("l", "Lightly active"),
                            MenuOption("s", "Sedentary"),
                        ).toImmutableList(),
                        selectedKey = "m",
                        onSelectRequest = {},
                        onDismissRequest = {},
                        geometry = MenuGeometry.Field,
                    )
                }
            }
        }
        rule.snap("menu_field_geometry")
    }

    @Test
    fun `menu plate rows`() {
        rule.setContent {
            ReviewChrome {
                MenuStage(width = 280.dp) {
                    AppMenuPlate {
                        val rows = remember {
                            listOf("Edit", "Duplicate", "Delete").toImmutableList()
                        }
                        rows.forEachIndexed { index, label ->
                            AppMenuActionRow(
                                index = index,
                                count = rows.size,
                                label = label,
                                onClick = {},
                                destructive = label == "Delete",
                            )
                        }
                    }
                }
            }
        }
        rule.snap("menu_plate_rows")
    }

    @androidx.compose.runtime.Composable
    private fun MenuStage(width: androidx.compose.ui.unit.Dp, content: @androidx.compose.runtime.Composable () -> Unit) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(Dimens.space24)
        ) {
            Column(Modifier.width(width)) { content() }
        }
    }
}
