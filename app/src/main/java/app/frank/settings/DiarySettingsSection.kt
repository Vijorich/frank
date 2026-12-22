package app.frank.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.isValidTimeZone
import app.frank.ui.AppMenuChoiceRow
import app.frank.ui.AppMenuPlate
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.AppSearchBar
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveDropdownItem
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.MenuOption
import app.frank.ui.SelectorChevron
import app.frank.ui.SectionHeader
import app.frank.ui.heading
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.ZoneId

@Composable
fun DiarySettingsSection(
    repo: NutritionRepository,
    modifier: Modifier = Modifier
) {
    val settings by repo.settings.collectAsStateWithLifecycle()
    val goals by repo.goals.collectAsStateWithLifecycle()
    val currentTz = settings.timezone?.takeIf { it.isNotBlank() && isValidTimeZone(it) }
    val deviceTz = ZoneId.systemDefault().id
    var tzPickerOpen by remember { mutableStateOf(false) }

    Column(modifier) {
        SectionHeader(
            stringResource(R.string.settings_group_region),
        )
        ExpressiveStackedGroup(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
        ) {
            // A dropdown-lookalike row that opens a dialog instead of the usual
            // press-position menu on purpose: the timezone list holds hundreds of
            // zones, far too many for a menu, so it gets the searchable dialog picker
            // below while the row keeps the dropdown affordance.
            ExpressiveListItem(
                headline = stringResource(R.string.settings_timezone),
                supportingText = currentTz ?: stringResource(
                    R.string.settings_timezone_auto_device,
                    deviceTz,
                ),
                trailing = {
                    SelectorChevron(
                        expanded = tzPickerOpen,
                        size = Dimens.iconRow,
                    )
                },
                onClick = { tzPickerOpen = true },
                modifier = Modifier.testTag("timezone-row"),
                position = stackedListItemPosition(0, 4),
            )
            ExpressiveDropdownItem(
                title = stringResource(R.string.settings_date_format),
                subtitle = NutritionFormats.formatDate(
                    SAMPLE_DATE,
                    settings.dateFormat,
                    uiLocale()
                ),
                options = listOf(
                    MenuOption("system", stringResource(R.string.settings_date_system)),
                    MenuOption("dd.MM.yyyy", stringResource(R.string.settings_date_dmy)),
                    MenuOption("MM/dd/yyyy", stringResource(R.string.settings_date_mdy)),
                    MenuOption("dd.MM.yy", stringResource(R.string.settings_date_dmy_short)),
                    MenuOption("iso", stringResource(R.string.settings_date_iso)),
                ).toImmutableList(),
                selectedKey = settings.dateFormat ?: "system",
                onSelectRequest = { picked ->
                    repo.updateSettings { it.copy(dateFormat = picked.takeIf { v -> v != "system" }) }
                },
                modifier = Modifier.testTag("date-format-row"),
                tagPrefix = "date-format",
                position = stackedListItemPosition(1, 4),
            )
            ExpressiveDropdownItem(
                title = stringResource(R.string.settings_week_start),
                subtitle = weekStartLabel(settings.weekStart),
                options = listOf(
                    MenuOption(0, stringResource(R.string.settings_week_system)),
                    MenuOption(1, stringResource(R.string.settings_week_monday)),
                    MenuOption(7, stringResource(R.string.settings_week_sunday)),
                ).toImmutableList(),
                selectedKey = settings.weekStart ?: 0,
                onSelectRequest = { picked ->
                    repo.updateSettings { it.copy(weekStart = picked.takeIf { v -> v != 0 }) }
                },
                modifier = Modifier.testTag("week-start-row"),
                tagPrefix = "week-start",
                position = stackedListItemPosition(2, 4),
            )
            ExpressiveDropdownItem(
                title = stringResource(R.string.settings_length_unit),
                subtitle = lengthUnitLabel(settings.lengthUnit),
                options = listOf(
                    MenuOption("system", stringResource(R.string.settings_length_system)),
                    MenuOption("cm", stringResource(R.string.settings_length_cm)),
                    MenuOption("in", stringResource(R.string.settings_length_in)),
                ).toImmutableList(),
                selectedKey = settings.lengthUnit ?: "system",
                onSelectRequest = { picked ->
                    repo.updateSettings { it.copy(lengthUnit = picked.takeIf { v -> v != "system" }) }
                },
                modifier = Modifier.testTag("length-unit-row"),
                tagPrefix = "length-unit",
                position = stackedListItemPosition(3, 4),
            )
        }

        SectionHeader(
            stringResource(R.string.settings_group_measurements),
        )
        ExpressiveStackedGroup(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
        ) {
            ExpressiveDropdownItem(
                title = stringResource(R.string.weight_unit),
                subtitle = weightUnitLabel(settings.weightUnit),
                options = listOf(
                    MenuOption("kg", stringResource(R.string.settings_weight_unit_kg)),
                    MenuOption("lb", stringResource(R.string.settings_weight_unit_lb)),
                ).toImmutableList(),
                selectedKey = settings.weightUnit ?: "kg",
                onSelectRequest = { picked -> repo.updateSettings { it.copy(weightUnit = picked) } },
                modifier = Modifier.testTag("weight-unit-row"),
                tagPrefix = "weight-unit",
                position = stackedListItemPosition(0, 4),
            )
            ExpressiveDropdownItem(
                title = stringResource(R.string.settings_weight_precision),
                subtitle = weightPrecisionLabel(settings.weightPrecision),
                options = listOf(
                    MenuOption(
                        0.1,
                        stringResource(R.string.settings_weight_precision_coarse),
                        stringResource(R.string.settings_weight_precision_coarse_desc),
                    ),
                    MenuOption(
                        0.05,
                        stringResource(R.string.settings_weight_precision_fine),
                        stringResource(R.string.settings_weight_precision_fine_desc),
                    ),
                ).toImmutableList(),
                selectedKey = settings.weightPrecision ?: 0.1,
                onSelectRequest = { picked ->
                    repo.updateSettings { it.copy(weightPrecision = picked.takeIf { v -> v != 0.1 }) }
                },
                modifier = Modifier.testTag("weight-precision-row"),
                tagPrefix = "weight-precision",
                position = stackedListItemPosition(1, 4),
            )
            ExpressiveDropdownItem(
                title = stringResource(R.string.settings_height_precision),
                subtitle = heightPrecisionLabel(settings.heightPrecision),
                options = listOf(
                    MenuOption(
                        1.0,
                        stringResource(R.string.settings_height_precision_whole),
                        stringResource(R.string.settings_height_precision_whole_desc),
                    ),
                    MenuOption(
                        0.5,
                        stringResource(R.string.settings_height_precision_decimal),
                        stringResource(R.string.settings_height_precision_decimal_desc),
                    ),
                ).toImmutableList(),
                selectedKey = settings.heightPrecision ?: 1.0,
                onSelectRequest = { picked ->
                    repo.updateSettings { it.copy(heightPrecision = picked.takeIf { v -> v != 1.0 }) }
                },
                modifier = Modifier.testTag("height-precision-row"),
                tagPrefix = "height-precision",
                position = stackedListItemPosition(2, 4),
            )
            val trendStrength = TrendSmoothStrength.fromSetting(settings.trendSmoothing)
            ExpressiveDropdownItem(
                title = stringResource(R.string.settings_trend_smoothing),
                subtitle = trendSmoothingLabel(trendStrength),
                options = listOf(
                    MenuOption(
                        TrendSmoothStrength.NONE,
                        stringResource(R.string.settings_trend_smoothing_none),
                        stringResource(R.string.settings_trend_smoothing_none_desc),
                    ),
                    MenuOption(
                        TrendSmoothStrength.SOFT,
                        stringResource(R.string.settings_trend_smoothing_soft),
                        stringResource(R.string.settings_trend_smoothing_soft_desc),
                    ),
                    MenuOption(
                        TrendSmoothStrength.MEDIUM,
                        stringResource(R.string.settings_trend_smoothing_medium),
                        stringResource(R.string.settings_trend_smoothing_medium_desc),
                    ),
                    MenuOption(
                        TrendSmoothStrength.STRONG,
                        stringResource(R.string.settings_trend_smoothing_strong),
                        stringResource(R.string.settings_trend_smoothing_strong_desc),
                    ),
                ).toImmutableList(),
                selectedKey = trendStrength,
                onSelectRequest = { picked ->
                    repo.updateSettings { it.copy(trendSmoothing = picked.settingKey) }
                },
                modifier = Modifier.testTag("trend-smoothing-row"),
                tagPrefix = "trend-smoothing",
                position = stackedListItemPosition(3, 4),
            )
        }

        SectionHeader(
            stringResource(R.string.settings_group_other),
        )
        ExpressiveStackedGroup(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
        ) {
            ExpressiveToggleItem(
                title = stringResource(R.string.setting_water_tracking),
                checked = settings.waterTrackingEnabled,
                onCheckedChange = { on ->
                    // Water is opt-in: while off every water surface is hidden
                    // (rows, goal, reminders, coach surfaces) and the stored
                    // entries are kept for when it comes back on.
                    repo.updateSettings { it.copy(waterTrackingEnabled = on) }
                },
                modifier = Modifier.testTag("water-tracking-row"),
                position = stackedListItemPosition(0, 1),
            )
        }

        SectionHeader(
            stringResource(R.string.nutrition_hard_ceilings_title),
        )
        ExpressiveStackedGroup(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = screenGutter()),
        ) {
            GoalLimit.entries.forEachIndexed { index, limit ->
                val value = when (limit) {
                    GoalLimit.CALORIES -> goals.dailyCalories
                    GoalLimit.SUGAR -> goals.dailySugarG
                    GoalLimit.CAFFEINE -> goals.dailyCaffeineMg
                    GoalLimit.SODIUM -> goals.dailySodiumMg
                }
                // A ceiling only makes sense when its goal has a value. Zero is a
                // real limit for sugar, caffeine and sodium; a zero calorie goal
                // is not a target.
                val enabled = value != null && (limit != GoalLimit.CALORIES || value > 0.0)
                ExpressiveToggleItem(
                    title = stringResource(limit.labelRes()),
                    checked = limit in goals.hardCeilings && value != null,
                    onCheckedChange = { on ->
                        repo.setGoals { current ->
                            current.copy(
                                hardCeilings = if (on) {
                                    current.hardCeilings + limit
                                } else {
                                    current.hardCeilings - limit
                                }
                            )
                        }
                    },
                    enabled = enabled,
                    modifier = Modifier.testTag("hard-ceiling-${limit.name}"),
                    position = stackedListItemPosition(index, GoalLimit.entries.size),
                )
            }
        }
    }
    if (tzPickerOpen) {
        TimeZonePickerSheet(
            current = currentTz,
            deviceZone = deviceTz,
            onPick = { tz ->
                repo.updateSettings { it.copy(timezone = tz) }
                tzPickerOpen = false
            },
            onDismiss = { tzPickerOpen = false },
        )
    }
}

private fun GoalLimit.labelRes(): Int = when (this) {
    GoalLimit.CALORIES -> R.string.nutrition_calories
    GoalLimit.SUGAR -> R.string.nutrition_sugar
    GoalLimit.CAFFEINE -> R.string.nutrition_caffeine
    GoalLimit.SODIUM -> R.string.nutrition_sodium
}

@Composable
private fun heightPrecisionLabel(precision: Double?): String = stringResource(
    if (precision == 0.5) R.string.settings_height_precision_decimal_desc else R.string.settings_height_precision_whole_desc,
)

@Composable
private fun weightUnitLabel(unit: String?): String = stringResource(
    if (unit == "lb") R.string.settings_weight_unit_lb else R.string.settings_weight_unit_kg,
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TimeZonePickerSheet(
    current: String?,
    deviceZone: String,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().imePadding().padding(bottom = Dimens.space24)) {
            Text(
                stringResource(R.string.settings_timezone),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = Dimens.space24)
                    .heading(),
            )
            Spacer(Modifier.height(Dimens.space4))
            Text(
                stringResource(R.string.settings_timezone_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Dimens.space24),
            )
            Spacer(Modifier.height(Dimens.space16))
            TimeZoneSearchList(current = current, deviceZone = deviceZone, onPick = onPick)
        }
    }
}

/** The query field and the zone list, in a scope of their own: the search text is
 *  read here, so a keystroke re-filters the list (over the ~600 available zones)
 *  instead of rebuilding the sheet's header. */
// Three siblings emitted straight into the sheet's column: the sheet owns the gaps.
@Suppress("ComposeMultipleContentEmitters")
@Composable
private fun ColumnScope.TimeZoneSearchList(
    current: String?,
    deviceZone: String,
    onPick: (String?) -> Unit,
) {
    val zones = remember { ZoneId.getAvailableZoneIds().sorted() }
    val query = rememberTextFieldState()
    val queryText = query.text.toString()
    val filtered = remember(zones, queryText) {
        val q = queryText.trim()
        if (q.isBlank()) zones else zones.filter { it.contains(q, ignoreCase = true) }
    }
    val rowCount = filtered.size + 1
    AppSearchBar(
        state = query,
        hint = stringResource(R.string.settings_timezone_search),
        clearDescription = stringResource(R.string.cd_clear_search),
        modifier = Modifier.testTag("timezone-search"),
    )
    Spacer(Modifier.height(Dimens.space8))
    // The weighted plate caps the zone list at the sheet's remaining height,
    // so the header stays visible when the IME lifts the content.
    AppMenuPlate(
        Modifier
            .weight(1f, fill = false)
            .padding(horizontal = Dimens.space24),
    ) {
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .heightIn(max = Dimens.dialogListMaxHeight)
        ) {
            item(key = "timezone-auto", contentType = "tzrow") {
                AppMenuChoiceRow(
                    index = 0,
                    count = rowCount,
                    label = stringResource(R.string.settings_timezone_auto),
                    supportingText = deviceZone,
                    selected = current == null,
                    onClick = { onPick(null) },
                    modifier = Modifier.testTag("tz-auto"),
                )
            }
            itemsIndexed(filtered, key = { _, zone -> zone }, contentType = { _, _ -> "tzrow" }) { index, zone ->
                AppMenuChoiceRow(
                    index = index + 1,
                    count = rowCount,
                    label = zone,
                    selected = zone == current,
                    onClick = { onPick(zone) },
                    modifier = Modifier.testTag("tz-$zone"),
                )
            }
        }
    }
}

@Composable
private fun trendSmoothingLabel(strength: TrendSmoothStrength): String = stringResource(
    when (strength) {
        TrendSmoothStrength.NONE -> R.string.settings_trend_smoothing_none
        TrendSmoothStrength.SOFT -> R.string.settings_trend_smoothing_soft
        TrendSmoothStrength.MEDIUM -> R.string.settings_trend_smoothing_medium
        TrendSmoothStrength.STRONG -> R.string.settings_trend_smoothing_strong
    },
)

private const val SAMPLE_DATE = "2026-12-31"

@Composable
private fun lengthUnitLabel(unit: String?): String = stringResource(
    when (unit) {
        "cm" -> R.string.settings_length_cm
        "in" -> R.string.settings_length_in
        else -> R.string.settings_length_system
    },
)

@Composable
private fun weekStartLabel(weekStart: Int?): String = stringResource(
    when (weekStart) {
        1 -> R.string.settings_week_monday
        7 -> R.string.settings_week_sunday
        else -> R.string.settings_week_system
    },
)

@Composable
private fun weightPrecisionLabel(precision: Double?): String = stringResource(
    if (precision == 0.05) R.string.settings_weight_precision_fine_desc else R.string.settings_weight_precision_coarse_desc,
)
