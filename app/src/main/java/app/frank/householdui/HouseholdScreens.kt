package app.frank.householdui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import kotlinx.coroutines.launch
import timber.log.Timber

@Composable
fun MenuPlanScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    deps: MenuPlanScreenDeps = MenuPlanScreenDeps.fromGraph(),
    pendingPlanUndo: JournalMarks? = null,
    onPlanUndoShown: () -> Unit = {},
) {
    val plan by deps.householdRepo.menuPlan.collectAsStateWithLifecycle()
    var pendingStockUp by remember { mutableStateOf(false) }
    var pendingCopyWeek by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.menu_plan_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    if (plan.isNotEmpty()) {
                        AppIconButton(
                            onClick = { pendingCopyWeek = true },
                            modifier = Modifier.testTag("planCopyWeekAction"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.content_copy),
                                contentDescription = stringResource(R.string.menu_plan_copy_week),
                            )
                        }
                        AppIconButton(
                            onClick = { pendingStockUp = true },
                            modifier = Modifier.testTag("planStockUpAction"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.shopping_cart),
                                contentDescription = stringResource(R.string.menu_plan_add_needs),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
        ) {
            HouseholdWriteFailedBanner(repo = deps.householdRepo)
            MenuPlanPane(
                modifier = Modifier.fillMaxSize(),
                deps = deps,
                pendingUndo = pendingPlanUndo,
                onPendingUndoShown = onPlanUndoShown,
                pendingStockUp = pendingStockUp,
                onPendingStockUpShown = { pendingStockUp = false },
                pendingCopyWeek = pendingCopyWeek,
                onPendingCopyWeekShown = { pendingCopyWeek = false },
            )
        }
    }
}

@Composable
fun ShoppingListScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    deps: ShoppingListScreenDeps = ShoppingListScreenDeps.fromGraph(),
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.shopping_list_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
        ) {
            HouseholdWriteFailedBanner(repo = deps.householdRepo)
            ShoppingListPane(
                modifier = Modifier.fillMaxSize(),
                deps = deps,
            )
        }
    }
}

@Composable
fun RecipesScreen(
    onOpenRecipe: (recipeId: String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    deps: RecipesScreenDeps = RecipesScreenDeps.fromGraph(),
    pendingRecipeUndo: RecipeDeleted? = null,
    onRecipeUndoShown: () -> Unit = {},
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recipe_title)) },
                navigationIcon = {
                    AppIconButton(onClick = onBack) {
                        Icon(
                            ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
        ) {
            HouseholdWriteFailedBanner(repo = deps.householdRepo)
            RecipesPane(
                onOpenRecipe = onOpenRecipe,
                modifier = Modifier.fillMaxSize(),
                deps = deps,
                pendingUndo = pendingRecipeUndo,
                onPendingUndoShown = onRecipeUndoShown,
            )
        }
    }
}

/**
 * Failed-write banner, shown wherever household writes happen — the household screens
 * AND the pushed recipe detail — so a failed write is never invisible just because
 * the screen that made it is not the root. Retry re-attempts the write queue.
 */
@Composable
internal fun HouseholdWriteFailedBanner(
    repo: HouseholdRepository,
    modifier: Modifier = Modifier,
) {
    val writeFailed by repo.lastWriteFailed.collectAsStateWithLifecycle()
    if (!writeFailed) return
    val retryScope = rememberCoroutineScope()
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        ErrorInline(
            message = stringResource(R.string.household_write_failed_text),
            retryLabel = stringResource(R.string.action_retry),
            onRetry = {
                retryScope.launch {
                    runCatching { repo.retryWrite() }
                        .onFailure { Timber.w(it, "household retryWrite failed") }
                }
            },
            modifier = Modifier
                .testTag("household-write-failed-banner")
                .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
        )
    }
}
