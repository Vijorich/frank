package app.frank.householdui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.RecipeDraft
import app.frank.chat.rememberDataUrlBitmap
import app.frank.ui.AppFab
import app.frank.ui.AppIconButton
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.LocalWidthClass
import app.frank.ui.RowIndicationShape
import app.frank.ui.StackedListItemPosition
import app.frank.ui.WidthClass
import app.frank.ui.animatedGridItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberFabExpandState
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.saveable.rememberSaveable
import app.frank.ui.AppSearchBar
import app.frank.ui.CalloutInline
import app.frank.ui.uiLocale
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

class RecipesScreenDeps(
    val householdRepo: HouseholdRepository,
) {
    companion object {
        fun fromGraph() = RecipesScreenDeps(App.graph.householdRepo)
    }
}

@Composable
fun RecipesPane(
    onOpenRecipe: (recipeId: String) -> Unit,
    modifier: Modifier = Modifier,
    deps: RecipesScreenDeps = RecipesScreenDeps.fromGraph(),
    vm: RecipesViewModel = viewModel(initializer = { RecipesViewModel(deps, createSavedStateHandle()) }),
    pendingUndo: RecipeDeleted? = null,
    onPendingUndoShown: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val mergeFailedMsg = stringResource(R.string.merge_failed)
    val recipeDeletedMsg = stringResource(R.string.recipe_deleted_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val undoFailedMsg = stringResource(R.string.household_undo_failed)
    // §5.7 undo-first: a swipe delete in this list already happened; the journal
    // window inverts exactly it if the user taps Undo.
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        offerJournalUndo(
            this,
            deps.householdRepo,
            effect.marks,
            recipeDeletedMsg.format(effect.title),
            undoLabel,
            undoFailedMsg,
            destructive = true,
        )
    }

    // A delete made on the recipe detail pops that screen, so its own snackbar
    // host dies with it: the undo is handed to this pane (the destination)
    // instead, and consumed exactly once.
    LaunchedEffect(pendingUndo) {
        val deleted = pendingUndo ?: return@LaunchedEffect
        onPendingUndoShown()
        offerJournalUndo(
            snackbar,
            deps.householdRepo,
            deleted.marks,
            recipeDeletedMsg.format(deleted.title),
            undoLabel,
            undoFailedMsg,
            destructive = true,
        )
    }

    RecipesContent(
        state = state,
        onOpenRecipe = onOpenRecipe,
        onOpenAdd = { vm.setAdding(true) },
        onSetAdding = vm::setAdding,
        onEdit = vm::editRecipe,
        onCreate = vm::create,
        onUpdate = vm::update,
        onMergeTopHint = {
            // The dialog stays open on a no-op merge; say why instead of dismissing.
            if (!vm.mergeTopHint()) snackbar.show(mergeFailedMsg, replace = true)
        },
        onKeepTopHint = vm::keepTopHint,
        onToggleFavorite = vm::toggleFavorite,
        snackbarHostState = snackbar.host,
        modifier = modifier,
    )
}

@Composable
internal fun RecipesContent(
    state: RecipesUiState,
    onOpenRecipe: (recipeId: String) -> Unit,
    onOpenAdd: () -> Unit,
    onSetAdding: (Boolean) -> Unit,
    onEdit: (Recipe?) -> Unit,
    onCreate: (RecipeDraft) -> Unit,
    onUpdate: (recipeId: String, draft: RecipeDraft) -> Unit,
    onMergeTopHint: () -> Unit,
    onKeepTopHint: () -> Unit,
    onToggleFavorite: (Recipe) -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val recipes = state.recipes
    val products = state.products
    // Searchable by title and ingredient names: AppSearchBar is the
    // shared search field six other screens already use. The draft is saveable.
    // An ingredient's name lives on its product row, so the match resolves there.
    val searchQuery = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val adding = state.adding
    val editing = state.editing
    val mergeHints = state.mergeHints

    val fab = rememberFabExpandState()
    Scaffold(
        modifier = modifier.nestedScroll(fab.nestedScrollConnection),
        // Already inside the host screen Scaffold's padded content (HouseholdScreens.kt):
        // consuming bars again would double-inset the pane.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            AppFab(
                label = stringResource(R.string.recipe_add),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = onOpenAdd,
                state = fab,
                modifier = Modifier.testTag("recipeAddButton"),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            RecipesGrid(
                recipes = recipes,
                products = products,
                searchQuery = searchQuery,
                padding = padding,
                onOpenRecipe = onOpenRecipe,
                onToggleFavorite = onToggleFavorite,
            )
        }
    }

    if (adding) {
        RecipeEditorDialog(
            onConfirm = onCreate,
            onDismiss = { onSetAdding(false) },
        )
    }

    editing?.let { recipe ->
        val initial = recipeEditorInitial(recipe, products, uiLocale())
        // Positional saveable state: key the draft to the recipe so another
        // recipe's abandoned edits can never be restored into this editor.
        key(recipe.id) {
            RecipeEditorDialog(
                initial = initial,
                editing = true,
                onConfirm = { draft -> onUpdate(recipe.id, draft) },
                onDismiss = { onEdit(null) },
            )
        }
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

/**
 * The search field and the recipe grid, in a scope of their own: the query is read
 * here, so a keystroke rebuilds this list instead of the screen's chrome (scaffold,
 * snackbar host, fab). The match set is remembered on the query and the rows it
 * derives from, rather than rebuilt for every unrelated recomposition.
 */
@Composable
private fun RecipesGrid(
    recipes: List<Recipe>,
    products: List<Product>,
    searchQuery: TextFieldState,
    padding: PaddingValues,
    onOpenRecipe: (recipeId: String) -> Unit,
    onToggleFavorite: (Recipe) -> Unit,
) {
    val widthClass = LocalWidthClass.current
    // Expanded rows are independent cards, so they take the inter-card gap;
    // the one-column list stays a merged stack with the segmented seam.
    val expandedCards = widthClass == WidthClass.EXPANDED
    val gutter = screenGutter()
    val contentModifier = Modifier
        .cappedContentColumn(list = true)
        .fillMaxSize()
        .consumeWindowInsets(padding)
    val bottomPadding = Dimens.scrollFabClearance + padding.calculateBottomPadding()

    // Searchable by title and ingredient names: an ingredient's name
    // lives on its product row, so the match resolves through that id.
    val needle = searchQuery.text.toString().trim().lowercase()
    val ingredientNameById = remember(products) {
        products.associate { it.id to it.name.lowercase() }
    }
    // Browsing is alphabetical, in the app's own locale: the collator sorts Cyrillic
    // by its alphabet instead of code point. SECONDARY ignores case (so a lower-case
    // title never lands after an upper-case one) but keeps an accented letter after
    // its base, so "é" still groups with "e" nearby instead of trailing the list.
    val locale = uiLocale()
    val collator = remember(locale) { Collator.getInstance(locale).apply { strength = Collator.SECONDARY } }
    val visibleRecipes = remember(needle, recipes, ingredientNameById, collator) {
        val matched = if (needle.isEmpty()) {
            recipes
        } else {
            recipes.filter { recipe ->
                recipe.title.lowercase().contains(needle) ||
                    recipe.ingredients.any {
                        ingredientNameById[it.productId]?.contains(needle) == true
                    }
            }
        }
        matched.sortedWith(
            compareBy<Recipe, String>(collator) { it.title.trim() }.thenBy { it.id }
        )
    }
    // One entry per letter that starts a run in the sorted list; its index is the
    // list position the rail jumps to. A letter is listed once, so an accented pair
    // that the collator interleaves cannot put the same letter on the rail twice.
    // Favourites never reorder, so a star never moves a dish out from under the
    // letter the reader just tapped.
    val letterJumps = remember(visibleRecipes, locale) {
        buildList {
            val seen = mutableSetOf<String>()
            var last: String? = null
            visibleRecipes.forEachIndexed { index, recipe ->
                val key = alphabetKey(recipe.title, locale)
                if (key != last && seen.add(key)) {
                    add(key to index)
                    last = key
                }
            }
        }
    }
    // The slot is reserved from the unfiltered library, not the match set: typing a
    // search that crosses the rail threshold must not reflow every row by its width.
    val reservesRail = recipes.size >= MIN_ALPHABET_ITEMS

    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    Box(contentModifier, contentAlignment = Alignment.TopCenter) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (expandedCards) 2 else 1),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                state = gridState,
                verticalArrangement = Arrangement.spacedBy(
                    if (expandedCards) Dimens.space12 else Dimens.stackedListGap
                ),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space16),
                // Items own their outer gutter. A second grid gutter pushed the
                // self-inset search bar away from the recipe-row axis.
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    bottom = bottomPadding,
                ),
            ) {
                if (recipes.isEmpty()) {
                    item(
                        key = "recipes_empty",
                        contentType = "recipes_empty",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        EmptyState(
                            title = stringResource(R.string.recipe_empty),
                            icon = ImageVector.vectorResource(R.drawable.restaurant),
                            description = stringResource(R.string.recipe_empty_desc),
                            modifier = Modifier.padding(horizontal = gutter),
                        )
                    }
                } else {
                    item(
                        key = "recipes_search",
                        contentType = "recipes_search",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        AppSearchBar(
                            state = searchQuery,
                            hint = stringResource(R.string.recipe_search_hint),
                            clearDescription = stringResource(R.string.cd_clear_search),
                            modifier = Modifier.padding(vertical = Dimens.space8),
                            testTag = "recipeSearch",
                        )
                    }
                    if (visibleRecipes.isEmpty()) {
                        item(
                            key = "recipes_no_match",
                            contentType = "recipes_no_match",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            CalloutInline(
                                message = stringResource(R.string.recipe_search_no_match),
                                modifier = Modifier.padding(horizontal = gutter),
                            )
                        }
                    }
                    gridItemsIndexed(
                        visibleRecipes,
                        key = { _, it -> it.id },
                        contentType = { _, _ -> "reciperow" },
                    ) { index, recipe ->
                        RecipeRowCard(
                            recipe = recipe,
                            position = if (expandedCards) {
                                StackedListItemPosition.SINGLE
                            } else {
                                stackedListItemPosition(index, visibleRecipes.size)
                            },
                            onClick = { onOpenRecipe(recipe.id) },
                            onToggleFavorite = { onToggleFavorite(recipe) },
                            modifier = Modifier
                                .padding(
                                    start = if (!expandedCards || index % 2 == 0) gutter else 0.dp,
                                    end = if (!expandedCards || index % 2 == 1) gutter else 0.dp,
                                )
                                .fillMaxWidth()
                                .testTag("recipe-row-${recipe.id}")
                                .then(animatedGridItem()),
                        )
                    }
                }
            }
            // The rail is a browsing aid for a list long enough to need one: on a
            // short list it would be chrome around the content, not a shortcut
            // through it. The search item sits at index 0, so a recipe at
            // [jumpIndex] is reached at 1 + jumpIndex.
            if (reservesRail) {
                if (letterJumps.size > 1 && visibleRecipes.size >= MIN_ALPHABET_ITEMS) {
                    RecipeAlphabetRail(
                        sections = letterJumps,
                        onJump = { recipeIndex ->
                            scope.launch { gridState.animateScrollToItem(1 + recipeIndex) }
                        },
                    )
                } else {
                    // Same footprint as the rail, so the hidden state keeps the
                    // content column's width steady.
                    Spacer(Modifier.width(AlphabetRailWidth))
                }
            }
        }
    }
}

/** A list shorter than this reads in one screenful, so the rail stays hidden. */
private const val MIN_ALPHABET_ITEMS = 8

/** The rail's footprint: a 48dp touch column. The letter glyph stays small and
 *  centred inside it, so the rail's buttons meet the 48dp touch-target floor. A
 *  list long enough to need the rail reserves it, so a search that crosses the
 *  threshold never reflows the rows. */
private val AlphabetRailWidth = Dimens.touchTarget

/**
 * The section key the A–Z rail jumps to: the title's first letter upper-cased in
 * the UI locale (valid for Cyrillic too), or "#" for a title that starts with a
 * digit or punctuation.
 */
private fun alphabetKey(title: String, locale: Locale): String {
    val first = title.trim().firstOrNull() ?: return "#"
    if (!first.isLetter()) return "#"
    return first.toString().uppercase(locale).take(1)
}

/**
 * Right-edge letter rail: one tappable letter per section, in the list's own
 * alphabetical order. Tapping scrolls the grid to that section instead of flicking
 * through it; a library with more sections than the window holds scrolls the rail.
 */
@Composable
private fun RecipeAlphabetRail(
    sections: List<Pair<String, Int>>,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .testTag("recipeAlphabetRail")
            .width(AlphabetRailWidth)
            .fillMaxHeight(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            sections.forEach { (letter, recipeIndex) ->
                val jumpLabel = stringResource(R.string.cd_jump_to_letter, letter)
                Box(
                    modifier = Modifier
                        .size(Dimens.touchTarget)
                        .clip(RowIndicationShape)
                        .clickable(role = Role.Button) { onJump(recipeIndex) }
                        .semantics { contentDescription = jumpLabel }
                        .testTag("recipeAlphabet-$letter"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = letter,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Stacked expressive card for one recipe. */
@Composable
private fun RecipeRowCard(
    recipe: Recipe,
    position: StackedListItemPosition,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val countText = pluralStringResource(
        R.plurals.recipe_ingredients_count,
        recipe.ingredients.size,
        recipe.ingredients.size,
    )
    ExpressiveListItem(
        headline = recipe.title,
        supportingText = recipe.timeMinutes?.let { minutes ->
            stringResource(
                R.string.recipe_row_meta,
                countText,
                stringResource(R.string.recipe_row_time, minutes),
            )
        } ?: countText,
        leading = { RecipeRowLeading(recipe) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.testTag("recipe-favorite-${recipe.id}"),
                ) {
                    Icon(
                        ImageVector.vectorResource(
                            if (recipe.isFavorite) R.drawable.star_fill else R.drawable.star_outline
                        ),
                        contentDescription = stringResource(
                            if (recipe.isFavorite) R.string.cd_unfavorite else R.string.cd_favorite
                        ),
                        tint = if (recipe.isFavorite) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                ExpressiveTrailingIcon(ImageVector.vectorResource(R.drawable.chevron_right))
            }
        },
        position = position,
        onClick = onClick,
        modifier = modifier,
    )
}

/** First photo once it has decoded; the letter avatar covers no-image recipes
 *  AND the decode window, so the leading slot never renders as a bare circle. */
@Composable
private fun RecipeRowLeading(recipe: Recipe) {
    // Row-thumbnail decode: the leading slot is much smaller than the lightbox.
    val px = with(LocalDensity.current) { Dimens.leadingImage.roundToPx() }
    val bitmap = recipe.images.firstOrNull()?.let { rememberDataUrlBitmap(it, px, px) }
    Box(
        Modifier
            .size(Dimens.leadingImage)
            .clip(RoundedCornerShape(Dimens.radiusPanelContent))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        // Cached first photos are decoded on first composition, so the avatar
        // never flashes for a hit; only a real miss trades the letter for the
        // photo. A failed decode keeps the letter in the fixed-size slot.
        EffectsCrossfade(targetState = bitmap != null, label = "recipeRowLeading") { loaded ->
            if (loaded && bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                // The crossfade's children are laid out top-start; this box
                // keeps the letter centred through the whole swap.
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        recipe.title.take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
    }
}
