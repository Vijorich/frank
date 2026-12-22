package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.nutrition.MealHit
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.logZone
import app.frank.ui.AppIconButton
import app.frank.ui.AppSearchBar
import app.frank.ui.CalloutInline
import app.frank.ui.ChipGroup
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.StackedListItemPosition
import app.frank.ui.animatedListItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.rememberCanScroll
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.rememberIs24Hour
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.ZoneId

class DiarySearchScreenDeps(
    val repo: NutritionRepository,
) {
    companion object {
        fun fromGraph() = DiarySearchScreenDeps(App.graph.nutritionRepo)
    }
}

private val DIARY_SEARCH_PERIODS = listOf(7, 30, 90, 365)

@Composable
fun DiarySearchScreen(
    onBack: () -> Unit,
    onOpenDate: (String) -> Unit,
    deps: DiarySearchScreenDeps = DiarySearchScreenDeps.fromGraph(),
    vm: DiarySearchViewModel = viewModel(
        initializer = { DiarySearchViewModel(deps, createSavedStateHandle()) },
    ),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    DiarySearchContent(
        state = state,
        onBack = onBack,
        onOpenDate = onOpenDate,
        onQuery = vm::setQuery,
        onMealType = vm::setMealType,
        onPeriod = vm::setPeriod,
    )
}

@Composable
internal fun DiarySearchContent(
    state: DiarySearchUiState,
    onBack: () -> Unit,
    onOpenDate: (String) -> Unit,
    onQuery: (String) -> Unit,
    onMealType: (String) -> Unit,
    onPeriod: (Int) -> Unit,
) {
    val zone = state.zone
    val locale = uiLocale()
    // One whole-kcal formatter for the whole result list: a row-local `remember`
    // would build a `NumberFormat` per composed row.
    val wholeKcal = rememberWholeNumberText(locale)
    val query = rememberDraftTextFieldState(state.query, onQuery)
    val mealType = state.mealType
    val period = state.period
    val shown = state.hits
    val total = state.total

    val typeLabels = MEAL_TYPES.associateWith { type -> mealTypeLabelRes(type) }
    val typeAllLabel = stringResource(R.string.diary_search_type_all)
    val periodAllLabel = stringResource(R.string.diary_search_period_all)
    val periodDaysLabel = stringResource(R.string.diary_search_period_days)

    val listState = rememberLazyListState()
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(
        listState,
        state = topAppBarState,
        canScroll = rememberCanScroll(listState, topAppBarState),
    )
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.diary_search_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                modifier = Modifier.testTag("diarySearchTopAppBar"),
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .contentColumn(list = true)
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            ) {
                AppSearchBar(
                    state = query,
                    hint = stringResource(R.string.diary_search_hint),
                    clearDescription = stringResource(R.string.diary_search_clear),
                    modifier = Modifier.padding(vertical = Dimens.space8),
                    testTag = "diarySearchBar",
                )
                ChipGroup(
                    options = (listOf("all") + MEAL_TYPES).toImmutableList(),
                    selected = mealType,
                    optionLabel = { value ->
                        typeLabels[value]?.let { stringResource(it) } ?: typeAllLabel
                    },
                    onSelect = onMealType,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter()),
                    tagFor = { "diarySearchType-$it" },
                )
                Spacer(Modifier.height(Dimens.space8))
                ChipGroup(
                    options = (listOf(0) + DIARY_SEARCH_PERIODS).toImmutableList(),
                    selected = period,
                    optionLabel = { value ->
                        if (value == 0) periodAllLabel else periodDaysLabel.format(value)
                    },
                    onSelect = onPeriod,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenGutter()),
                    tagFor = { "diarySearchPeriod-$it" },
                )
                EffectsCrossfade(
                    targetState = shown.isEmpty(),
                    modifier = Modifier.fillMaxSize(),
                    label = "diarySearchContent",
                ) { empty ->
                    if (empty) {
                        val filtered = state.query.isNotBlank() ||
                            state.mealType != "all" ||
                            state.period != 0
                        // LazyColumn, not a bare Column: with the IME open and a large
                        // font scale the empty state must still scroll into view (§7).
                        LazyColumn(
                            Modifier
                                .testTag("diarySearchEmptyList")
                                .fillMaxSize(),
                            state = listState,
                            contentPadding = PaddingValues(bottom = Dimens.space24),
                        ) {
                            item(key = "empty", contentType = "empty") {
                                EmptyState(
                                    size = app.frank.ui.EmptyStateSize.SECTION,
                                    modifier = Modifier.testTag("diarySearchEmpty"),
                                    title = stringResource(
                                        if (filtered) R.string.diary_search_empty
                                        else R.string.diary_search_no_meals
                                    ),
                                    description = stringResource(
                                        if (filtered) R.string.diary_search_empty_hint
                                        else R.string.diary_search_no_meals_hint
                                    ),
                                    icon = ImageVector.vectorResource(
                                        if (filtered) R.drawable.search else R.drawable.nutrition_outline
                                    ),
                                )
                            }
                        }
                    } else {
                        val groups = remember(shown) { groupHitsByDayDesc(shown) }
                        LazyColumn(
                            Modifier
                                .testTag("diarySearchResults")
                                .fillMaxSize(),
                            state = listState,
                            contentPadding = PaddingValues(bottom = Dimens.space24),
                            // Each day's result rows are one merged stacked-card group;
                            // the stacked-list gap token is the seam between them, nothing else.
                            verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
                        ) {
                            groups.forEach { (dateKey, dayHits) ->
                                item(key = "header-$dateKey", contentType = "searchheader") {
                                    DayGroupHeader(dateKey, state.dateFormat, locale, animatedListItem())
                                }
                                itemsIndexed(
                                    dayHits,
                                    key = { _, hit -> hit.meal.id },
                                    contentType = { _, _ -> "searchhit" },
                                ) { index, hit ->
                                    DiarySearchResultRow(
                                        hit = hit,
                                        zone = zone,
                                        wholeKcal = wholeKcal,
                                        position = stackedListItemPosition(index, dayHits.size),
                                        onOpenDate = { onOpenDate(dateKey) },
                                        modifier = animatedListItem(),
                                    )
                                }
                            }
                            if (total > shown.size) {
                                // The count belongs to the list it describes: rendered as
                                // its trailing item, not a bare line floating above it.
                                item(key = "shown-count", contentType = "searchcount") {
                                    CalloutInline(
                                        message = stringResource(
                                            R.string.diary_search_shown,
                                            shown.size,
                                            total,
                                        ),
                                        modifier = Modifier
                                            .testTag("diarySearchCount")
                                            .padding(
                                                start = screenGutter(),
                                                end = screenGutter(),
                                                top = Dimens.space4,
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayGroupHeader(
    dateKey: String,
    dateFormat: String?,
    locale: java.util.Locale,
    modifier: Modifier = Modifier,
) {
    DateGroupHeader(
        text = prettyDate(dateKey, dateFormat, locale),
        // Asymmetric on purpose: the label must sit closer to its own group's first
        // card than to the previous day's last card, or grouping reads as ambiguous.
        modifier = modifier.padding(
            start = screenGutter(),
            end = screenGutter(),
            top = Dimens.space12,
            bottom = Dimens.space4,
        ),
    )
}

@Composable
private fun DiarySearchResultRow(
    hit: MealHit,
    zone: ZoneId,
    wholeKcal: (Double) -> String,
    position: StackedListItemPosition,
    onOpenDate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typeLabel = stringResource(mealTypeLabelRes(hit.meal.mealType))
    // The clock follows the system 12/24-hour setting like the meal rows beside it.
    val locale = uiLocale()
    val is24Hour = rememberIs24Hour()
    val kcal = hit.meal.calories
        ?.let { stringResource(R.string.diary_search_kcal, wholeKcal(it)) }
    // Matches the day the hit is grouped under (Meal.diaryDayKey): the meal's own zone.
    val time = timeOf(hit.meal.loggedAtIso, hit.meal.logZone(zone), is24Hour, locale)
    ExpressiveListItem(
        headline = hit.meal.description,
        supportingText = listOfNotNull(typeLabel, kcal, time).joinToString(" · "),
        position = position,
        trailing = {
            ExpressiveTrailingIcon(ImageVector.vectorResource(R.drawable.chevron_right))
        },
        onClick = onOpenDate,
        onClickLabel = stringResource(R.string.cd_diary_search_open_day),
        modifier = modifier
            .padding(horizontal = screenGutter())
            .testTag("diarySearchRow-${hit.meal.id}"),
    )
}

private fun groupHitsByDayDesc(hits: List<MealHit>): List<Pair<String, List<MealHit>>> =
    hits.groupBy { it.dayKey }
        .entries
        .sortedByDescending { it.key }
        .map { it.key to it.value }
