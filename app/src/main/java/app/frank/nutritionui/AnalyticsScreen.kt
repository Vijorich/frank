package app.frank.nutritionui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.health.HealthProfileRepository
import app.frank.notify.weeklyDigestText
import app.frank.nutrition.CorrelationResult
import app.frank.nutrition.CorrelationStrength
import app.frank.nutrition.DailyBucket
import app.frank.nutrition.DailyValue
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.GRAMS_PER_KG
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.NarrativeTexts
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TdeeBreakdown
import app.frank.nutrition.computeMealPatterns
import app.frank.nutrition.computeTrends
import app.frank.nutrition.computeWeeklyDigest
import app.frank.nutrition.correlationStrength
import app.frank.nutrition.exceedingTarget
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.fromGrams
import app.frank.nutrition.measurementsInWindow
import app.frank.nutrition.uiNumber
import app.frank.settings.PdfExportDialog
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.DailyColumnsChart
import app.frank.ui.DataPanel
import app.frank.ui.rememberOneShotEntryPulse
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.FrankTextStyles
import app.frank.ui.MacroCell
import app.frank.ui.MenuAction
import app.frank.ui.macroCellTexts
import app.frank.ui.nutritionSeries
import app.frank.ui.ChartTokens
import app.frank.ui.trendDirectionRes
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AnalyticsScreen(
    onBack: () -> Unit,
    onOpenDiary: () -> Unit = {},
    repo: NutritionRepository = App.graph.nutritionRepo,
    profileRepo: HealthProfileRepository = App.graph.healthProfileRepo,
    vm: AnalyticsViewModel = viewModel(initializer = { AnalyticsViewModel(repo, profileRepo) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val digestSubject = stringResource(R.string.share_digest_subject)
    val shareVia = stringResource(R.string.share_via)
    val trendsSubject = stringResource(R.string.share_trends_subject)
    val patternsSubject = stringResource(R.string.share_patterns_subject)
    var pdfDialog by rememberSaveable { mutableStateOf(false) }

    fun shareText(subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        context.startActivity(Intent.createChooser(intent, shareVia))
    }

    AnalyticsContent(
        state = state,
        onShareText = { subject, body -> shareText(subject, body) },
        onShareDigest = { shareText(digestSubject, weeklyDigestText(context, repo)) },
        onBack = onBack,
        onOpenDiary = onOpenDiary,
        onExportPdf = { pdfDialog = true },
    )
    if (pdfDialog) {
        PdfExportDialog(repo = repo, onDismiss = { pdfDialog = false }, appContext = context.applicationContext)
    }
}

/** Stateless analytics renderer; data-heavy derivation lives in [AnalyticsViewModel]. */
@Composable
internal fun AnalyticsContent(
    state: AnalyticsUiState,
    onShareText: (subject: String, body: String) -> Unit,
    onShareDigest: () -> Unit,
    onBack: () -> Unit,
    onOpenDiary: () -> Unit = {},
    onExportPdf: () -> Unit = {},
) {
    val zone = state.zone
    val today = state.today
    val startDate = state.startDate
    val dateFormat = state.dateFormat
    val buckets = state.buckets
    val goals = state.goals
    val calorieGoal = state.calorieGoal
    val calorieDays = state.calorieDays
    val avgKcal = state.avgKcal
    val macroAverages = state.macroAverages
    val measurements = state.measurements
    val hasAnyData = state.hasAnyData

    val unit = state.weightUnit ?: DEFAULT_WEIGHT_UNIT
    val locale = uiLocale()
    val units = DisplayUnits(NutritionFormats.lengthUnit(state.lengthUnitPref, locale), unit)
    val context = LocalContext.current
    val texts = remember(context) { NarrativeTexts.fromResources(context) }
    val kcalLabel = stringResource(R.string.unit_kcal)
    // The chart asks for a value label once per plotted column: one formatter per
    // locale, not one per point.
    val wholeKcal = rememberWholeNumberText(locale)
    val trendsSubject = stringResource(R.string.share_trends_subject)
    val patternsSubject = stringResource(R.string.share_patterns_subject)
    var shareMenuOpen by remember { mutableStateOf(false) }

    // The narrative bodies: a card renders without a header (its caption already
    // frames the range), a shared text carries its own header so it reads
    // standalone outside the app.
    fun trendsBody(includeHeader: Boolean): String = computeTrends(
        buckets,
        goals.takeUnless { it.isEmpty },
        texts,
        weekStart = NutritionFormats.weekStart(state.weekStartPref, locale),
        formatDate = { prettyDate(it, dateFormat, locale) },
        includeHeader = includeHeader,
        locale = locale,
        includeWater = state.waterTrackingEnabled,
        formatNumber = uiNumber(locale),
    )
    fun patternsBody(includeHeader: Boolean): String = computeMealPatterns(
        buckets,
        zone,
        texts,
        formatDate = { prettyDate(it, dateFormat, locale) },
        includeHeader = includeHeader,
        includeWater = state.waterTrackingEnabled,
        formatNumber = uiNumber(locale),
    )
    val weekStartIso = LocalDate.parse(today)
        .with(
            java.time.temporal.TemporalAdjusters.previousOrSame(
                NutritionFormats.weekStart(state.weekStartPref, locale)
            )
        )
        .toString()
    val weekMeasurements = remember(measurements, state.enabledKinds, zone, weekStartIso, today) {
        measurementsInWindow(measurements, state.enabledKinds, zone, weekStartIso, today)
    }
    fun digestBody(week: List<DailyBucket>): String = computeWeeklyDigest(
        week,
        goals.takeUnless { it.isEmpty },
        texts,
        formatDate = { NutritionFormats.formatDate(it, dateFormat, locale) },
        zone = zone,
        measurements = weekMeasurements,
        units = units,
        includeHeader = false,
        includeWater = state.waterTrackingEnabled,
        formatNumber = uiNumber(locale),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.analytics_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    // The share picker is an anchored popup at the button, not a
                    // center-screen dialog: the four destinations are one tap deep
                    // and open where the finger was.
                    Box {
                        AppIconButton(
                            onClick = { shareMenuOpen = true },
                            modifier = Modifier.testTag("analyticsShare"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.ic_share),
                                contentDescription = stringResource(R.string.cd_share),
                            )
                        }
                        AppActionsMenu(
                            expanded = shareMenuOpen,
                            onDismissRequest = { shareMenuOpen = false },
                            actions = listOf(
                                MenuAction(
                                    stringResource(R.string.pdf_export_title),
                                    tag = "analytics-share-pdf",
                                ) { onExportPdf() },
                                MenuAction(
                                    stringResource(R.string.analytics_trends),
                                    tag = "analytics-share-trends",
                                ) { onShareText(trendsSubject, trendsBody(true)) },
                                MenuAction(
                                    stringResource(R.string.analytics_patterns),
                                    tag = "analytics-share-patterns",
                                ) { onShareText(patternsSubject, patternsBody(true)) },
                                MenuAction(
                                    stringResource(R.string.analytics_digest),
                                    tag = "analytics-share-digest",
                                ) { onShareDigest() },
                            ).toImmutableList(),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val chartGoalLine = calorieGoal
                ?.takeIf { it > 0 }
                ?.let {
                    stringResource(
                        R.string.analytics_chart_goal_value,
                        formatQuantity(it, locale, decimals = 0),
                    )
                }
            val firstIndex = buckets.indexOfFirst { it.calories > 0 }
            val lastIndex = buckets.indexOfLast { it.calories > 0 }
            val loggedPlot = if (firstIndex >= 0 && lastIndex >= firstIndex) {
                buckets.subList(firstIndex, lastIndex + 1)
            } else {
                emptyList()
            }
            // The chart caps its columns; every label below must describe that same
            // visible slice, not the wider selected window.
            val chartBuckets = loggedPlot.takeLast(ChartTokens.BodyChartDays)
            // A single logged day is one point, not a trend: the chart waits for a
            // second one.
            val chartPoints = remember(chartBuckets) {
                chartBuckets
                    .filter { it.calories > 0 }
                    .map {
                        DailyValue(
                            LocalDate.parse(it.date).toEpochDay(),
                            it.calories,
                        )
                    }
            }
            val chartEntryPulse = rememberOneShotEntryPulse(chartPoints.size >= 2)
            val firstLogged = chartBuckets.firstOrNull { it.calories > 0 }
            val lastLogged = chartBuckets.lastOrNull { it.calories > 0 }
            val chartDescription = if (firstLogged != null && lastLogged != null) {
                buildString {
                    append(
                        stringResource(
                            R.string.analytics_chart_desc,
                            prettyDate(firstLogged.date, dateFormat, locale),
                            prettyDate(lastLogged.date, dateFormat, locale),
                            stringResource(
                                trendDirectionRes(firstLogged.calories, lastLogged.calories, 25.0)
                            ),
                            formatQuantity(lastLogged.calories, locale, decimals = 0),
                        )
                    )
                    chartGoalLine?.let { append(". ").append(it) }
                }
            } else {
                stringResource(R.string.analytics_chart_need_more_days)
            }
            Column(
                Modifier
                    .cappedContentColumn()
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (!hasAnyData) {
                        EmptyState(
                            title = stringResource(R.string.analytics_empty),
                            icon = ImageVector.vectorResource(R.drawable.monitoring),
                            description = stringResource(R.string.analytics_empty_desc),
                            action = {
                                AppFilledTonalButton(
                                    onClick = onOpenDiary,
                                    modifier = Modifier.testTag("analyticsOpenDiary"),
                                ) {
                                    Text(stringResource(R.string.nutrition_diary_title))
                                }
                            },
                        )
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(Dimens.space16))
                            DataPanel(modifier = Modifier.testTag("analytics-energy-panel")) {
                                Column(
                                    Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(Dimens.space8),
                                ) {
                                    WindowHero(
                                        avgKcal = avgKcal,
                                        calorieDays = calorieDays,
                                        windowDays = buckets.size,
                                        goal = calorieGoal,
                                        hardCeiling = goals.isHardCeiling(GoalLimit.CALORIES),
                                        modifier = Modifier.testTag("analytics-hero"),
                                    )
                                    // A single logged day is one point, not a
                                    // trend: the chart waits for a second one.
                                    if (chartPoints.size >= 2) {
                                        // Plot bounds are the visible columns: the labels
                                        // and scale describe this exact slice.
                                        val peakKcal = chartBuckets.maxOf { it.calories }
                                        DailyColumnsChart(
                                            points = chartPoints,
                                            color = nutritionSeries().calories,
                                            contentDescription = chartDescription,
                                            formatValue = { y ->
                                                wholeKcal(y) + " " + kcalLabel
                                            },
                                            formatDate = { day ->
                                                prettyDate(
                                                    LocalDate.ofEpochDay(day).toString(),
                                                    dateFormat,
                                                    locale,
                                                )
                                            },
                                            tag = "analytics-daily",
                                            // Summary chart, not the taller body-metric detail plot.
                                            height = ChartTokens.AreaChartHeight,
                                            entryPulse = chartEntryPulse,
                                        )
                                        // Analytical scale context: the plot starts at a real
                                        // zero baseline, so both ends must be visible.
                                        Text(
                                            stringResource(
                                                R.string.analytics_chart_scale,
                                                formatQuantity(peakKcal, locale, decimals = 0),
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("analytics-chart-scale"),
                                        )
                                        // One quiet context line replaces the removed
                                        // axis labels: the window the sparkline covers.
                                        Text(
                                            stringResource(
                                                R.string.trend_range_plain,
                                                prettyDate(chartBuckets.first().date, dateFormat, locale),
                                                prettyDate(chartBuckets.last().date, dateFormat, locale),
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("analytics-chart-range"),
                                        )
                                        if (chartGoalLine != null) {
                                            Text(
                                                chartGoalLine,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.testTag("analytics-chart-goal"),
                                            )
                                        }
                                    } else {
                                        Text(
                                            stringResource(R.string.analytics_chart_need_more_days),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("analytics-chart-hint"),
                                        )
                                    }
                                    if (macroAverages.hasAny) {
                                        WindowMacros(macroAverages, goals)
                                    }
                                }
                            }
                            // DataPanel-to-DataPanel gap: 16dp (DESIGN.md §3.3).
                            Spacer(Modifier.height(Dimens.space16))

                            if (state.correlations.isNotEmpty()) {
                                CorrelationsSection(state.correlations.toImmutableList())
                            }

                            // The formula prior alone is a guess from profile
                            // settings, not data about the window: the panel waits
                            // for a measured source (adaptive or wearable).
                            state.expenditure
                                ?.takeIf { it.adaptiveKcal != null || it.wearableKcal != null }
                                ?.let { expenditure ->
                                    Spacer(Modifier.height(Dimens.space16))
                                    ExpenditureSection(expenditure, unit)
                                }

                            // What changed: one card per narrative, always
                            // expanded, last on the page. A card renders only
                            // when its window has something to say.
                            if (buckets.any { it.nonEmpty }) {
                                // Each narrative regenerates prose over the whole
                                // window: derived once per input change, not per
                                // recomposition.
                                val trendsText = remember(
                                    buckets, goals, texts, state.weekStartPref, locale, dateFormat,
                                    state.waterTrackingEnabled,
                                ) { trendsBody(false) }
                                Spacer(Modifier.height(Dimens.space16))
                                NarrativeCard(
                                    title = stringResource(R.string.analytics_trends),
                                    caption = stringResource(
                                        R.string.trend_range_days,
                                        prettyDate(buckets.first().date, dateFormat, locale),
                                        prettyDate(buckets.last().date, dateFormat, locale),
                                        buckets.size,
                                    ),
                                    text = trendsText,
                                    tag = "analytics-trends-card",
                                )
                                val patternsText = remember(
                                    buckets, zone, texts, dateFormat, locale,
                                    state.waterTrackingEnabled,
                                ) {
                                    patternsBody(false)
                                }
                                Spacer(Modifier.height(Dimens.space16))
                                NarrativeCard(
                                    title = stringResource(R.string.analytics_patterns),
                                    caption = stringResource(
                                        R.string.trend_range_logged,
                                        prettyDate(buckets.first().date, dateFormat, locale),
                                        prettyDate(buckets.last().date, dateFormat, locale),
                                        buckets.count { it.nonEmpty },
                                        buckets.size,
                                    ),
                                    text = patternsText,
                                    tag = "analytics-patterns-card",
                                )
                            }
                            val weekBuckets = remember(buckets, weekStartIso) {
                                buckets.filter { it.date >= weekStartIso }
                            }
                            if (weekBuckets.any { it.nonEmpty } || weekMeasurements.isNotEmpty()) {
                                val digestText = remember(
                                    buckets, goals, texts, dateFormat, locale, zone,
                                    weekMeasurements, weekStartIso, today, units,
                                    state.waterTrackingEnabled,
                                ) { digestBody(weekBuckets) }
                                Spacer(Modifier.height(Dimens.space16))
                                NarrativeCard(
                                    title = stringResource(R.string.analytics_digest),
                                    caption = stringResource(
                                        R.string.trend_range_plain,
                                        prettyDate(weekStartIso, dateFormat, locale),
                                        prettyDate(today, dateFormat, locale),
                                    ),
                                    text = digestText,
                                    tag = "analytics-digest-card",
                                )
                            }
                            Spacer(Modifier.height(Dimens.space24))
                        }
                    }
            }
        }
    }
}

/** One "What changed" narrative as its own always-expanded card. */
@Composable
private fun NarrativeCard(title: String, caption: String, text: String, tag: String) {
    DataPanel(Modifier.testTag(tag)) {
        TextSection(title = title, caption = caption, text = text)
    }
}

data class WindowMacroAverages(
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val hasProtein: Boolean,
    val hasCarbs: Boolean,
    val hasFat: Boolean,
) {
    /** Whether any macro has a record in the window — an absent macro must not
     *  render as "0 g" (DESIGN.md §6.1). */
    val hasAny: Boolean get() = hasProtein || hasCarbs || hasFat

    companion object {
        fun of(buckets: List<DailyBucket>): WindowMacroAverages {
            // Presence is per record, not per value: a meal that carries the
            // nutrient counts even when the amount is zero.
            val proteinDays = buckets.count { b -> b.meals.any { it.proteinG != null } }
            val carbDays = buckets.count { b -> b.meals.any { it.carbsG != null } }
            val fatDays = buckets.count { b -> b.meals.any { it.fatG != null } }
            fun average(sum: Double, days: Int): Double = if (days > 0) sum / days else 0.0
            return WindowMacroAverages(
                proteinG = average(buckets.sumOf { it.proteinG }, proteinDays),
                carbsG = average(buckets.sumOf { it.carbsG }, carbDays),
                fatG = average(buckets.sumOf { it.fatG }, fatDays),
                hasProtein = proteinDays > 0,
                hasCarbs = carbDays > 0,
                hasFat = fatDays > 0,
            )
        }
    }
}

@Composable
private fun WindowHero(
    avgKcal: Int,
    calorieDays: Int,
    windowDays: Int,
    goal: Double?,
    hardCeiling: Boolean,
    modifier: Modifier = Modifier,
) {
    val over = nutritionSeries().over
    val isOver = exceedingTarget(hardCeiling, avgKcal.toDouble(), goal)
    val locale = uiLocale()
    // The hero figure is the same whole-kcal number the rows and tiles print.
    val whole = rememberWholeNumberText(locale)
    val remainingTemplate = stringResource(R.string.nutrition_remaining_of_goal)
    val overTemplate = stringResource(R.string.nutrition_over_kcal)
    val goalUnset = stringResource(R.string.nutrition_goal_unset)
    val statusText = when {
        goal == null || goal <= 0.0 -> goalUnset
        else -> {
            val left = (goal - avgKcal).roundToInt()
            if (left >= 0) {
                remainingTemplate.format(
                    formatQuantity(left.toDouble(), locale, decimals = 0),
                    formatQuantity(goal, locale, decimals = 0),
                )
            } else {
                overTemplate.format(formatQuantity((-left).toDouble(), locale, decimals = 0))
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        if (calorieDays > 0) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    whole(avgKcal.toDouble()),
                    style = FrankTextStyles.heroNumber(MaterialTheme.typography),
                    color = if (isOver) over else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("analytics-average"),
                )
                Spacer(Modifier.width(Dimens.space4))
                Text(
                    stringResource(R.string.nutrition_kcal_unit),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Dimens.space4),
                )
            }
            Text(
                stringResource(R.string.analytics_avg_caption),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                statusText,
                style = FrankTextStyles.tabular(MaterialTheme.typography.bodyLarge),
                color = if (isOver) over else MaterialTheme.colorScheme.onSurface,
            )
        } else {
            // An average over zero logged days would be a bare "0": say what is
            // missing instead of printing the zero.
            Text(
                stringResource(R.string.analytics_no_calorie_days),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("analytics-average"),
            )
        }
        if (windowDays > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = Dimens.space4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.analytics_days_logged),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.analytics_days_logged_value, calorieDays, windowDays),
                    style = FrankTextStyles.tabular(MaterialTheme.typography.labelSmall),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun WindowMacros(averages: WindowMacroAverages, goals: NutritionGoals) {
    val proteinLabel = stringResource(R.string.nutrition_protein)
    val fatLabel = stringResource(R.string.nutrition_fat)
    val carbsLabel = stringResource(R.string.nutrition_carbs)
    val metState = stringResource(R.string.nutrition_goal_met_state)
    val series = nutritionSeries()

    /** Protein, carbs and fat are minimums (DESIGN.md §3.1): passing one is the
     *  win, not "over goal" — only ceilings (sugar, caffeine, sodium) read as over. */
    fun met(goal: Double?, grams: Double): String? =
        if (goal != null && grams >= goal) metState else null

    // IntrinsicSize.Min + fillMaxHeight: the same bottom-line contract as the
    // diary hero's P/C/F row, so a caption wrapping in one column cannot walk
    // the other columns' tracks down.
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        // P/C/F — the macro order used everywhere else in the app (goals, diary).
        val protein = macroCellTexts(
            value = averages.proteinG,
            goal = goals.dailyProteinG,
            recorded = averages.hasProtein,
            valueWithUnit = true,
        )
        MacroCell(
            label = proteinLabel,
            valueText = protein.valueText,
            caption = protein.caption,
            spokenCaption = protein.spokenCaption,
            progress = protein.progress,
            color = series.protein,
            stateDescription = met(goals.dailyProteinG, averages.proteinG),
            showTrack = protein.showTrack,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            ceiling = false,
            animate = false,
        )
        val carbs = macroCellTexts(
            value = averages.carbsG,
            goal = goals.dailyCarbsG,
            recorded = averages.hasCarbs,
            valueWithUnit = true,
        )
        MacroCell(
            label = carbsLabel,
            valueText = carbs.valueText,
            caption = carbs.caption,
            spokenCaption = carbs.spokenCaption,
            progress = carbs.progress,
            color = series.carbs,
            stateDescription = met(goals.dailyCarbsG, averages.carbsG),
            showTrack = carbs.showTrack,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            ceiling = false,
            animate = false,
        )
        val fat = macroCellTexts(
            value = averages.fatG,
            goal = goals.dailyFatG,
            recorded = averages.hasFat,
            valueWithUnit = true,
        )
        MacroCell(
            label = fatLabel,
            valueText = fat.valueText,
            caption = fat.caption,
            spokenCaption = fat.spokenCaption,
            progress = fat.progress,
            color = series.fat,
            stateDescription = met(goals.dailyFatG, averages.fatG),
            showTrack = fat.showTrack,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            ceiling = false,
            animate = false,
        )
    }
}

@Composable
private fun CorrelationsSection(results: ImmutableList<CorrelationResult>) {
    val locale = uiLocale()
    DataPanel(
        Modifier.testTag("correlationsSection"),
    ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            SectionTitle(stringResource(R.string.analytics_correlations))
            results.forEach { result ->
                val spec = MeasurementCatalog.spec(result.metric)
                Text(
                    stringResource(
                        R.string.correlation_row,
                        stringResource(spec.labelRes),
                        stringResource(strengthRes(correlationStrength(result.r))),
                        stringResource(directionRes(result.r < 0)),
                        formatQuantity(result.r, locale, decimals = 2),
                        result.days,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .testTag("correlationRow-${result.metric.name}")
                        .fillMaxWidth(),
                )
            }
            Text(
                stringResource(R.string.correlation_disclaimer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The TDEE panel: every source with the days behind it, the blend the goal
 *  math actually uses, and the measured weekly weight pace. */
@Composable
private fun ExpenditureSection(exp: TdeeBreakdown, weightUnit: String) {
    val locale = uiLocale()
    val kcalLabel = stringResource(R.string.unit_kcal)
    val weightLabel = stringResource(
        if (weightUnit == "lb") R.string.unit_lb else R.string.unit_kg
    )
    DataPanel(Modifier.testTag("expenditureSection")) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            SectionTitle(stringResource(R.string.analytics_expenditure))
            Text(
                stringResource(R.string.analytics_expenditure_caption),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            fun kcal(value: Double): String =
                formatQuantity(value, locale, decimals = 0) + " " + kcalLabel
            exp.formulaKcal?.let {
                ExpenditureRow(
                    stringResource(R.string.analytics_exp_formula),
                    kcal(it),
                    null,
                    "exp-formula"
                )
            }
            exp.adaptiveKcal?.let {
                ExpenditureRow(
                    stringResource(R.string.analytics_exp_adaptive),
                    kcal(it),
                    stringResource(R.string.analytics_exp_days, exp.adaptiveDays),
                    "exp-adaptive"
                )
            }
            exp.wearableKcal?.let {
                ExpenditureRow(
                    stringResource(R.string.analytics_exp_wearable),
                    kcal(it),
                    stringResource(R.string.analytics_exp_days, exp.wearableDays),
                    "exp-wearable"
                )
            }
            ExpenditureRow(
                stringResource(R.string.analytics_exp_blend),
                kcal(exp.blendedKcal),
                null,
                "exp-blend",
                prominent = true,
            )
            exp.adaptiveWeeklyChangeKg?.let { weekly ->
                // The sign comes from the rounded display value: a slope that rounds
                // to zero prints an unsigned zero, never "−0 kg". A signed figure
                // wears the typographic minus, like the weight tiles.
                val change = fromGrams(weekly * GRAMS_PER_KG, weightUnit)
                val sign = if (change > 0.0) "+" else if (change < 0.0) "\u2212" else ""
                val value = formatQuantity(abs(change), locale)
                Text(
                    stringResource(
                        R.string.analytics_exp_weekly,
                        sign + value,
                        weightLabel
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("exp-weekly"),
                )
            }
        }
    }
}

@Composable
private fun ExpenditureRow(label: String, value: String, days: String?, tag: String, prominent: Boolean = false) {
    Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label + (days?.let { stringResource(R.string.detail_separator, it) } ?: ""),
            style = if (prominent) {
                MaterialTheme.typography.bodyLargeEmphasized
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = if (prominent) {
                FrankTextStyles.widgetValue(MaterialTheme.typography)
            } else {
                FrankTextStyles.rowValue(MaterialTheme.typography)
            },
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun strengthRes(strength: CorrelationStrength): Int = when (strength) {
    CorrelationStrength.WEAK -> R.string.correlation_strength_weak
    CorrelationStrength.MODERATE -> R.string.correlation_strength_moderate
    CorrelationStrength.STRONG -> R.string.correlation_strength_strong
}

private fun directionRes(negative: Boolean): Int =
    if (negative) R.string.correlation_direction_negative else R.string.correlation_direction_positive

@Composable
private fun TextSection(title: String, text: String, caption: String? = null) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        SectionTitle(title)
        if (caption != null) {
            Text(
                caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
