package app.frank.householdui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.frank.R
import app.frank.chat.rememberDataUrlBitmap
import app.frank.ui.AppIconButton
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.AppTextField
import app.frank.ui.ConditionalActionSlot
import app.frank.ui.Dimens
import app.frank.ui.QuantityUnitFields
import app.frank.ui.QuantityUnitLayout
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.requiredLabel

/** Picked-photo slots the editor accepts, existing images included. */
internal const val MAX_RECIPE_PHOTOS = 10

private const val MAX_INGREDIENT_NAME_CHARS = 150

/**
 * One nutrition total the editor stores for the whole dish, with the labels that
 * render it. [NutritionField] owns the static metadata so the seeded, parsed,
 * validated and rendered copies iterate one list instead of seven duplicates.
 */
internal data class NutritionFieldSpec(
    val field: NutritionField,
    val state: TextFieldState,
) {
    val parsed: Double?
        get() = state.text.toString().trim().ifEmpty { null }?.let(::parseNutritionValue)

    /** Blank is "no value", never an error; anything typed must parse. */
    val valid: Boolean
        get() = state.text.isBlank() || parsed != null
}

/** Nutrition totals in layout order; the tags are the Robolectric selection points. */
enum class NutritionField(
    val labelRes: Int,
    val unitRes: Int,
    val tag: String,
) {
    CALORIES(R.string.recipe_field_calories, R.string.unit_kcal, "recipeCaloriesField"),
    PROTEIN(R.string.recipe_field_protein, R.string.unit_g, "recipeProteinField"),
    CARBS(R.string.recipe_field_carbs, R.string.unit_g, "recipeCarbsField"),
    FAT(R.string.recipe_field_fat, R.string.unit_g, "recipeFatField"),
    FIBER(R.string.recipe_field_fiber, R.string.unit_g, "recipeFiberField"),
    SUGAR(R.string.recipe_field_sugar, R.string.unit_g, "recipeSugarField"),
    SODIUM(R.string.recipe_field_sodium, R.string.unit_mg, "recipeSodiumField"),
}

/**
 * The seven totals in one loop. Above a 1.3× font scale each field takes a full row
 * so its label cannot clip; otherwise they pair up two to a row and an odd last field
 * (sodium) takes the full width.
 */
@Composable
internal fun NutritionFields(fields: List<NutritionFieldSpec>) {
    val stacked = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
        if (stacked) {
            fields.forEach { spec ->
                NutritionTextField(spec, Modifier.fillMaxWidth())
            }
        } else {
            fields.chunked(2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                ) {
                    pair.forEach { spec ->
                        NutritionTextField(
                            spec,
                            if (pair.size == 1) Modifier.fillMaxWidth() else Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NutritionTextField(spec: NutritionFieldSpec, modifier: Modifier = Modifier) {
    AppTextField(
        state = spec.state,
        label = stringResource(spec.field.labelRes),
        trailingIcon = { UnitTrailing(spec.field.unitRes) },
        singleLine = true,
        isError = !spec.valid,
        supportingText = if (!spec.valid) stringResource(R.string.recipe_nutrition_error) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = RoundedCornerShape(Dimens.radiusPanelContent),
        modifier = modifier.testTag(spec.field.tag),
    )
}

@Composable
internal fun RecipePhotosSection(
    images: List<String>,
    pending: Int,
    onAdd: () -> Unit,
    onRemove: (Int) -> Unit,
) {
    // Tile-sized decode, resolved once: an editor thumbnail must not hold a
    // lightbox bitmap and the density read stays out of every row.
    val tilePx = with(LocalDensity.current) { Dimens.recipePhotoSize.roundToPx() }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recipePhotos"),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
        contentPadding = PaddingValues(vertical = Dimens.space4),
    ) {
        itemsIndexed(
            images,
            key = { _, dataUrl -> dataUrl },
            contentType = { _, _ -> "photo" },
        ) { index, dataUrl ->
            Box(Modifier.size(Dimens.recipePhotoSize)) {
                rememberDataUrlBitmap(dataUrl, tilePx, tilePx)?.let { bmp ->
                    Image(
                        bitmap = bmp,
                        contentDescription = stringResource(R.string.recipe_photo_content_desc),
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(Dimens.radiusPanelContent)),
                        contentScale = ContentScale.Crop,
                    )
                } ?: Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(Dimens.radiusPanelContent))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                AppIconButton(
                    onClick = { onRemove(index) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .testTag("recipePhotoRemove-$index"),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.close),
                            contentDescription = stringResource(
                                R.string.recipe_remove_photo,
                                index + 1
                            ),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(Dimens.iconSmall),
                        )
                    }
                }
            }
        }
        if (pending > 0) {
            items(pending, key = { i -> "pending-$i" }, contentType = { "pendingphoto" }) {
                Box(
                    Modifier
                        .size(Dimens.recipePhotoSize)
                        .clip(RoundedCornerShape(Dimens.radiusPanelContent))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    // The M3E loading indicator for the 200ms-5s encode wait; it
                    // replaces the indeterminate circular use (photo encode off-main).
                    AppLoadingIndicator(modifier = Modifier.size(Dimens.iconMedium))
                }
            }
        }
        if (images.size + pending < MAX_RECIPE_PHOTOS) {
            item {
                Box(
                    Modifier
                        .size(Dimens.recipePhotoSize)
                        .clip(RoundedCornerShape(Dimens.radiusPanelContent))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(role = Role.Button, onClick = onAdd)
                        .testTag("recipeAddPhoto"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.add),
                        contentDescription = stringResource(R.string.recipe_add_photo),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Dimens.iconMedium),
                    )
                }
            }
        }
    }
}

/** Unit in the trailing slot, matching the diary's number fields: an M3 suffix
 *  collapses while the field is empty, a trailing label stays visible. */
@Composable
internal fun UnitTrailing(unitRes: Int) {
    Text(
        stringResource(unitRes),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun IngredientRow(
    index: Int,
    draft: IngredientDraft,
    parsedQuantity: Double?,
    canRemove: Boolean,
    onChange: (IngredientDraft) -> Unit,
    onRemove: () -> Unit,
) {
    val nameState = rememberDraftTextFieldState(draft.name) { onChange(draft.copy(name = it)) }
    val quantityState =
        rememberDraftTextFieldState(draft.quantity) { onChange(draft.copy(quantity = it)) }
    val unitState = rememberDraftTextFieldState(draft.unit) { onChange(draft.copy(unit = it)) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            AppTextField(
                state = nameState,
                label = requiredLabel(R.string.shopping_field_name),
                singleLine = true,
                inputTransformation = InputTransformation.maxLengthTrim(MAX_INGREDIENT_NAME_CHARS),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                shape = RoundedCornerShape(Dimens.radiusPanelContent),
                modifier = Modifier
                    .weight(1f)
                    .testTag("recipeIngredientName-$index"),
            )
            ConditionalActionSlot(visible = canRemove) {
                AppIconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("recipeIngredientRemove-$index"),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.close),
                        contentDescription = stringResource(
                            R.string.recipe_remove_ingredient,
                            draft.name.ifBlank { "${index + 1}" },
                        ),
                    )
                }
            }
        }
        QuantityUnitFields(
            quantityState = quantityState,
            unitState = unitState,
            parsedQuantity = parsedQuantity,
            quantityLabel = requiredLabel(R.string.shopping_field_quantity),
            quantityTag = "recipeIngredientQty-$index",
            unitTag = "recipeIngredientUnit-$index",
            layout = QuantityUnitLayout.SIDE_BY_SIDE,
            fieldShape = RoundedCornerShape(Dimens.radiusPanelContent),
        )
    }
}
