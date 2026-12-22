package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.frank.R
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height

/** Previews for the shared atoms that lacked previews: the expressive
 *  list item, the macro bar, and the menus/selector row surfaces they compose. */
@Preview(showBackground = true)
@Composable
private fun ExpressiveListItemPreview() {
    FrankTheme {
        Column(Modifier.padding(16.dp)) {
            ExpressiveListItem(
                headline = "Rolled oats",
                supportingText = "300 kcal · 10 g protein",
                onClick = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun MacroBarPreview() {
    FrankTheme {
        Column(Modifier.padding(16.dp)) {
            MacroBar(
                label = "Calories",
                valueText = "1 240",
                caption = "of 2 000 kcal",
                progress = 0.62f,
                color = MaterialTheme.colorScheme.primary,
                ceiling = true,
            )
            Spacer(Modifier.height(12.dp))
            MacroBar(
                label = "Protein",
                valueText = "58",
                caption = "of 120 g",
                progress = 0.48f,
                color = MaterialTheme.colorScheme.tertiary,
                ceiling = false,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ExpressiveStackedListPreview() {
    FrankTheme {
        Column(Modifier.padding(16.dp)) {
            ExpressiveStackedList(
                items = kotlinx.collections.immutable.persistentListOf(
                    ExpressiveListItemModel(
                        headline = "Breakfast",
                        supportingText = "Oats with milk",
                        leadingIcon = ImageVector.vectorResource(R.drawable.restaurant),
                    ),
                    ExpressiveListItemModel(
                        headline = "Lunch",
                        supportingText = "Lentil soup",
                        leadingIcon = ImageVector.vectorResource(R.drawable.restaurant),
                    ),
                ),
            )
        }
    }
}
