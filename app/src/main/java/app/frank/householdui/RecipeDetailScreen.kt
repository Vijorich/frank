@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package app.frank.householdui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FlexibleBottomAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.MealSlot
import app.frank.household.MenuSlotOrder
import app.frank.household.RecipeDraft
import app.frank.household.mealType
import app.frank.settings.LocalDateFormat
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppIconButton
import app.frank.ui.MenuAction
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.CalloutInline
import app.frank.ui.DataPanel
import app.frank.ui.DateFieldButton
import app.frank.ui.DropdownSelector
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FrankTextStyles
import app.frank.ui.SectionHeader
import app.frank.ui.TonalAvatar
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

class RecipeDetailScreenDeps(
    val householdRepo: HouseholdRepository,
    /** Diary zone: the menu-plan week in MenuPlan uses it, so "today" in the plan
     *  dialog must not silently follow the device zone instead. */
    val zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
    /** Today for the plan dialog's seven-day choices; tests pin a fixed date so
     *  the picked day does not depend on when the suite runs. */
    val today: () -> java.time.LocalDate = { java.time.LocalDate.now(zone()) },
) {
    companion object {
        fun fromGraph() = RecipeDetailScreenDeps(
            App.graph.householdRepo,
            zone = { App.graph.nutritionRepo.zone() },
        )
    }
}

@Composable
fun RecipeDetailScreen(
    recipeId: String,
    onBack: () -> Unit,
    onPlanned: (JournalMarks) -> Unit = {},
    /** A delete pops this screen and its snackbar host with it; Nav parks the undo
     *  payload for the recipes pane, where the disappearing row is visible. */
    onDeleted: (RecipeDeleted) -> Unit = {},
    deps: RecipeDetailScreenDeps = RecipeDetailScreenDeps.fromGraph(),
    vm: RecipeDetailViewModel = viewModel(key = recipeId) {
        RecipeDetailViewModel(deps, recipeId)
    },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val undoMsg = stringResource(R.string.household_undo_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val undoFailedMsg = stringResource(R.string.household_undo_failed)
    val mergeFailedMsg = stringResource(R.string.merge_failed)

    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is RecipeDetailEffect.JournalUndo ->
                offerJournalUndo(
                    this,
                    deps.householdRepo,
                    effect.marks,
                    undoMsg,
                    undoLabel,
                    undoFailedMsg,
                    onSuccess = vm::clearIngredientsAdded,
                )
            // Planning pops this screen and its snackbar host with it: the caller
            // (Nav) hands the journal window to the destination pane, which hosts
            // the undo where the planned slot is visible.
            is RecipeDetailEffect.Planned -> onPlanned(effect.marks)
            // Deleting pops too (§5.7 undo-first): the undo lands on the list.
            is RecipeDetailEffect.Deleted -> onDeleted(effect.deleted)
        }
    }

    RecipeDetailContent(
        state = state,
        repo = deps.householdRepo,
        onBack = onBack,
        snackbarHostState = snackbar.host,
        onSetEditing = vm::setEditing,
        onOpenPlanning = vm::openPlanning,
        onDismissPlanning = vm::dismissPlanning,
        onAddIngredients = vm::addIngredientsToShoppingList,
        onPlan = vm::planTo,
        onDelete = vm::delete,
        onUpdate = vm::update,
        onMergeTopHint = {
            // The dialog stays open on a no-op merge; say why instead of dismissing.
            if (!vm.mergeTopHint()) snackbar.show(mergeFailedMsg, replace = true)
        },
        onKeepTopHint = vm::keepTopHint,
        onToggleFavorite = vm::toggleFavorite,
        today = deps.today(),
    )
}

/** Stateless recipe-detail renderer; mutations live in [RecipeDetailViewModel]. */
@Composable
internal fun RecipeDetailContent(
    state: RecipeDetailUiState,
    repo: HouseholdRepository,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState,
    onSetEditing: (Boolean) -> Unit,
    onOpenPlanning: () -> Unit,
    onDismissPlanning: () -> Unit,
    onAddIngredients: () -> Unit,
    onPlan: (java.time.LocalDate, MealSlot, Double) -> Unit,
    onDelete: () -> Unit,
    onUpdate: (RecipeDraft) -> Unit,
    onMergeTopHint: () -> Unit,
    onKeepTopHint: () -> Unit,
    onToggleFavorite: () -> Unit,
    today: java.time.LocalDate,
    modifier: Modifier = Modifier,
) {
    val products = state.products
    val recipe = state.recipe
    val editing = state.editing
    val planning = state.planning
    val mergeHints = state.mergeHints

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            recipe?.title ?: stringResource(R.string.recipe_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        AppIconButton(onClick = onBack) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }
                    },
                    actions = {
                        if (recipe != null) {
                            // The favorite mark is the one frequent action, so it stays
                            // on the bar; editing and delete live in the overflow.
                            AppIconButton(
                                onClick = onToggleFavorite,
                                modifier = Modifier.testTag("recipeFavoriteButton"),
                            ) {
                                Icon(
                                    ImageVector.vectorResource(
                                        if (recipe.isFavorite) R.drawable.star_fill
                                        else R.drawable.star_outline
                                    ),
                                    contentDescription = stringResource(
                                        if (recipe.isFavorite) R.string.cd_unfavorite
                                        else R.string.cd_favorite
                                    ),
                                    tint = if (recipe.isFavorite) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            // One overflow owns every recipe action. Editing is rare
                            // on the reading screen; Delete is destructive. Both stay
                            // behind the menu, off the primary path (DESIGN.md §5.4).
                            var moreOpen by remember { mutableStateOf(false) }
                            Box {
                                AppIconButton(
                                    onClick = { moreOpen = true },
                                    modifier = Modifier.testTag("recipeMoreButton"),
                                ) {
                                    Icon(
                                        ImageVector.vectorResource(R.drawable.more_vert),
                                        contentDescription = stringResource(R.string.cd_more),
                                    )
                                }
                                AppActionsMenu(
                                    expanded = moreOpen,
                                    onDismissRequest = { moreOpen = false },
                                    actions = listOf(
                                        MenuAction(
                                            stringResource(R.string.recipe_edit),
                                            tag = "recipeEditButton",
                                        ) {
                                            moreOpen = false
                                            onSetEditing(true)
                                        },
                                        MenuAction(
                                            stringResource(R.string.recipe_delete),
                                            destructive = true,
                                        ) {
                                            moreOpen = false
                                            // §5.7 undo-first: the delete is immediate
                                            // and the undo snackbar follows on the list.
                                            onDelete()
                                        },
                                    ).toImmutableList(),
                                )
                            }
                        }
                    },
                )
                // A failed write made from this pushed screen must be visible here,
                // not only on the Home tab root behind it.
                HouseholdWriteFailedBanner(repo)
            }
        },
        bottomBar = {
            if (recipe != null) {
                RecipeBottomBar(
                    onAddIngredients = onAddIngredients,
                    onPlan = onOpenPlanning,
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (recipe == null) {
                EmptyState(
                    title = stringResource(R.string.recipe_detail_missing),
                    description = stringResource(R.string.recipe_detail_missing_desc),
                    icon = ImageVector.vectorResource(R.drawable.restaurant),
                )
            } else {
                val servingsText = recipe.servings?.let {
                    stringResource(
                        R.string.recipe_detail_servings,
                        HouseholdRepository.formatQuantity(it, uiLocale())
                    )
                }
                val timeText = recipe.timeMinutes?.let {
                    stringResource(R.string.recipe_detail_time, it)
                }
                val kcalText = recipe.caloriesKcal?.let {
                    stringResource(
                        R.string.recipe_nutrition_calories,
                        HouseholdRepository.formatQuantity(it, uiLocale())
                    )
                }
                val macroTexts = listOfNotNull(
                    recipe.proteinG?.let {
                        stringResource(
                            R.string.recipe_nutrition_protein,
                            HouseholdRepository.formatQuantity(it, uiLocale())
                        )
                    },
                    recipe.carbsG?.let {
                        stringResource(
                            R.string.recipe_nutrition_carbs,
                            HouseholdRepository.formatQuantity(it, uiLocale())
                        )
                    },
                    recipe.fatG?.let {
                        stringResource(
                            R.string.recipe_nutrition_fat,
                            HouseholdRepository.formatQuantity(it, uiLocale())
                        )
                    },
                    recipe.fiberG?.let {
                        stringResource(
                            R.string.recipe_nutrition_fiber,
                            HouseholdRepository.formatQuantity(it, uiLocale())
                        )
                    },
                    recipe.sugarG?.let {
                        stringResource(
                            R.string.recipe_nutrition_sugar,
                            HouseholdRepository.formatQuantity(it, uiLocale())
                        )
                    },
                    recipe.sodiumMg?.let {
                        stringResource(
                            R.string.recipe_nutrition_sodium,
                            HouseholdRepository.formatQuantity(it, uiLocale())
                        )
                    },
                )
                Column(
                    modifier = Modifier
                        // Reading content (steps, notes, ingredients): the 640dp reading
                        // token, not the 760dp list token.
                        .contentColumn()
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (recipe.images.isNotEmpty()) {
                        Spacer(Modifier.height(Dimens.space16))
                        RecipeImages(recipe.images.toImmutableList())
                    }
                    val leadText = kcalText ?: servingsText ?: timeText
                    if (leadText != null) {
                        val heroMeta = when {
                            kcalText != null -> listOfNotNull(servingsText, timeText)
                            // Without calories the lead takes the first meta line.
                            servingsText != null && timeText != null -> listOf(timeText)
                            else -> emptyList()
                        }
                        RecipeSummaryPanel(
                            leadText = leadText,
                            metaTexts = heroMeta.toImmutableList(),
                            macroTexts = macroTexts.toImmutableList(),
                        )
                    }
                    if (recipe.ingredients.isNotEmpty()) {
                        SectionHeader(stringResource(R.string.recipe_detail_ingredients))
                        val productsById =
                            remember(state.products) { state.products.associateBy { it.id } }
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                        ) {
                            recipe.ingredients.forEachIndexed { index, ingredient ->
                                val product = productsById[ingredient.productId]
                                RecipeInfoRow(
                                    index = index,
                                    count = recipe.ingredients.size,
                                    // A product can vanish (deleted on another screen); the
                                    // row must still say what it was, not render blank.
                                    title = product?.name?.takeIf { it.isNotBlank() }
                                        ?: stringResource(R.string.recipe_ingredient_removed),
                                    supporting = quantityUnitText(ingredient, product),
                                    modifier = Modifier
                                        .padding(horizontal = Dimens.space16)
                                        .testTag("recipe-ingredient-$index"),
                                )
                            }
                        }
                    }
                    state.ingredientsAdded?.let { result ->
                        CalloutInline(
                            message = if (result.allOnList) {
                                stringResource(R.string.recipe_add_ingredients_on_list)
                            } else {
                                stringResource(
                                    R.string.recipe_add_ingredients_done,
                                    result.newCount,
                                    result.mergedCount
                                )
                            },
                            modifier = Modifier
                                .padding(
                                    horizontal = Dimens.space16,
                                    vertical = Dimens.space8,
                                )
                                .testTag("recipeAddIngredientsResult"),
                        )
                    }
                    if (recipe.steps.isNotEmpty()) {
                        SectionHeader(stringResource(R.string.recipe_detail_steps))
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                        ) {
                            recipe.steps.forEachIndexed { index, step ->
                                RecipeStepRow(
                                    index = index,
                                    count = recipe.steps.size,
                                    number = index + 1,
                                    step = step,
                                    modifier = Modifier
                                        .padding(horizontal = Dimens.space16)
                                        .testTag("recipe-step-$index"),
                                )
                            }
                        }
                    }
                    recipe.notes?.let { notes ->
                        SectionHeader(stringResource(R.string.recipe_detail_notes))
                        DataPanel {
                            Text(
                                notes,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Spacer(Modifier.height(Dimens.space24))
                }
            }
        }
    }

    if (editing && recipe != null) {
        val initial = recipeEditorInitial(recipe, products, uiLocale())
        key(recipe.id) {
            RecipeEditorDialog(
                initial = initial,
                editing = true,
                onConfirm = onUpdate,
                onDismiss = { onSetEditing(false) },
            )
        }
    }

    if (planning && recipe != null) {
        RecipePlanDialog(
            recipeTitle = recipe.title,
            today = today,
            onConfirm = onPlan,
            onDismiss = onDismissPlanning,
        )
    }

    val pendingHint = mergeHints.firstOrNull()
    if (pendingHint != null) {
        MergeHintDialog(
            createdName = pendingHint.created.name,
            looksLikeName = pendingHint.looksLike.name,
            onMerge = onMergeTopHint,
            onKeep = onKeepTopHint,
        )
    }
}

/** Quiet serving and nutrition facts; recipe detail has no product-level hero. */
@Composable
private fun RecipeSummaryPanel(
    leadText: String,
    metaTexts: ImmutableList<String>,
    macroTexts: ImmutableList<String>,
) {
    DataPanel(
        modifier = Modifier
            .padding(top = Dimens.space16)
            .testTag("recipeHeroPanel"),
    ) {
        Text(
            leadText,
            style = FrankTextStyles.widgetValue(MaterialTheme.typography),
            color = MaterialTheme.colorScheme.onSurface,
        )
        metaTexts.forEach { text ->
            Text(
                text,
                style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (macroTexts.isNotEmpty()) {
            Spacer(Modifier.height(Dimens.space16))
            val largeText = LocalDensity.current.fontScale > 1.3f
            if (largeText) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
                    macroTexts.forEach { text ->
                        Text(
                            text,
                            style = FrankTextStyles.tabular(MaterialTheme.typography.labelLarge),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            overflow = TextOverflow.Visible,
                        )
                    }
                }
            } else {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space16),
                ) {
                    macroTexts.forEach { text ->
                        Text(
                            text,
                            style = FrankTextStyles.tabular(MaterialTheme.typography.labelLarge),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            overflow = TextOverflow.Visible,
                        )
                    }
                }
            }
        }
    }
}

/** Stacked expressive card for one ingredient. */
@Composable
private fun RecipeInfoRow(
    index: Int,
    count: Int,
    title: String,
    supporting: String,
    modifier: Modifier = Modifier,
) {
    ExpressiveListItem(
        headline = title,
        headlineMaxLines = Int.MAX_VALUE,
        supportingText = supporting,
        position = stackedListItemPosition(index, count),
        modifier = modifier,
    )
}

/** Stacked expressive card for one cooking step, numbered. */
@Composable
private fun RecipeStepRow(
    index: Int,
    count: Int,
    number: Int,
    step: String,
    modifier: Modifier = Modifier,
) {
    ExpressiveListItem(
        headline = step,
        headlineMaxLines = Int.MAX_VALUE,
        leading = { StepNumberBadge(number) },
        position = stackedListItemPosition(index, count),
        modifier = modifier,
    )
}

@Composable
private fun RecipeBottomBar(
    onAddIngredients: () -> Unit,
    onPlan: () -> Unit,
) {
    // M3E's bottom app bar: owns the navigation-bar insets and the M3 bar container
    // tone instead of a hand-rolled Surface + navigationBarsPadding scaffold.
    FlexibleBottomAppBar(
        modifier = Modifier.testTag("recipeBottomBar"),
        // Leave the bar enough inner height for the M3 medium (56dp) CTAs.
        contentPadding = PaddingValues(horizontal = Dimens.space16, vertical = Dimens.space4),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        AppFilledTonalButton(
            onClick = onAddIngredients,
            size = AppButtonSize.M,
            leadingIcon = ImageVector.vectorResource(R.drawable.shopping_cart),
            modifier = Modifier
                .weight(1f)
                .testTag("recipeAddIngredientsButton"),
        ) {
            Text(stringResource(R.string.recipe_add_ingredients))
        }
        Spacer(Modifier.width(Dimens.space8))
        AppButton(
            onClick = onPlan,
            size = AppButtonSize.M,
            leadingIcon = ImageVector.vectorResource(R.drawable.calendar_month),
            modifier = Modifier
                .weight(1f)
                .testTag("recipePlanButton"),
        ) {
            Text(stringResource(R.string.recipe_plan))
        }
    }
}

@Composable
private fun StepNumberBadge(number: Int) {
    TonalAvatar(
        size = Dimens.avatarRow,
        shape = MaterialShapes.Circle,
    ) {
        Text(
            number.toString(),
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

/** "Add to the menu plan" dialog: pick one of the next seven days and a meal slot. */
@Composable
private fun RecipePlanDialog(
    recipeTitle: String,
    today: java.time.LocalDate,
    onConfirm: (java.time.LocalDate, MealSlot, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val days = remember(today) {
        (0..6).map { today.plusDays(it.toLong()) }
    }
    var dayEpoch by rememberSaveable { mutableLongStateOf(days.first().toEpochDay()) }
    val day = java.time.LocalDate.ofEpochDay(dayEpoch)
    var slot by rememberSaveable { mutableStateOf(MealSlot.DINNER) }
    val servingsState = rememberSaveable(saver = TextFieldState.Saver) {
        TextFieldState("1")
    }
    val servingsText = servingsState.text.toString()
    val servings = parseRecipeQuantity(servingsText)?.takeIf { it <= 100.0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.recipe_plan_title, recipeTitle)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val dayLocale = uiLocale()
                DateFieldButton(
                    date = day,
                    onDateChange = { picked -> dayEpoch = picked.toEpochDay() },
                    dateFormat = LocalDateFormat.current,
                    locale = dayLocale,
                    label = stringResource(R.string.recipe_plan_day),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("recipePlanDayField"),
                    minDate = days.firstOrNull(),
                    maxDate = days.lastOrNull(),
                    confirmTag = "recipePlanDatePickerConfirm",
                    cancelTag = "recipePlanDatePickerCancel",
                )
                Spacer(Modifier.height(Dimens.space16))
                DropdownSelector(
                    options = MenuSlotOrder.map { it to menuSlotText(it) }.toImmutableList(),
                    selected = slot,
                    onSelect = { picked -> if (picked != null) slot = picked },
                    label = stringResource(R.string.recipe_plan_slot),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("recipePlanSlotField"),
                    tagFor = { "recipePlanSlot_${it.mealType}" },
                )
                Spacer(Modifier.height(Dimens.space16))
                AppTextField(
                    state = servingsState,
                    label = stringResource(R.string.menu_plan_field_servings),
                    singleLine = true,
                    isError = servings == null,
                    supportingText = if (servings == null) {
                        stringResource(R.string.menu_plan_servings_error)
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("recipePlanServingsField"),
                )
            }
        },
        confirmButton = {
            AppButton(
                onClick = { onConfirm(day, slot, servings ?: 1.0) },
                enabled = servings != null,
                modifier = Modifier.testTag("recipePlanConfirm"),
            ) { Text(stringResource(R.string.recipe_plan)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        modifier = Modifier.testTag("recipePlanDialog"),
    )
}
