package app.frank.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.nav.LocalTopLevelReselect
import app.frank.nav.tabRootContentWindowInsets
import app.frank.nav.tabRootTopBarWindowInsets
import app.frank.ui.Dimens
import app.frank.ui.screenGutter
import app.frank.ui.topAppBarTitleGutter
import app.frank.ui.ExpressiveListItemModel
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveStackedList
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.SectionHeader
import app.frank.ui.stackedListItemPosition
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import app.frank.ui.rememberCanScroll
import app.frank.ui.rememberTabReselectScrollToTop
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.collectLatest

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onOpenAppearance: () -> Unit = {},
    onOpenCoach: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    onOpenDiaryData: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenReminders: () -> Unit = {},
    onOpenDangerZone: () -> Unit = {},
    onOpenHealthConnect: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    aiFeaturesEnabled: Boolean = true,
    onSetAiFeaturesEnabled: (Boolean) -> Unit = {},
) {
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
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        // Tab root: the suite is an overlay (NavSuiteOverlay), so the root
        // reserves the bar's footprint itself and its scroll viewport never
        // changes with suite visibility.
        contentWindowInsets = tabRootContentWindowInsets(),
        topBar = {
            MediumFlexibleTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.settings_title),
                        // The bar pins its title at 16dp; from MEDIUM the content
                        // gutter is 24dp, so the title takes the difference (0dp at
                        // COMPACT, where both are 16dp).
                        modifier = Modifier.padding(start = topAppBarTitleGutter()),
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
                    // Not `contentColumn`: this screen widens once more at EXPANDED,
                    // a third tier the shared cap does not model (see ui/ContentColumn.kt).
                    .widthIn(
                        max = if (LocalWidthClass.current == WidthClass.EXPANDED) {
                            Dimens.expandedContentMaxWidth
                        } else {
                            Dimens.contentMaxWidth
                        },
                    )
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
                // AI master switch sits above the routine groups: turning it off
                // hides the Coach group below and every other AI surface.
                ExpressiveStackedGroup(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = screenGutter(),
                            end = screenGutter(),
                            top = Dimens.space16,
                        ),
                ) {
                    ExpressiveToggleItem(
                        title = stringResource(R.string.settings_ai_features),
                        subtitle = stringResource(R.string.settings_ai_features_sub),
                        checked = aiFeaturesEnabled,
                        onCheckedChange = onSetAiFeaturesEnabled,
                        modifier = Modifier.testTag("settingsAiFeaturesRow"),
                    )
                }
                val dangerZone = ExpressiveListItemModel(
                    headline = stringResource(R.string.danger_zone),
                    // A warning glyph, not a trash can: the row opens the
                    // destructive-actions screen, it does not delete by itself.
                    leadingIcon = ImageVector.vectorResource(R.drawable.error),
                    leadingPlate = true,
                    trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                    onClick = onOpenDangerZone,
                    testTag = "settingsDangerZoneLink",
                )
                val groups = buildList {
                    add(
                        stringResource(R.string.settings_group_you) to listOf(
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.setting_appearance_behavior),
                                onClick = onOpenAppearance,
                                testTag = "settingsAppearanceLink",
                                leadingIcon = ImageVector.vectorResource(R.drawable.palette),
                                leadingPlate = true,
                                trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                            ),
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.health_section_health_connect),
                                supportingText = stringResource(R.string.setting_health_connect_sub),
                                leadingIcon = ImageVector.vectorResource(R.drawable.monitor_heart_outline),
                                leadingPlate = true,
                                trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                onClick = onOpenHealthConnect,
                                testTag = "settingsHealthConnectLink",
                            ),
                        )
                    )
                    if (aiFeaturesEnabled) {
                        add(
                            stringResource(R.string.settings_group_coach) to listOf(
                                ExpressiveListItemModel(
                                    headline = stringResource(R.string.settings_coach_row),
                                    leadingIcon = ImageVector.vectorResource(R.drawable.face),
                                    leadingPlate = true,
                                    trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                    onClick = onOpenCoach,
                                    testTag = "settingsCoachLink",
                                ),
                                ExpressiveListItemModel(
                                    headline = stringResource(R.string.providers_title),
                                    leadingIcon = ImageVector.vectorResource(R.drawable.hub),
                                    leadingPlate = true,
                                    trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                    onClick = onOpenProviders,
                                    testTag = "settingsProvidersLink",
                                ),
                                ExpressiveListItemModel(
                                    headline = stringResource(R.string.models_title),
                                    leadingIcon = ImageVector.vectorResource(R.drawable.memory),
                                    leadingPlate = true,
                                    trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                    onClick = onOpenModels,
                                    testTag = "settingsModelsLink",
                                ),
                            )
                        )
                    }
                    add(
                        stringResource(R.string.settings_group_app) to listOf(
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.nutrition_reminders),
                                leadingIcon = ImageVector.vectorResource(R.drawable.notifications),
                                leadingPlate = true,
                                trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                onClick = onOpenReminders,
                                testTag = "diary-reminders-link",
                            ),
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.backup_title),
                                // A cloud, not the folder the Diary settings row keeps: two
                                // identical folder plates would read as one duplicated entry.
                                leadingIcon = ImageVector.vectorResource(R.drawable.cloud),
                                leadingPlate = true,
                                trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                onClick = onOpenBackup,
                                testTag = "diary-backup-link",
                            ),
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.diary_settings_title),
                                leadingIcon = ImageVector.vectorResource(R.drawable.folder_open),
                                leadingPlate = true,
                                trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                onClick = onOpenDiaryData,
                                testTag = "settingsDiaryDataLink",
                            ),
                            ExpressiveListItemModel(
                                headline = stringResource(R.string.setting_about),
                                leadingIcon = ImageVector.vectorResource(R.drawable.info),
                                leadingPlate = true,
                                trailingIcon = ImageVector.vectorResource(R.drawable.chevron_right),
                                onClick = onOpenAbout,
                                testTag = "settingsAboutLink",
                            ),
                        )
                    )
                }

                if (LocalWidthClass.current == WidthClass.EXPANDED && groupsBalanced(groups)) {
                    Column {
                        groups.chunked(2).forEach { rowGroups ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Dimens.space24),
                            ) {
                                rowGroups.forEach { (title, items) ->
                                    SettingsGroup(
                                        title = title,
                                        items = items,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowGroups.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    // No inter-group spacer: the floating section header owns the
                    // 24dp top rhythm (§4.5).
                    groups.forEach { (title, items) ->
                        SettingsGroup(title = title, items = items)
                    }
                }
                // Destructive-actions entry: its own plate below the routine groups
                // rather than beside Diary settings and About (DESIGN.md §2.3).
                Spacer(Modifier.height(Dimens.space24))
                ExpressiveStackedList(
                    items = listOf(dangerZone).toImmutableList(),
                    modifier = Modifier.padding(horizontal = screenGutter()),
                )
                // Scroll tail: the last row must not land on the bottom edge, and it
                // must clear the overlay bar.
                Spacer(Modifier.height(Dimens.space24 + padding.calculateBottomPadding()))
            }
        }
    }
}

@Composable
internal fun SettingsGroup(
    title: String,
    items: List<ExpressiveListItemModel>,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        // The title lives on the page ground, not in the card: the first row keeps
        // the stack's rounded top corners (untitled list → StackedListItemPosition.TOP).
        SectionHeader(
            title = title,
        )
        ExpressiveStackedList(
            items = items.toImmutableList(),
            modifier = Modifier.padding(horizontal = screenGutter()),
        )
    }
}

/** Two columns only when whole groups pair row-major and the columns stay balanced. */
internal fun groupsBalanced(groups: List<Pair<String, List<*>>>): Boolean {
    if (groups.size < 2 || groups.size % 2 != 0) return false
    val left = groups.filterIndexed { index, _ -> index % 2 == 0 }.sumOf { it.second.size }
    val right = groups.filterIndexed { index, _ -> index % 2 == 1 }.sumOf { it.second.size }
    return kotlin.math.abs(left - right) <= 1
}
