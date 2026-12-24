@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package app.frank.nutritionui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExpandedFullScreenContainedSearchBar
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Text
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.FoodResult
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.formatQuantity
import app.frank.ui.AppIconButton
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.CalloutInline
import app.frank.ui.ConditionalActionSlot
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveListItem
import app.frank.ui.LocalExpressiveListRowBackground
import app.frank.ui.SystemBarIconAppearance
import app.frank.ui.animatedListItem
import app.frank.ui.busySheen
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.stackedSegmentShape
import app.frank.ui.uiLocale
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Open Food Facts product search, opened from the meal editor's "Search products"
 * button as an M3 `ExpandedFullScreenContainedSearchBar` over the editor, then
 * the portion dialog on pick.
 *
 * The SearchBar container owns the expand/collapse motion, predictive back,
 * focus-on-expand, keyboard hide on collapse and safe-drawing insets; its header
 * is the search input field (leading back arrow, trailing clear and submit), and
 * the results scroll below it. When the meal dialog supplies its shared
 * [searchBarState], the invisible collapsed SearchBar anchor on the search
 * button supplies the collapsed bounds so the bar grows from the trigger.
 *
 * Search runs only on submit: the endpoint is limited to 10 requests/minute/IP and
 * must never be search-as-you-type. Leaving the surface is the manual path: the
 * meal editor's own description field takes whatever the user types there. The
 * former "Create manually" footer and its prefill flow are gone (user decision),
 * and with them the `foodSearchManual` test tag.
 *
 * The first page is the submit's answer (a 50-row reranking pool), and reaching the
 * list's end asks for the next server page until [BarcodeLookup.SearchPage.hasMore]
 * turns false. Paging stops while the typed
 * query no longer matches the shown results (an unsubmitted edit) and after a failed
 * page until the user retries; that retry is withheld entirely while the edit stands.
 * A 429 disables submit and counts the cooldown down in the error line, and one
 * result enriches at a time (the other rows are disabled meanwhile).
 *
 * The tag names are the surface's, kept so the existing screen tests select the same
 * nodes: `foodSearchSheet` is this surface's content root (the dialog host adds the
 * dialog root above it).
 */
@Composable
internal fun FoodSearchScreen(
    onDismiss: () -> Unit,
    /** Receives the picked product, the weight of one portion, and how many
     *  identical portions to append as separate meal-item rows. */
    onPick: (FoodResult, grams: Double, count: Int) -> Unit,
    lookup: BarcodeLookup = BarcodeLookup(),
    /** Test seam: the cooldown is an absolute timestamp, so only "now" is needed. */
    clock: () -> Long = System::currentTimeMillis,
    /** Optional state shared with the meal dialog's invisible collapsed SearchBar
     *  anchor; null keeps a private state for direct/test compositions. */
    searchBarState: SearchBarState? = null,
) {
    val scope = rememberCoroutineScope()
    val locale = uiLocale()
    // The field is the surface's own saveable draft; the search machine (results,
    // paging, failure, cooldown, enrichment) lives in the holder, which restores the
    // slice a rotation kept before. The holder's `loading` stays in memory: a
    // mid-flight search dies with the old composition, and a restored spinner would
    // spin forever.
    val query = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val search = rememberFoodSearchState(lookup, clock)
    // Renderer locals: reading them in composition is what subscribes this
    // recomposition to the holder's snapshot state.
    val results = search.results
    val loading = search.loading
    val error = search.error
    val searched = search.searched
    val portionOf = search.portionOf
    val enrichingRowKey = search.enrichingRowKey
    val resultsQuery = search.resultsQuery
    val hasMore = search.hasMore
    val failedPage = search.failedPage
    val loadingMore = search.loadingMore
    val coolingDown = search.coolingDown
    val cooldownSeconds = search.cooldownSeconds
    // Ticks while a cooldown is armed, so the error line can count down and
    // `coolingDown` flips on a recomposition instead of a stale clock read.
    LaunchedEffect(search.cooldownUntilMs) { search.tick() }

    // M3 SearchBar container (DESIGN.md §3.5 "Search surface host"): starts
    // collapsed and expands on open; the leading arrow / portion add collapse it
    // before handing back to the meal editor, and M3's own predictive back
    // collapses it on a system back. `opened` lets the observer distinguish the
    // initial collapsed frame from a user/M3-initiated collapse.
    val barState = if (searchBarState != null) {
        searchBarState
    } else {
        rememberContainedSearchBarState(initialValue = SearchBarValue.Collapsed)
    }
    var opened by remember { mutableStateOf(barState.currentValue == SearchBarValue.Expanded) }
    var closing by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (barState.currentValue != SearchBarValue.Expanded) {
            barState.animateToExpanded()
        }
    }
    LaunchedEffect(barState.currentValue) {
        if (barState.currentValue == SearchBarValue.Expanded) {
            opened = true
        } else if (opened && !closing) {
            onDismiss()
        }
    }
    fun collapseThen(after: () -> Unit) {
        // One-shot and cancellation-safe: a rapid double tap or a cancelled
        // composition must never add the picked product twice or dismiss twice.
        if (closing) return
        closing = true
        scope.launch { barState.animateToCollapsed() }.invokeOnCompletion { cause ->
            if (cause == null && !completed) {
                completed = true
                after()
            }
        }
    }

    // Paging trigger: when the list's last row is laid out (a page that fits its
    // viewport is fully shown), ask for the next page. The window is measured against
    // the list as laid out; a zero count means the list has not been measured yet and
    // must not trigger.
    val listState = rememberLazyListState()
    LaunchedEffect(listState, resultsQuery, hasMore, error, coolingDown) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                // `total` counts items, so the last index is `total - 1`.
                if (total > 0 && lastVisible >= total - 1 - LOAD_MORE_PREFETCH_ROWS) {
                    search.loadMore(query.text.toString())
                }
            }
    }

    val gutter = screenGutter()
    val canSubmit = !loading && !coolingDown && query.text.toString().trim().length >= 2
    // The M3 SearchBar container owns the field width and its expand/collapse
    // animation; the contained colours keep the field on the search bar's own
    // container.
    val colors = SearchBarDefaults.containedColors(state = barState)
    val clearLabel = stringResource(R.string.cd_clear_search)

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        ExpandedFullScreenContainedSearchBar(
            state = barState,
            colors = colors,
            modifier = Modifier.fillMaxSize(),
            inputField = {
                // This slot is composed inside the search dialog's window. Its
                // LocalFocusManager and keyboard controller are the ones that can clear
                // the field; the activity-window ones captured outside cannot.
                val inputFocusManager = LocalFocusManager.current
                val inputKeyboard = LocalSoftwareKeyboardController.current
                var inputImeWasVisible by remember { mutableStateOf(false) }
                val inputImeVisible = WindowInsets.isImeVisible
                LaunchedEffect(inputImeVisible) {
                    if (inputImeVisible) {
                        inputImeWasVisible = true
                    } else if (inputImeWasVisible) {
                        inputFocusManager.clearFocus()
                        inputImeWasVisible = false
                    }
                }
                val releaseInput: () -> Unit = {
                    inputFocusManager.clearFocus()
                    inputKeyboard?.hide()
                }
                SearchBarDefaults.InputField(
                    textFieldState = query,
                    searchBarState = barState,
                    onSearch = { search.submit(query.text.toString(), releaseInput) },
                    colors = colors.inputFieldColors,
                    // Product names start with a capital on the soft keyboard; brand
                    // casing the user types is left alone. The endpoint's phrase query
                    // ignores case either way.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("foodSearchField"),
                    placeholder = {
                        Text(
                            stringResource(R.string.food_search_hint),
                            modifier = Modifier.clearAndSetSemantics { },
                        )
                    },
                    // The back affordance lives in the field itself: the surface has no
                    // header row above it, so this is the surface's only way back.
                    leadingIcon = {
                        AppIconButton(onClick = { collapseThen { onDismiss() } }) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = stringResource(R.string.cd_back),
                            )
                        }
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ConditionalActionSlot(visible = query.text.isNotEmpty()) {
                                AppIconButton(
                                    onClick = { query.clearText() },
                                    tooltip = clearLabel,
                                    modifier = Modifier.testTag("foodSearchClear"),
                                ) {
                                    Icon(
                                        ImageVector.vectorResource(R.drawable.close),
                                        contentDescription = clearLabel,
                                    )
                                }
                            }
                            val submitLabel = stringResource(R.string.food_search_action)
                            AppIconButton(
                                onClick = { search.submit(query.text.toString(), releaseInput) },
                                enabled = canSubmit,
                                tooltip = submitLabel,
                                modifier = Modifier
                                    .testTag("foodSearchSubmit")
                                    .semantics { contentDescription = submitLabel },
                            ) {
                                Icon(
                                    ImageVector.vectorResource(R.drawable.search),
                                    contentDescription = null,
                                )
                            }
                        }
                    },
                )
            },
        ) {
            // M3's BasicEdgeToEdgeDialog sets its window icons from LocalContentColor;
            // this helper also keeps the activity window and mid-session theme flips in
            // sync (the same contract as every app-owned edge-to-edge dialog host).
            SystemBarIconAppearance()
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("foodSearchSheet"),
            ) {
                Spacer(Modifier.height(Dimens.space8))
                // The search content consumes safeDrawing (status bar above the field,
                // nav bar and IME below the list are max, not sum), so the list takes no
                // `imePadding` of its own.
                //
                // Rows sit one tone above the search surface (`surfaceContainerLow`), like
                // every other stacked list in the app; the default row tone would be the
                // surface's own colour and the cards would be invisible.
                CompositionLocalProvider(
                    LocalExpressiveListRowBackground provides MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    // A paged list can get long, so precision-pointer windows get Material's
                    // non-interactive scrollbar on the list itself (androidx-main's
                    // NonInteractiveScrollbarWithLazyColumnSample).
                    val scrollIndicatorState = listState.scrollIndicatorState
                    val dialogFocusManager = LocalFocusManager.current
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            // A tap on empty result space is "I'm done typing"; row and
                            // button taps consume the gesture themselves.
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { dialogFocusManager.clearFocus() })
                            }
                            .weight(1f)
                            .let { base ->
                                if (scrollIndicatorState != null) {
                                    base.nonInteractiveScrollbar(
                                        scrollIndicatorState,
                                        Orientation.Vertical,
                                    )
                                } else {
                                    base
                                }
                            }
                            .testTag("foodSearchResults"),
                        contentPadding = PaddingValues(
                            start = gutter,
                            end = gutter,
                            top = Dimens.space4,
                            bottom = Dimens.space16,
                        ),
                        verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                    ) {
                        // State messages ride as the list's first row, so the input field never
                        // moves when one appears. A failure keeps the rows below it: they are
                        // still valid results for an earlier query.
                        val empty = !loading && searched && results.isEmpty() && error == null
                        if (loading || (error != null && !failedPage) || empty) {
                            item(key = "state", contentType = "state") {
                                when {
                                    loading -> Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = Dimens.space16)
                                            .testTag("foodSearchLoading"),
                                        contentAlignment = Alignment.Center,
                                    ) { AppLoadingIndicator() }

                                    error != null -> SearchError(
                                        error = error,
                                        retry = !coolingDown,
                                        retryInSeconds = cooldownSeconds,
                                        onRetry = {
                                            search.retrySearch(query.text.toString())
                                        },
                                        modifier = Modifier.padding(vertical = Dimens.space8),
                                    )

                                    else -> CalloutInline(
                                        message = stringResource(R.string.food_search_empty),
                                        modifier = Modifier
                                            .padding(vertical = Dimens.space8)
                                            .testTag("foodSearchEmpty"),
                                    )
                                }
                            }
                        }
                        itemsIndexed(
                            results,
                            key = { index, it -> "${it.barcode}-$index" }, // Open Food Facts can return the same barcode twice.
                            contentType = { _, _ -> "foodrow" },
                        ) { index, food ->
                            val rowKey = "${food.barcode}-$index"
                            val opening = enrichingRowKey == rowKey
                            FoodSearchResultRow(
                                food = food,
                                index = index,
                                count = results.size,
                                locale = locale,
                                opening = opening,
                                enabled = enrichingRowKey == null || opening,
                                onClick = { search.select(food, rowKey) },
                            )
                        }
                        if (loadingMore) {
                            item(key = "more-loading", contentType = "state") {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = Dimens.space16)
                                        .testTag("foodSearchLoadingMore"),
                                    contentAlignment = Alignment.Center,
                                ) { AppLoadingIndicator() }
                            }
                        }
                        if (error != null && failedPage) {
                            item(key = "more-error", contentType = "state") {
                                // A page failure keeps the rows already shown and offers the
                                // one recovery that makes sense: retry the page, not the search.
                                // An unsubmitted edit suspends paging (loadMore's query guard),
                                // so the retry is withheld while the field no longer matches the
                                // submitted query — it would clear the error and fetch nothing.
                                SearchError(
                                    error = error,
                                    retry = !coolingDown && query.text.toString().trim() == resultsQuery,
                                    retryInSeconds = cooldownSeconds,
                                    onRetry = {
                                        search.retryPage(query.text.toString())
                                    },
                                    modifier = Modifier.padding(vertical = Dimens.space8),
                                )
                            }
                        }
                    }
                    FoodSearchAttributionFooter(
                        gutter = gutter,
                        modifier = Modifier.testTag("foodSearchAttribution"),
                    )
                }
            }
        }
    }
    portionOf?.let { food ->
        PortionDialog(
            facts = PortionFacts.from(food),
            onDismiss = { search.closePortion() },
            stateKey = "portion-${food.barcode}",
            onAdd = { grams, count ->
                search.closePortion()
                // The add is committed before the search collapses; the collapse only
                // delays the hand-back to the editor, not the write.
                collapseThen { onPick(food, grams, count) }
            },
        )
    }
}

/** One search result row: the tap target that starts the enrich-then-portion flow.
 *  An item-scope composable so the row keeps its staggered appearance animation. */
@Composable
private fun LazyItemScope.FoodSearchResultRow(
    food: FoodResult,
    index: Int,
    count: Int,
    locale: Locale,
    opening: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val position = stackedListItemPosition(index, count)
    // The sheen is the visible wait; a screen reader gets the same state as a
    // description, since the row keeps its enabled look and no indicator stands in
    // for it.
    val openingLabel = stringResource(R.string.food_search_opening)
    ExpressiveListItem(
        headline = listOfNotNull(food.name, food.brand).joinToString(" · "),
        supportingText = foodRowSupportingText(food, locale),
        // The plate is the row's leading slot, photo or not: a product without one
        // keeps the same text edge as its neighbours instead of a ragged start.
        leading = {
            ProductImage(
                url = food.imageFrontSmallUrl,
                // The row headline already carries the name.
                contentDescription = null,
                cornerRadius = Dimens.radiusListItemImage,
                size = Dimens.leadingImage,
            )
        },
        position = position,
        // One enrich request at a time: while it is in flight the other rows are
        // disabled (dimmed, no click) instead of accepting a tap that the onClick
        // guard would swallow. The row being enriched keeps its look; the wait rides
        // on the row itself as a sheen, so nothing here reserves width.
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier
            .testTag("foodSearchResult-${food.barcode}")
            .busySheen(active = opening, shape = stackedSegmentShape(position))
            .semantics {
                if (opening) stateDescription = openingLabel
            }
            .then(animatedListItem()),
    )
}

/** The result row's one supporting line: energy and the macro ladder (protein,
 *  carbs, fat), in the order the meal editor uses, plus the basis when the label
 *  is not per 100 g.
 *
 *  The macros use the app's own short labels (`nutrition_protein_short` and its
 *  carbs/fat twins, the same letters the diary PDF prints) so four figures fit one
 *  line next to the 56dp packshot on a compact screen — spelled out, they never
 *  did. The unit is dropped: a macro figure is grams by definition, and the kcal
 *  figure already marks which number is energy. A per-serving label folds its basis
 *  into the energy token ("120 kcal/30 g") — a per-serving figure without its basis
 *  reads as per-100 g, and a separate basis token pushed the ladder off the line.
 *  Per-100 g is the norm and stays implicit. Nutri-Score, NOVA and the package size
 *  stay out of the row: a row picks a product, the portion dialog reads the label.
 *
 *  Null when the record carries none of those figures (OFF accepts a product with
 *  only fiber or sodium mapped), so no empty supporting slot is composed. */
@Composable
private fun foodRowSupportingText(food: FoodResult, locale: Locale): String? {
    val basis = food.basisGrams
        .takeIf { it > 0.0 && abs(it - PER_100_GRAMS) > 0.01 }
    fun quantity(value: Double) = formatQuantity(value, locale)
    // A per-serving label states its basis inside the energy token instead of as a
    // fourth-plus-one token ("120 kcal/30 g"): the rate is the same statement, and
    // the ladder then fits the line that a separate basis token overran.
    val energy = food.calories?.let { kcal ->
        if (basis != null) {
            stringResource(R.string.food_search_kcal_per_basis, quantity(kcal), quantity(basis))
        } else {
            stringResource(R.string.food_search_kcal, quantity(kcal))
        }
    }
    val tokens = listOfNotNull(
        // Energy missing: the bare basis is still the frame the figures sit in.
        energy ?: basis?.let {
            stringResource(R.string.food_search_per_basis, quantity(it))
        },
        food.proteinG?.let {
            stringResource(
                R.string.food_search_macro_short,
                stringResource(R.string.nutrition_protein_short),
                quantity(it),
            )
        },
        food.carbsG?.let {
            stringResource(
                R.string.food_search_macro_short,
                stringResource(R.string.nutrition_carbs_short),
                quantity(it),
            )
        },
        food.fatG?.let {
            stringResource(
                R.string.food_search_macro_short,
                stringResource(R.string.nutrition_fat_short),
                quantity(it),
            )
        },
    )
    return tokens.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** Open Food Facts' per-100 g basis: the one that needs no caption on a row. */
private const val PER_100_GRAMS = 100.0

/** Fixed ODbL attribution footer: always visible, independent of scrolling. */
@Composable
private fun FoodSearchAttributionFooter(
    gutter: Dp,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val label = stringResource(R.string.food_data_attribution)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            // The whole footer is the link: a small line still gets a full tap target.
            .clickable(onClickLabel = label) {
                uriHandler.openUri("https://world.openfoodfacts.org/terms-of-use")
            }
            .padding(start = gutter, end = gutter, top = Dimens.space4, bottom = Dimens.space4),
        contentAlignment = Alignment.Center,
    ) {
        // Small credit: one line at normal scale, wrapping rather than truncating
        // the licence names at large font scales.
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** One failed search/page with the retry action, when a retry can succeed now.
 *  [retryInSeconds] turns the rate-limit copy into a live countdown. */
@Composable
private fun SearchError(
    error: LookupFailure,
    retry: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryInSeconds: Int = 0,
) {
    val message = if (error == LookupFailure.RateLimited && retryInSeconds > 0) {
        stringResource(R.string.food_search_rate_limited_seconds, retryInSeconds)
    } else {
        stringResource(error.messageRes)
    }
    ErrorInline(
        message = message,
        retryLabel = if (retry) stringResource(R.string.action_retry) else null,
        onRetry = if (retry) onRetry else null,
        modifier = modifier.testTag("foodSearchError"),
    )
}

/** Open Food Facts reports nutrition either per 100 g or per serving, and
 *  [FoodResult.basisGrams] says which. The diary stores the portion the user
 *  actually ate, so every field is scaled here once, at the moment of adding.
 *  Provenance comes from the result itself: one shared flow serves the barcode
 *  scanner and the search surface, so [FoodResult.source] carries which. */
internal fun scaledFoodItem(food: FoodResult, grams: Double): MealItemInput {
    val basis = food.basisGrams.takeIf { it > 0.0 } ?: 100.0
    val factor = grams / basis
    return MealItemInput(
        name = listOfNotNull(food.name, food.brand).joinToString(" · "),
        grams = grams,
        calories = food.calories?.times(factor),
        proteinG = food.proteinG?.times(factor),
        carbsG = food.carbsG?.times(factor),
        fatG = food.fatG?.times(factor),
        fiberG = food.fiberG?.times(factor),
        sugarG = food.sugarG?.times(factor),
        caffeineMg = food.caffeineMg?.times(factor),
        sodiumMg = food.sodiumMg?.times(factor),
        saturatedFatG = food.saturatedFatG?.times(factor),
        addedSugarG = food.addedSugarG?.times(factor),
        source = food.source,
        sourceId = food.barcode,
    )
}

/** [count] separate rows of the same picked product, each scaled to one
 *  [grams] portion. A count above one is never one row with multiplied weight:
 *  the diary keeps the physical portions the user added, so each row can be
 *  edited or removed on its own. */
internal fun scaledFoodItems(food: FoodResult, grams: Double, count: Int): List<MealItemInput> {
    require(count in 1..MAX_PORTION_COUNT) {
        "portion count must be between 1 and $MAX_PORTION_COUNT: $count"
    }
    return List(count) { scaledFoodItem(food, grams) }
}

/** Rows before the end at which the next page is requested. Zero: a page is a full
 *  reranking pool, so a wider prefetch would ask for page two before the user has
 *  reached the last row — every page costs one slot of a per-minute budget. A list
 *  that fits its viewport still pages, because its last row is visible. */
private const val LOAD_MORE_PREFETCH_ROWS = 0
