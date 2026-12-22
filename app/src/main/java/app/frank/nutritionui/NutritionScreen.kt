package app.frank.nutritionui

import android.os.Bundle
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.TextStyle
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.chat.canSend
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.health.HealthProfileRepository
import app.frank.household.HouseholdRepository
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.Meal
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.sumMeals
import app.frank.ui.AppFab
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextButton
import app.frank.ui.DiaryDatePickerDialog
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.FrankTextStyles
import app.frank.ui.animatedListItem
import app.frank.ui.persistentSwapAlpha
import app.frank.ui.RollingTextCell
import app.frank.ui.RowIndicationShape
import app.frank.ui.SelectorChevron
import app.frank.ui.WriteFailureBanner
import app.frank.ui.rememberCanScroll
import app.frank.ui.rememberFabExpandState
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberPanePagerStep
import app.frank.ui.screenGutter
import app.frank.ui.uiLocale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.floor

class NutritionScreenDeps(
    val repo: NutritionRepository,
    val householdRepo: HouseholdRepository? = null,
    val profileRepo: HealthProfileRepository? = null,
    val barcodeLookup: BarcodeLookup = BarcodeLookup(),
    /** The coach's provider registry. The meal dialog's "estimate by photo" path
     *  hands off into the chat, so it only shows while a provider is ready (the
     *  same predicate the composer's send button uses); null means no coach, so
     *  the path stays hidden. */
    val connections: ConnectionRegistry? = null,
) {
    companion object {
        fun fromGraph() = NutritionScreenDeps(
            App.graph.nutritionRepo,
            App.graph.householdRepo,
            App.graph.healthProfileRepo,
            App.graph.barcodeLookup,
            App.graph.registry,
        )
    }
}

/** Wires the ViewModel (created against [deps] so tests can inject their own) and
 *  renders [NutritionContent] from its state. */
@Composable
fun NutritionScreen(
    onBack: () -> Unit,
    onOpenDiarySearch: () -> Unit = {},
    /** "Estimate by photo" hand-off wired by [app.frank.nav.AppNav]: receives the
     *  composer draft text plus the temp camera photo's URI and path. */
    onEstimateByPhoto: ((draftText: String, photoUri: String, photoTempPath: String) -> Unit)? = null,
    initialDate: String? = null,
    initialOpenAction: String? = null,
    deps: NutritionScreenDeps = NutritionScreenDeps.fromGraph(),
    vm: NutritionViewModel = viewModel(
        initializer = {
            // Seed the registry-bound handle with the launch arguments (deep link /
            // widget intent) via the default-args extras, the production equivalent of
            // the test-only SavedStateHandle(initialState) constructor.
            val extras = MutableCreationExtras(this).apply {
                set(DEFAULT_ARGS_KEY, Bundle().apply {
                    putString(NutritionViewModel.KEY_DATE, initialDate)
                    putString(NutritionViewModel.KEY_OPEN_ACTION, initialOpenAction)
                })
            }
            NutritionViewModel(deps, extras.createSavedStateHandle())
        },
    ),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val writeFailed by vm.writeFailed.collectAsStateWithLifecycle()
    val undoLabel = stringResource(R.string.action_undo)
    val mealLoggedMsg = stringResource(R.string.meal_logged_snack)
    val mealSavedMsg = stringResource(R.string.nutrition_meal_saved_snack)
    val mealSaveFailedMsg = stringResource(R.string.nutrition_save_failed)
    val mealDeletedMsg = stringResource(R.string.nutrition_meal_deleted_snack)
    val goalsUpdatedMsg = stringResource(R.string.nutrition_advice_applied_snack)

    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is NutritionEffect.GhostLogged -> undo(
                message = mealLoggedMsg.format(effect.mealDescription),
                actionLabel = undoLabel,
            ) { vm.undoGhostLog(effect.undo) }

            is NutritionEffect.MealDeleted -> destructiveUndo(
                message = mealDeletedMsg,
                actionLabel = undoLabel,
            ) { vm.undoDeleteMeal(effect.meal, effect.items) }

            // Undo removes the just-logged meal through the normal delete
            // path, which brings its own restore-undo if this one is undone too.
            is NutritionEffect.MealLogged -> undo(
                message = mealSavedMsg,
                actionLabel = undoLabel,
            ) { vm.deleteMeal(effect.meal) }

            is NutritionEffect.MealDuplicateFailed -> show(mealSaveFailedMsg, replace = true)

            is NutritionEffect.GoalsUpdated -> undo(
                message = goalsUpdatedMsg,
                actionLabel = undoLabel,
            ) { vm.undoApplyAdvice(effect.prior) }
        }
    }

    NutritionContent(
        state = state,
        // The ghost section renders from inside the diary's lazy item, so its
        // three household lists are collected once here (a lazy item must not own
        // a flow subscription) and handed to each day's section; the section
        // still does the "today only" gate and resolves its own ghosts.
        planGhost = deps.householdRepo?.let { household ->
            val plan by household.menuPlan.collectAsStateWithLifecycle()
            val recipes by household.recipes.collectAsStateWithLifecycle()
            val products by household.products.collectAsStateWithLifecycle()
            val section: (String) -> @Composable () -> Unit = { pageDate ->
                @Composable {
                    PlanGhostSection(
                        date = pageDate,
                        today = state.today,
                        plan = plan,
                        recipes = recipes,
                        products = products,
                        onLogRequested = { slot, description, portions, note ->
                            vm.logGhost(slot.id, description, portions, note)
                        },
                    )
                }
            }
            section
        },
        snackbarHostState = snackbar.host,
        writeFailed = writeFailed,
        onRetryWrite = vm::retryWrite,
        onBack = onBack,
        onOpenDiarySearch = onOpenDiarySearch,
        onDate = vm::setDate,
        onSetAddingMeal = vm::setAddingMeal,
        onSetAddingWater = vm::setAddingWater,
        onEditMeal = vm::editMeal,
        onDeleteMeal = vm::deleteMeal,
        onDuplicateMeal = vm::duplicateMeal,
        onShowBreakdown = vm::showBreakdown,
        onApplyAdvice = vm::applyAdvice,
        onDismissAdvice = vm::dismissAdvice,
    )

    val dialogs = state.dialogs
    // "Estimate by photo" ends in a coach chat that must be able to send, so the
    // meal dialog only offers it while a provider is connected. The predicate is
    // the composer's own (chat/ChatScreen.kt `canSend`), reused so the diary and
    // the chat cannot disagree about whether a reply is possible.
    val connections by remember(deps.connections) {
        deps.connections?.connections
            ?: MutableStateFlow(emptyList<Pair<ProviderConnection, ConnectionStatus>>())
    }.collectAsStateWithLifecycle()
    val coachReady = canSend(connections)
    if (dialogs.addingMeal) {
        MealDialog(
            deps.repo,
            state.zone,
            state.date,
            existing = null,
            onDismiss = { vm.setAddingMeal(false) },
            barcodeLookup = deps.barcodeLookup,
            onEstimateByPhoto = onEstimateByPhoto,
            llmProviderReady = coachReady,
            onSaved = vm::onManualMealSaved,
        )
    }
    // The water dialog is a tracking surface: with tracking off it never opens,
    // not even from a deep link saved before the toggle changed.
    if (dialogs.addingWater && state.waterTrackingEnabled) {
        WaterDialog(
            repo = deps.repo,
            zone = state.zone,
            date = state.date,
            dayWaterMl = state.waterMl,
            goalMl = state.goals.dailyWaterMl,
            onDismiss = { vm.setAddingWater(false) },
        )
    }
    dialogs.editingMeal?.let { m ->
        // Scope the dialog's saveable draft to the meal under edit: `rememberSaveable`
        // state is positional, so without this key an abandoned draft for meal A would
        // be restored into meal B after a process death.
        key(m.id) {
            MealDialog(
                deps.repo,
                state.zone,
                state.date,
                existing = m,
                onDismiss = { vm.editMeal(null) },
                barcodeLookup = deps.barcodeLookup,
            )
        }
    }
}

/** Stateless diary renderer: everything it shows comes from [state], every intent
 *  leaves through a callback. Repo-backed dialogs and the household plan section
 *  are wired by the shell ([NutritionScreen]) and injected via [planGhost] — a
 *  factory over the page date, so every pager day builds its own ghost. */
@Composable
internal fun NutritionContent(
    state: NutritionUiState,
    planGhost: ((String) -> @Composable () -> Unit)?,
    snackbarHostState: SnackbarHostState,
    writeFailed: Boolean,
    onRetryWrite: () -> Unit,
    onBack: () -> Unit,
    onOpenDiarySearch: () -> Unit,
    onDate: (String) -> Unit,
    onSetAddingMeal: (Boolean) -> Unit,
    onSetAddingWater: (Boolean) -> Unit,
    onEditMeal: (Meal?) -> Unit,
    onDeleteMeal: (Meal) -> Unit,
    onDuplicateMeal: (Meal) -> Unit,
    onShowBreakdown: (BreakdownSpec?) -> Unit,
    onApplyAdvice: () -> Unit = {},
    onDismissAdvice: () -> Unit = {},
) {
    val date = state.date
    val today = state.today
    val settingsDateFormat = state.dateFormat
    val zone = state.zone
    val goals = state.goals
    val dialogs = state.dialogs

    // Per-day scroll positions, bounded: the pager's span is 100k pages, so a swipe
    // through history would otherwise keep one LazyListState per visited day for the
    // life of the screen. Access-ordered with a small cap keeps the current page and
    // its pre-composed neighbours (PanePager keeps one page each side).
    val listStates = remember {
        object : LinkedHashMap<String, LazyListState>(8, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, LazyListState>,
            ): Boolean = size > DiaryPageStateCache
        }
    }
    val listState = listStates.getOrPut(date) { LazyListState() }
    // Pinned: the diary's back/search/Today actions must stay reachable while the
    // day content scrolls, and the pinned date row must never be left as the only
    // chrome. The bar still picks up surfaceContainer on scroll.
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(
        listState,
        state = topAppBarState,
        canScroll = rememberCanScroll(listState, topAppBarState),
    )
    val fab = rememberFabExpandState()
    // The pinned date row lives in the header, not in page content: the scaffold then
    // measures bar + band as one top-bar slot, and the content's top inset comes from
    // that measurement instead of the band being a second thing inside the scroll body.
    // Its rolling digits share the pager with the day pages.
    val pagerState = rememberPagerState(initialPage = diaryPageFor(date, today)) {
        DIARY_PAGE_SPAN + 1
    }
    Scaffold(
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .nestedScroll(fab.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(Modifier.fillMaxWidth()) {
                TopAppBar(
                title = { Text(stringResource(R.string.nutrition_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    // Jump to today stays in the fixed-height bar while showing a past
                    // day. Its cell is constant (user decision 2026-12-03: no size or
                    // diagonal motion on this swap): the button is always composed at
                    // full size, and on today it is drawn with alpha 0, carries no
                    // semantics and does not tap, so the search icon never shifts and
                    // only the sanctioned fade moves.
                    val showToday = date != today
                    val todayAlpha = persistentSwapAlpha(showToday)
                    AppTextButton(
                        onClick = { if (showToday) onDate(today) },
                        modifier = Modifier
                            .then(if (showToday) Modifier else Modifier.clearAndSetSemantics { })
                            .testTag("diaryToday")
                            .graphicsLayer { alpha = todayAlpha.value },
                    ) {
                        Text(stringResource(R.string.nutrition_today))
                    }
                    AppIconButton(
                        onClick = onOpenDiarySearch,
                        tooltip = stringResource(R.string.cd_diary_search),
                    ) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.search),
                            contentDescription = stringResource(R.string.cd_diary_search)
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                modifier = Modifier.testTag("diaryTopAppBar"),
                )
                DateBand(
                    date = date,
                    today = today,
                    dateFormat = settingsDateFormat,
                    pagerState = pagerState,
                    onDate = onDate,
                    scrollBehavior = scrollBehavior,
                )
            }
        },
        floatingActionButton = {
            AppFab(
                label = stringResource(R.string.nutrition_add_meal),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = { onSetAddingMeal(true) },
                state = fab,
                modifier = Modifier.testTag("diaryAddMealFab"),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WriteFailureBanner(
                    failed = writeFailed,
                    onRetry = onRetryWrite,
                    modifier = Modifier.padding(
                        horizontal = screenGutter(),
                        vertical = Dimens.space8,
                    ),
                )
                // Days are pager pages in a fixed span (see diaryPageFor). The neighbor
                // day is pre-composed beside the current one, and from today there is
                // no tomorrow page to enter.
                val todayRef = rememberUpdatedState(today)
                val dateRef = rememberUpdatedState(date)
                val onDateRef = rememberUpdatedState(onDate)
                // The pager publishes its closest page at the gesture's halfway point.
                // Picker, Today, deep-link, and midnight changes still land instantly;
                // chevrons animate the pager directly and never pass through this jump.
                LaunchedEffect(pagerState) {
                    launch {
                        snapshotFlow { pagerState.currentPage }.collect { page ->
                            onDateRef.value(diaryDateFor(page, todayRef.value))
                        }
                    }
                    launch {
                        snapshotFlow { diaryPageFor(dateRef.value, todayRef.value) }
                            .collect { target ->
                                if (pagerState.currentPage != target) pagerState.scrollToPage(target)
                            }
                    }
                }
                PanePager(
                    state = pagerState,
                    // The pages keep the dense-list cap and centre; the date band
                    // above them is full-bleed so it meets the bar edge to edge.
                    modifier = Modifier
                        .weight(1f)
                        .cappedContentColumn(list = true),
                ) { page ->
                    val pageKey = diaryDateFor(page, today)
                    val pageDay = state.pages[pageKey]
                    val pageMeals = pageDay?.dayMeals ?: emptyList()
                    // One grouping per page's meals, not one per lazy-scope evaluation.
                    val pageMealSections = remember(pageMeals) { mealSectionsOf(pageMeals) }
                    // One whole-kcal formatter for the page's meal rows: a row-local
                    // `remember` would build a `NumberFormat` per composed row.
                    val pageWholeKcal = rememberWholeNumberText(uiLocale())
                    val pageWater = pageDay?.waterMl ?: 0
                    val pageTotals = pageDay?.totals ?: sumMeals(emptyList()).copy(waterMl = 0)
                    val pageIsToday = pageKey == today
                    // Hidden water is not data: with tracking off a water-only day
                    // reads as no records, like the row was never there.
                    val pageNoRecords = pageMeals.isEmpty() &&
                        (pageWater == 0 || !state.waterTrackingEnabled)
                    LazyColumn(
                        Modifier
                            .fillMaxSize()
                            .testTag("diary-list"),
                        state = listStates.getOrPut(pageKey) { LazyListState() },
                        contentPadding = PaddingValues(
                            // The band above the pages owns the gap to the first
                            // item, so the coloured chrome has no page-coloured
                            // seam under it while the list scrolls.
                            bottom = Dimens.scrollFabClearance,
                        ),
                    ) {
                        item(key = "dashboard_block", contentType = "dashboard") {
                            DashboardCard(
                                dayMeals = pageMeals,
                                waterMl = pageWater,
                                totals = pageTotals,
                                goals = goals,
                                isToday = pageIsToday,
                                onShowBreakdown = onShowBreakdown,
                                onOpenWater = { onSetAddingWater(true) },
                                waterTrackingEnabled = state.waterTrackingEnabled,
                            )
                        }

                        // The advice recalibrates today's goals; a past page must not
                        // borrow today's dashboard state (DESIGN.md §6.1).
                        state.advisor?.takeIf { pageIsToday }?.let { advice ->
                            item(key = "goals_advisor", contentType = "advisor") {
                                Spacer(Modifier.height(Dimens.space24))
                                GoalsAdviceCard(
                                    advice = advice,
                                    weightUnit = state.weightUnit ?: DEFAULT_WEIGHT_UNIT,
                                    onApply = onApplyAdvice,
                                    onDismiss = onDismissAdvice,
                                )
                            }
                        }

                        planGhost?.let { factory ->
                            item(key = "plan_ghost", contentType = "planghost") {
                                // The section owns its own leading gap: it returns
                                // early on past days and when no ghost resolves, so
                                // a spacer out here would survive as a phantom 24dp
                                // above the meals header on every day without a plan.
                                factory(pageKey)()
                            }
                        }

                        if (pageMeals.isNotEmpty()) {
                            item(key = "meals_header", contentType = "header") {
                                // The header settles with its rows: it fades and moves
                                // with the group it titles (DESIGN.md §3.5 "Keyed list
                                // rows"). The 24/8 rhythm is the shared floating
                                // section-title treatment.
                                Column(animatedListItem().fillMaxWidth()) {
                                    Spacer(Modifier.height(Dimens.sectionHeaderTop))
                                    SectionTitle(
                                        pluralStringResource(
                                            R.plurals.nutrition_meal_count,
                                            pageMeals.size,
                                            pageMeals.size
                                        ),
                                        modifier = Modifier.padding(horizontal = screenGutter()),
                                    )
                                    Spacer(Modifier.height(Dimens.sectionHeaderGap))
                                }
                            }
                        }

                        if (pageMeals.isEmpty()) {
                            // Today's goal content (hero, macros or secondary goal
                            // rows) already fills the empty day; a second "No meals
                            // logged" block below it is noise.
                            val goalContentShown =
                                pageIsToday && emptyTodayShowsGoalContent(goals)
                            if (!goalContentShown) {
                                item(key = "empty_state", contentType = "empty") {
                                    EmptyState(
                                        size = app.frank.ui.EmptyStateSize.SECTION,
                                        title = stringResource(
                                            if (!pageIsToday && pageNoRecords) {
                                                R.string.nutrition_day_empty
                                            } else {
                                                R.string.nutrition_meals_empty
                                            }
                                        ),
                                        icon = ImageVector.vectorResource(R.drawable.restaurant),
                                        modifier = animatedListItem(),
                                    )
                                }
                            }
                        } else {
                            mealSections(
                                sections = pageMealSections,
                                zone = zone,
                                today = today,
                                wholeKcal = pageWholeKcal,
                                onEdit = onEditMeal,
                                onDelete = onDeleteMeal,
                                onDuplicate = onDuplicateMeal,
                            )
                        }
                    }
                }
            }
        }
    }

    dialogs.breakdownSpec?.let { spec ->
        BreakdownSheet(spec = spec, onDismiss = { onShowBreakdown(null) })
    }
}

/**
 * The pinned date band: part of the app bar's slot, so bar + band are one header the
 * scaffold measures once.
 *
 * Spacing: no top padding. The bar's 48dp content inside its 64dp box already leaves an
 * 8dp base gap, and a second 8dp above the row read as doubled chrome when the two
 * surfaces share a colour. 8dp below keeps the date off the first diary row.
 *
 * Colour: the bar switches to `surfaceContainer` as soon as content scrolls under it
 * (top app bar tokens: surface -> surfaceContainer, binary target read from
 * `overlappedFraction`, animated on the effects token). The band reads the same state and
 * the same spec, or the bar would turn grey while the strip beneath it stayed
 * page-coloured and the two would read as separate surfaces.
 */
@Composable
private fun DateBand(
    date: String,
    today: String,
    dateFormat: String?,
    pagerState: PagerState,
    onDate: (String) -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    val scrolled by remember(scrollBehavior) {
        computedStateOf { scrollBehavior.state.overlappedFraction > 0.01f }
    }
    val bandColor = animateColorAsState(
        targetValue = if (scrolled) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "diaryDateBand",
    )
    Box(
        Modifier
            .fillMaxWidth()
            // Read in the draw phase: a tick of the glide repaints the band without
            // recomposing it or the date row it holds.
            .drawBehind { drawRect(bandColor.value) }
            .testTag("diaryDateBand"),
    ) {
        // Full-bleed so it meets the bar edge to edge; the row keeps the day list's
        // capped width and centre.
        DateNavRow(
            date = date,
            today = today,
            dateFormat = dateFormat,
            pagerState = pagerState,
            onDate = onDate,
            modifier = Modifier
                .cappedContentColumn(list = true)
                .padding(bottom = Dimens.space8),
        )
    }
}

@Composable
internal fun DateNavRow(
    date: String,
    today: String,
    dateFormat: String?,
    pagerState: PagerState,
    onDate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = uiLocale()
    var showPicker by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pagerStep = rememberPanePagerStep()

    fun navigateBy(pageDelta: Int) {
        val target = (pagerState.targetPage + pageDelta).coerceIn(0, DIARY_PAGE_SPAN)
        scope.launch { pagerStep.step(pagerState, target) }
    }

    Row(
        modifier
            .fillMaxWidth()
            // Icon buttons put their glyph 12dp from the edge; subtracting that
            // inset puts the chevrons on the content gutter (16dp at COMPACT,
            // 24dp at MEDIUM+) instead of a fixed compact rail.
            .padding(horizontal = screenGutter() - Dimens.space12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconButton(onClick = { navigateBy(-1) }) {
            Icon(
                ImageVector.vectorResource(R.drawable.chevron_left),
                contentDescription = stringResource(R.string.nutrition_prev_day)
            )
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RowIndicationShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.nutrition_change_date),
                    ) { showPicker = true }
                    .padding(horizontal = Dimens.space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val dateStyle = FrankTextStyles.dateRoll(MaterialTheme.typography)
                val lowerPage by remember(pagerState) {
                    derivedStateOf {
                        diaryRollLowerPage(
                            currentPage = pagerState.currentPage,
                            offsetFraction = pagerState.currentPageOffsetFraction,
                            lastPage = DIARY_PAGE_SPAN,
                        )
                    }
                }
                val upperPage = (lowerPage + 1).coerceAtMost(DIARY_PAGE_SPAN)
                val rollProgressProvider = remember(pagerState) {
                    {
                        diaryRollProgress(
                            currentPage = pagerState.currentPage,
                            offsetFraction = pagerState.currentPageOffsetFraction,
                            lastPage = DIARY_PAGE_SPAN,
                        )
                    }
                }
                RollingDateText(
                    from = prettyDate(diaryDateFor(lowerPage, today), dateFormat, locale),
                    to = prettyDate(diaryDateFor(upperPage, today), dateFormat, locale),
                    progressProvider = rollProgressProvider,
                    accessibleText = prettyDate(date, dateFormat, locale),
                    style = dateStyle,
                )
                Spacer(Modifier.width(Dimens.space4))
                SelectorChevron(
                    expanded = showPicker,
                    size = Dimens.iconSmall,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Always visible, disabled at today: a fading chevron left an invisible
        // reserved box that read as dead space (and hid the affordance entirely).
        // No wrapper Box: IconButton already applies minimumInteractiveComponentSize.
        AppIconButton(onClick = { navigateBy(1) }, enabled = date < today) {
            Icon(
                ImageVector.vectorResource(R.drawable.chevron_right),
                contentDescription = stringResource(R.string.nutrition_next_day)
            )
        }
    }
    if (showPicker) {
        DiaryDatePickerDialog(
            initialDate = LocalDate.parse(date),
            maxDate = LocalDate.parse(today),
            onDateChange = { onDate(it.toString()) },
            onDismiss = { showPicker = false },
        )
    }
}

/** The two adjacent dates share one roll fraction. Equal characters stay put;
 *  changed characters exchange places inside fixed-height clipped cells. */
@Composable
internal fun RollingDateText(
    from: String,
    to: String,
    progressProvider: () -> Float,
    accessibleText: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    Row(
        // Only the selected date reaches accessibility. The outgoing and incoming
        // visual copies must not become two competing announcements.
        modifier.clearAndSetSemantics { text = AnnotatedString(accessibleText) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (from.length == to.length) {
            from.forEachIndexed { index, fromChar ->
                RollingDateCell(
                    from = fromChar.toString(),
                    to = to[index].toString(),
                    progressProvider = progressProvider,
                    style = style,
                )
            }
        } else {
            // Localized short dates can gain a character at a month boundary.
            // Rolling the whole line avoids pairing a digit with a separator.
            RollingDateCell(
                from = from,
                to = to,
                progressProvider = progressProvider,
                style = style,
            )
        }
    }
}

@Composable
private fun RollingDateCell(
    from: String,
    to: String,
    progressProvider: () -> Float,
    style: TextStyle,
) {
    // Same clipped-cell drawing as the committed-value odometer; the date row's
    // driver stays the pager's fractional position (DESIGN.md §3.5, date odometer).
    RollingTextCell(
        from = from,
        to = to,
        progress = progressProvider,
        forward = true,
        style = style,
    )
}

internal fun prettyDate(
    iso: String,
    dateFormat: String? = null,
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String = app.frank.nutrition.NutritionFormats.formatDate(iso, dateFormat, locale)

/** The diary's page space: today is the last page and every earlier day is one
 *  page back, so the swipe can travel arbitrarily far into the past without ever
 *  rebuilding a list — the scheme the material date picker uses. 100k pages is
 *  about 274 years of diary. */
internal const val DIARY_PAGE_SPAN = 100_000

/** How many days' list scroll positions the diary keeps alive. PanePager
 *  pre-composes one page each side (three keys per pass); six leaves room for a
 *  fourth page without evicting the day that is on screen. */
private const val DiaryPageStateCache = 6

/** Page index of [date]; clamped so a clock-skewed future date cannot crash. */
private fun diaryPageFor(date: String, today: String): Int =
    (DIARY_PAGE_SPAN - ChronoUnit.DAYS.between(LocalDate.parse(date), LocalDate.parse(today)))
        .toInt().coerceIn(0, DIARY_PAGE_SPAN)

/** The date shown on page [page], inverse of [diaryPageFor]. */
private fun diaryDateFor(page: Int, today: String): String =
    LocalDate.parse(today).minusDays((DIARY_PAGE_SPAN - page).toLong()).toString()

/** Pager page distance is `page - currentPage - offset`, making continuous
 *  scroll position `currentPage + offset`. Double preserves fractions near page 100,000. */
private fun diaryRollPosition(currentPage: Int, offsetFraction: Float): Double =
    currentPage.toDouble() + offsetFraction.toDouble()

/** Lower page bracketing the continuous pager position. */
internal fun diaryRollLowerPage(currentPage: Int, offsetFraction: Float, lastPage: Int): Int =
    floor(diaryRollPosition(currentPage, offsetFraction)).toInt().coerceIn(0, lastPage)

/** Progress from the lower date to the upper date, including across the pager's
 *  halfway current-page flip. At rest this is zero; at either page edge it is clamped. */
internal fun diaryRollProgress(currentPage: Int, offsetFraction: Float, lastPage: Int): Float {
    val lowerPage = diaryRollLowerPage(currentPage, offsetFraction, lastPage)
    if (lowerPage == lastPage) return 0f
    val position = diaryRollPosition(currentPage, offsetFraction)
    return (position - lowerPage).toFloat().coerceIn(0f, 1f)
}
