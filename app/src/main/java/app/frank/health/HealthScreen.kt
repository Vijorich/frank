package app.frank.health

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.dateInTz
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.formatWeight
import app.frank.nutrition.unitLabels
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.resolveZone
import app.frank.nav.LocalTopLevelReselect
import app.frank.nav.energyHeroElement
import app.frank.nav.tabRootContentWindowInsets
import app.frank.nav.tabRootTopBarWindowInsets
import app.frank.nutritionui.EnergyPanel
import app.frank.nutritionui.WaterDialog
import app.frank.nutritionui.WaterLadderRow
import app.frank.settings.UiPrefs
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.screenGutter
import app.frank.ui.topAppBarTitleGutter
import app.frank.ui.ErrorInline
import app.frank.ui.HubTile
import app.frank.ui.HubTileGrid
import app.frank.ui.HubTileItem
import app.frank.ui.ProfileAvatar
import app.frank.ui.SectionHeader
import app.frank.ui.VerticalDisclosure
import app.frank.ui.rememberCanScroll
import app.frank.ui.rememberTabReselectScrollToTop
import app.frank.ui.uiLocale
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class HealthScreenDeps(
    val profileRepo: HealthProfileRepository,
    val nutritionRepo: NutritionRepository,
    val uiPrefs: UiPrefs,
) {
    companion object {
        fun fromGraph() = HealthScreenDeps(
            App.graph.healthProfileRepo,
            App.graph.nutritionRepo,
            App.graph.uiPrefs,
        )
    }
}

@Composable
fun HealthScreen(
    onOpenProfile: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenMeasurements: () -> Unit,
    onOpenNutrition: () -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenMenuPlan: () -> Unit = {},
    onOpenShoppingList: () -> Unit = {},
    onOpenRecipes: () -> Unit = {},
    onOpenHealthConnect: () -> Unit = {},
    deps: HealthScreenDeps = HealthScreenDeps.fromGraph(),
    vm: HealthViewModel = viewModel { HealthViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // The water editor opens right on the hub so a save never teleports the
    // user into the diary; only the hero panel opens it. Water tracking off:
    // neither the row nor the editor is a surface, so a stale saved draft
    // must not resurrect the dialog either.
    var addingWater by rememberSaveable { mutableStateOf(false) }
    val zone = resolveZone(state.settings.timezone)
    val waterTrackingOn = state.settings.waterTrackingEnabled

    HealthContent(
        state = state,
        onRetryWrites = { scope.launch { vm.retryWrites() } },
        onOpenProfile = onOpenProfile,
        onOpenGoals = onOpenGoals,
        onOpenMeasurements = onOpenMeasurements,
        onOpenNutrition = onOpenNutrition,
        onOpenAnalytics = onOpenAnalytics,
        onOpenMenuPlan = onOpenMenuPlan,
        onOpenShoppingList = onOpenShoppingList,
        onOpenRecipes = onOpenRecipes,
        onOpenHealthConnect = onOpenHealthConnect,
        onAddWater = { addingWater = true },
    )

    if (addingWater && waterTrackingOn) {
        WaterDialog(
            repo = deps.nutritionRepo,
            zone = zone,
            date = state.today,
            dayWaterMl = state.todayWaterMl,
            goalMl = state.goals.dailyWaterMl,
            onDismiss = { addingWater = false },
        )
    }
}

/** Stateless health-home renderer; data derivation lives in [HealthViewModel]. */
@Composable
internal fun HealthContent(
    state: HealthUiState,
    onOpenProfile: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenMeasurements: () -> Unit,
    onOpenNutrition: () -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenMenuPlan: () -> Unit = {},
    onOpenShoppingList: () -> Unit = {},
    onOpenRecipes: () -> Unit = {},
    onOpenHealthConnect: () -> Unit = {},
    onRetryWrites: () -> Unit = {},
    onAddWater: () -> Unit = {},
    now: () -> Instant = Instant::now,
) {
    val unit = state.settings.weightUnit ?: "kg"
    val hasCalorieGoal = state.goals.dailyCalories?.let { it > 0 } == true
    val zone = resolveZone(state.settings.timezone)
    val greetingName = greetingNameOrNull(state.profileName)
    val greetingText = rememberGreetingText(greetingName, zone, now)

    val scrollState = rememberScrollState()
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(
        state = topAppBarState,
        canScroll = rememberCanScroll(scrollState, topAppBarState),
    )
    val scrollToTop = rememberTabReselectScrollToTop()
    val reselects = LocalTopLevelReselect.current
    LaunchedEffect(reselects) {
        reselects.collectLatest { scrollToTop.scrollToTop(scrollState, scrollBehavior) }
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        // Tab root: the suite is an overlay (NavSuiteOverlay), so the hub reserves
        // the bar's footprint itself and its scroll viewport never changes with
        // suite visibility.
        contentWindowInsets = tabRootContentWindowInsets(),
        topBar = {
            MediumFlexibleTopAppBar(
                title = {
                    Text(
                        greetingText ?: stringResource(R.string.health_title),
                        // Long profile names ellipsize: the flexible bar's title slot
                        // clips a wrapped title rather than growing.
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // Same MEDIUM+ gutter alignment as the Settings root title.
                        modifier = Modifier
                            .padding(start = topAppBarTitleGutter())
                            .then(
                                if (greetingText != null) {
                                    Modifier.testTag("healthGreeting")
                                } else {
                                    Modifier
                                }
                            ),
                    )
                },
                windowInsets = tabRootTopBarWindowInsets(),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .cappedContentColumn()
                    .fillMaxSize()
                    // No bottom padding: the tab root scrolls under the overlay bar,
                    // so the bar rising on a return covers rows instead of exposing a
                    // background-coloured reserve block. The tail spacer carries the
                    // bar's clearance instead (NavSuiteOverlay / LocalNavSuiteReserve).
                    .padding(
                        start = padding.calculateStartPadding(LocalLayoutDirection.current),
                        end = padding.calculateEndPadding(LocalLayoutDirection.current),
                        top = padding.calculateTopPadding(),
                    )
                    .consumeWindowInsets(padding)
                    .verticalScroll(scrollState),
            ) {
                if (state.nutritionWriteFailed || state.profileWriteFailed) {
                    ErrorInline(
                        message = stringResource(R.string.health_write_failed),
                        retryLabel = stringResource(R.string.action_retry),
                        onRetry = onRetryWrites,
                        modifier = Modifier
                            .testTag("write-failed-banner")
                            .padding(
                                start = Dimens.space16,
                                end = Dimens.space16,
                                top = Dimens.space16,
                                bottom = Dimens.space8,
                            ),
                    )
                }

                val showHero = state.todayMealCount > 0 || hasCalorieGoal
                // Water is opt-in: with tracking off the hub row is gone even on a
                // logged day — the entries stay stored for when it returns.
                val showWater = state.settings.waterTrackingEnabled &&
                    (state.todayWaterMl > 0 || (state.goals.dailyWaterMl ?: 0) > 0)
                // The hero shows the goal on an empty day or today's food; the
                // water row shows logged water or a configured goal. With neither, the hub starts at
                // its first section header — no placeholder card, and the
                // leading spacer belongs to the cards, not to the screen: the
                // header's own 32dp top spacing is the rhythm.
                // The hero is the hub end of the energy-hero shared element
                // (nav/NavTransitions.kt's ENERGY_HERO_KEY / Modifier.energyHeroElement,
                // paired with the Diary's today panel). A clean signal exists —
                // SharedTransitionScope.isTransitionActive via
                // LocalNavSharedTransitionScope — but swapping the hero in and out of
                // a VerticalDisclosure on that signal would remount the shared element
                // mid-flight, which is worse than a plain reveal. The panel and the
                // spacer that positions it therefore stay instant; only the blocks
                // below it, which are not shared, unfold.
                if (showHero || showWater) {
                    Spacer(Modifier.height(Dimens.space16))
                }
                if (showHero) {
                    HealthHeroPanel(
                        state = state,
                        onOpenDiary = onOpenNutrition,
                    )
                    VerticalDisclosure(visible = showWater) {
                        Spacer(Modifier.height(Dimens.space16))
                    }
                }
                // Water reads as part of the hero group but sits outside the panel:
                // the widget owns nutrients only (the same bare-ladder treatment as
                // the diary's secondary rows). The first section header owns the
                // gap below it, so the water row adds no trailing spacer.
                VerticalDisclosure(visible = showWater) {
                    WaterLadderRow(
                        waterMl = state.todayWaterMl,
                        goalMl = state.goals.dailyWaterMl,
                        onClick = onAddWater,
                        modifier = Modifier
                            .padding(horizontal = screenGutter())
                            .testTag("healthWaterRow"),
                    )
                }

                HealthHubSections(
                    state = state,
                    unit = unit,
                    onOpenProfile = onOpenProfile,
                    onOpenGoals = onOpenGoals,
                    onOpenMeasurements = onOpenMeasurements,
                    onOpenAnalytics = onOpenAnalytics,
                    onOpenMenuPlan = onOpenMenuPlan,
                    onOpenShoppingList = onOpenShoppingList,
                    onOpenRecipes = onOpenRecipes,
                    onOpenHealthConnect = onOpenHealthConnect,
                )
                Spacer(Modifier.height(Dimens.space24 + padding.calculateBottomPadding()))
            }
        }
    }
}

/** Recompute the greeting at the next period boundary; the produceState coroutine
 *  cancels with the composition, so there is no extra motion surface or ticker. */
@Composable
private fun rememberGreetingText(
    name: String?,
    zone: ZoneId,
    now: () -> Instant,
): String? {
    if (name == null) return null
    val period by produceState(
        initialValue = greetingPeriodAt(now(), zone),
        key1 = zone,
    ) {
        while (true) {
            val current = now()
            value = greetingPeriodAt(current, zone)
            delay(millisUntilNextGreetingBoundary(current, zone))
        }
    }
    return stringResource(period.greetingRes(), name)
}

@StringRes
private fun GreetingPeriod.greetingRes(): Int = when (this) {
    GreetingPeriod.MORNING -> R.string.health_greeting_morning
    GreetingPeriod.AFTERNOON -> R.string.health_greeting_afternoon
    GreetingPeriod.EVENING -> R.string.health_greeting_evening
}

@Composable
private fun HealthSectionHeader(title: String) {
    SectionHeader(
        title = title,
        titleStyle = MaterialTheme.typography.titleLargeEmphasized,
        textAlign = TextAlign.Center,
        topSpacing = Dimens.space32,
        contentGap = Dimens.space20,
    )
}

@Composable
private fun HealthHubSections(
    state: HealthUiState,
    unit: String,
    onOpenProfile: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenMeasurements: () -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenMenuPlan: () -> Unit,
    onOpenShoppingList: () -> Unit,
    onOpenRecipes: () -> Unit,
    onOpenHealthConnect: () -> Unit,
) {
    val locale = uiLocale()
    val labels = unitLabels()
    val zone = resolveZone(state.settings.timezone)
    val weightText = state.latestWeight?.let {
        formatWeight(
            it.weightG,
            unit,
            locale,
            labels,
            state.settings.weightPrecision,
        )
    }
    val weighInDate = state.latestWeight?.let { entry ->
        parseInstantOrNull(entry.loggedAtIso)?.let { instant ->
            NutritionFormats.formatDate(
                dateInTz(instant, zone),
                state.settings.dateFormat,
                locale,
            )
        }
    }
    val profileSupport = state.profileName.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.health_section_profile_desc)
    val calorieGoal = state.goals.dailyCalories?.takeIf { it > 0 }
    // No goal / no weight: the supporting line states the absence once; a "–"
    // value slot on top of it would say the same thing twice.
    val goalValue = calorieGoal?.let {
        stringResource(R.string.nutrition_kcal, formatQuantity(it, locale, decimals = 0))
    }

    HealthSectionHeader(stringResource(R.string.health_group_you))
    HubTileGrid(
        items = listOf(
            HubTileItem(primary = true) { modifier ->
                HubTile(
                    title = stringResource(R.string.health_section_profile),
                    supportingText = profileSupport,
                    leading = {
                        ProfileAvatar(
                            name = state.profileName,
                            imageBase64 = state.avatarJpegBase64,
                            modifier = Modifier.testTag("healthProfileAvatar"),
                        )
                    },
                    onClick = onOpenProfile,
                    primary = true,
                    testTag = "health-profile-row",
                    modifier = modifier,
                )
            },
            HubTileItem { modifier ->
                HubTile(
                    title = stringResource(R.string.nutrition_goals),
                    value = goalValue,
                    supportingText = if (calorieGoal == null) {
                        stringResource(R.string.health_goals_not_set)
                    } else {
                        null
                    },
                    onClick = onOpenGoals,
                    testTag = "health-goals-row",
                    modifier = modifier,
                )
            },
            HubTileItem { modifier ->
                HubTile(
                    title = stringResource(R.string.health_section_health_connect),
                    supportingText = stringResource(R.string.setting_health_connect_sub),
                    onClick = onOpenHealthConnect,
                    testTag = "health-health-connect-row",
                    modifier = modifier,
                )
            },
        ),
    )

    HealthSectionHeader(stringResource(R.string.health_group_tracking))
    HubTileGrid(
        items = listOf(
            HubTileItem { modifier ->
                HubTile(
                    title = stringResource(R.string.health_section_measurements),
                    value = weightText,
                    supportingText = if (weightText == null) {
                        stringResource(R.string.health_measurements_none)
                    } else {
                        null
                    },
                    caption = if (weightText != null) weighInDate else null,
                    onClick = onOpenMeasurements,
                    testTag = "health-measurements-row",
                    modifier = modifier,
                )
            },
            HubTileItem { modifier ->
                HubTile(
                    title = stringResource(R.string.health_section_analytics),
                    onClick = onOpenAnalytics,
                    testTag = "health-analytics-row",
                    modifier = modifier,
                )
            },
        ),
    )

    HealthSectionHeader(stringResource(R.string.health_group_planning))
    HubTileGrid(
        items = listOf(
            HubTileItem(primary = true) { modifier ->
                HubTile(
                    title = stringResource(R.string.menu_plan_title),
                    onClick = onOpenMenuPlan,
                    primary = true,
                    testTag = "health-menu-plan-row",
                    modifier = modifier,
                )
            },
            HubTileItem { modifier ->
                HubTile(
                    title = stringResource(R.string.shopping_list_title),
                    onClick = onOpenShoppingList,
                    testTag = "health-shopping-list-row",
                    modifier = modifier,
                )
            },
            HubTileItem { modifier ->
                HubTile(
                    title = stringResource(R.string.recipe_title),
                    onClick = onOpenRecipes,
                    testTag = "health-recipes-row",
                    modifier = modifier,
                )
            },
        ),
    )
}

@Composable
private fun HealthHeroPanel(
    state: HealthUiState,
    onOpenDiary: () -> Unit,
) {
    val foodEmpty = state.todayMealCount == 0
    val hasCalorieGoal = state.goals.dailyCalories?.let { it > 0 } == true
    EnergyPanel(
        dayMeals = state.todayMeals,
        totals = state.todayTotals,
        goals = state.goals,
        goalMode = foodEmpty && hasCalorieGoal,
        onShowBreakdown = null,
        onClick = onOpenDiary,
        onClickLabel = stringResource(R.string.health_open_diary),
        modifier = Modifier
            .testTag("health-hero")
            // The hub end of the energy hero: carries into the Diary's today panel.
            .energyHeroElement(),
    )
}
