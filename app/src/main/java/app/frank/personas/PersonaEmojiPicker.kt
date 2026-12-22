package app.frank.personas

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens
import app.frank.ui.DisabledContentAlpha
import app.frank.ui.animatedGridItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * Curated one-emoji set for coach/persona identity. Food, fitness and a few
 * friendly character faces so the default (🥗) and common custom choices feel
 * at home in the grid.
 */
internal val PersonaEmojis: ImmutableList<String> = listOf(
    "🥗", "🍎", "🥑", "🥦", "🍌", "🍓", "🍊", "🥕",
    "🍗", "🥩", "🥚", "🍚", "🏋", "🏃", "🚴", "🧘",
    "💪", "🤸", "🏊", "🦁", "🦉", "🐢", "🌿", "🍵",
).toImmutableList()

/**
 * Compact emoji picker for a persona. Shows the current emoji on a small
 * tonal surface that matches the Name field's container role (`surfaceContainer`);
 * tapping it opens a dialog grid. Disabled when the editor is read-only, matching
 * the name and prompt fields.
 */
@Composable
fun PersonaEmojiPickerButton(
    emoji: String,
    onEmojiChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.cd_persona_emoji_picker, emoji)

    val contentColor = LocalContentColor.current
    Surface(
        onClick = { open = true },
        enabled = enabled,
        shape = TextFieldDefaults.roundedShape,
        color = if (enabled) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = DisabledContainerAlpha)
        },
        modifier = modifier
            .size(PickerSize)
            .testTag("personaEmojiPicker")
            .semantics(mergeDescendants = true) {
                contentDescription = label
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = emoji,
                style = MaterialTheme.typography.titleLarge,
                color = if (enabled) contentColor else contentColor.copy(alpha = DisabledContentAlpha),
            )
        }
    }

    if (open) {
        EmojiPickerDialog(
            selected = emoji,
            onSelect = {
                onEmojiChange(it)
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun EmojiPickerDialog(
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.persona_emoji_picker_title)) },
        text = {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(GridCellSize),
                modifier = Modifier.heightIn(max = GridMaxHeight),
                contentPadding = PaddingValues(vertical = Dimens.space8),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space8, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                items(
                    PersonaEmojis,
                    key = { it },
                    contentType = { "emoji" },
                ) { emoji ->
                    // The comparison lives in the cell, not in this grid scope.
                    EmojiCell(
                        emoji = emoji,
                        isSelected = { emoji == selected },
                        onSelect = { onSelect(emoji) },
                        modifier = animatedGridItem(),
                    )
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** One grid cell: the selection comparison is read here rather than in the grid
 *  scope. */
@Composable
private fun EmojiCell(
    emoji: String,
    isSelected: () -> Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = isSelected()
    val optionLabel = stringResource(R.string.cd_persona_emoji_option, emoji)
    Surface(
        onClick = onSelect,
        shape = TextFieldDefaults.roundedShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = modifier
            .size(GridCellSize)
            .testTag("personaEmojiOption-$emoji")
            .semantics {
                contentDescription = optionLabel
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = emoji,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

private val PickerSize = 56.dp
private val GridCellSize = 48.dp
private val GridMaxHeight = 280.dp

// Disabled opacities from M3 FilledTextField tokens so the picker button reads as
// part of the same row/field system (component-tokens.md: FilledTextField).
// Container: 0.04f matches DisabledContainerOpacity; content: [DisabledContentAlpha]
// matches DisabledInputOpacity / DisabledLabelOpacity.
private const val DisabledContainerAlpha = 0.04f
