package app.frank.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.nutrition.MemoryEntry
import app.frank.nutrition.MemoryPromptComposer
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppButton
import app.frank.ui.AppFab
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.ConfirmDialog
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.RoutedScreen
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.MenuAction
import app.frank.ui.StackedListItemPosition
import app.frank.ui.animatedListItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import app.frank.ui.rememberScreenSnackbar
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant

class CoachMemoryScreenDeps(
    val nutritionRepo: NutritionRepository,
) {
    companion object {
        fun fromGraph() = CoachMemoryScreenDeps(App.graph.nutritionRepo)
    }
}

@Composable
fun CoachMemoryScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    deps: CoachMemoryScreenDeps = CoachMemoryScreenDeps.fromGraph(),
    vm: CoachMemoryViewModel = viewModel { CoachMemoryViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val memoryDeletedMsg = stringResource(R.string.memory_deleted_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val snackbar = rememberScreenSnackbar()

    RoutedScreen(
        title = stringResource(R.string.memory_title),
        modifier = modifier,
        onBack = onBack,
        snackbarHost = { SnackbarHost(snackbar.host) },
        actions = {
            if (state.memory.isNotEmpty()) {
                // Rare and destructive: one overflow owns it, keeping the
                // clear-all action off the top bar's primary path.
                var moreOpen by remember { mutableStateOf(false) }
                Box {
                    AppIconButton(
                        onClick = { moreOpen = true },
                        modifier = Modifier.testTag("memoryMoreButton"),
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
                                stringResource(R.string.memory_clear_all),
                                destructive = true,
                                tag = "memoryClearAllButton",
                            ) {
                                moreOpen = false
                                vm.setClearingAll(true)
                            },
                        ).toImmutableList(),
                    )
                }
            }
        },
        fab = { fabState ->
            AppFab(
                label = stringResource(R.string.memory_add),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = { vm.setAdding(true) },
                state = fabState,
                modifier = Modifier.testTag("memoryAddButton"),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            CoachMemoryList(
                state = state,
                repo = deps.nutritionRepo,
                onSetAdding = vm::setAdding,
                onEdit = vm::edit,
                onDelete = { entry ->
                    // Undo-first: a single memory entry is reversible, so it deletes
                    // immediately and the snackbar restores it (§5.7).
                    vm.delete(entry)
                    snackbar.destructiveUndo(memoryDeletedMsg, undoLabel) {
                        vm.restore(entry)
                    }
                },
                onSetClearingAll = vm::setClearingAll,
                onAdd = vm::add,
                onUpdateText = vm::updateText,
                onClearAll = vm::clearAll,
                modifier = Modifier.consumeWindowInsets(padding),
                contentPadding = PaddingValues(
                    start = padding.calculateStartPadding(LocalLayoutDirection.current),
                    top = padding.calculateTopPadding() + Dimens.space8,
                    end = padding.calculateEndPadding(LocalLayoutDirection.current),
                    bottom = Dimens.scrollFabClearance + padding.calculateBottomPadding(),
                ),
            )
        }
    }
}

@Composable
private fun CoachMemoryList(
    state: CoachMemoryUiState,
    repo: NutritionRepository,
    onSetAdding: (Boolean) -> Unit,
    onEdit: (MemoryEntry?) -> Unit,
    onDelete: (MemoryEntry) -> Unit,
    onSetClearingAll: (Boolean) -> Unit,
    onAdd: (String) -> Unit,
    onUpdateText: (MemoryEntry, String) -> Unit,
    onClearAll: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val memory = state.memory
    EffectsCrossfade(
        targetState = memory.isEmpty(),
        modifier = modifier
            .contentColumn(list = true)
            .fillMaxSize(),
        label = "coachMemoryContent",
    ) { empty ->
        if (empty) {
            EmptyState(
                title = stringResource(R.string.memory_empty),
                icon = ImageVector.vectorResource(R.drawable.memory),
                description = stringResource(R.string.memory_empty_desc),
                modifier = Modifier.padding(contentPadding),
            )
        } else {
            val sentCount = remember(memory) { MemoryPromptComposer.sentCount(memory) }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
            ) {
                if (sentCount < memory.size) {
                    item(key = "memory_prompt_limited", contentType = "note") {
                        Text(
                            stringResource(
                                R.string.memory_prompt_limited,
                                sentCount,
                                memory.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .padding(horizontal = screenGutter())
                                .testTag("memoryPromptLimited"),
                        )
                    }
                }
                itemsIndexed(memory, key = { _, it -> it.id }, contentType = { _, _ -> "memoryrow" }) { index, entry ->
                    val pos = stackedListItemPosition(index, memory.size)
                    ExpressiveListItem(
                        headline = entry.text,
                        supportingText = memoryRowSubtitle(entry, repo),
                        position = pos,
                        trailing = {
                            ExpressiveTrailingIcon(
                                ImageVector.vectorResource(R.drawable.edit)
                            )
                        },
                        onClick = { onEdit(entry) },
                        modifier = animatedListItem()
                            .padding(horizontal = screenGutter())
                            .testTag("memory-row-${entry.id}"),
                    )
                }
            }
        }
    }

    if (state.adding) {
        MemoryEditDialog(
            titleRes = R.string.memory_add,
            initial = "",
            onConfirm = onAdd,
            onDismiss = { onSetAdding(false) },
        )
    }

    state.editing?.let { entry ->
        MemoryEditDialog(
            titleRes = R.string.memory_edit_title,
            initial = entry.text,
            onConfirm = { t -> onUpdateText(entry, t) },
            onDismiss = { onEdit(null) },
            onDelete = {
                onDelete(entry)
                onEdit(null)
            },
        )
    }

    if (state.clearingAll) {
        ConfirmDialog(
            title = stringResource(R.string.memory_clear_confirm_title),
            text = stringResource(R.string.memory_clear_confirm_text),
            confirmLabel = stringResource(R.string.action_delete_all),
            onConfirm = onClearAll,
            onDismiss = { onSetClearingAll(false) },
        )
    }
}

@Composable
private fun memoryRowSubtitle(
    entry: MemoryEntry,
    repo: NutritionRepository,
): String {
    // The user's date format, read once per row: the rows re-render on every
    // store emission, and `formatDate`'s own cache keeps the formatter cheap.
    val date = runCatching {
        Instant.parse(entry.updatedAtIso ?: entry.createdAtIso)
            .atZone(repo.zone())
            .toLocalDate()
            .toString()
    }.getOrNull()
        ?.let { NutritionFormats.formatDate(it, LocalDateFormat.current, uiLocale()) }
        .orEmpty()
    val source =
        stringResource(if (entry.createdByUser) R.string.memory_source_you else R.string.memory_source_coach)
    return when {
        date.isBlank() -> source
        source.isBlank() -> date
        else -> stringResource(R.string.profile_memory_subtitle, date, source)
    }
}

@Composable
private fun MemoryEditDialog(
    @androidx.annotation.StringRes titleRes: Int,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val textState = rememberSaveable(saver = TextFieldState.Saver) {
        TextFieldState(initial)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            Column {
                AppTextField(
                    state = textState,
                    label = stringResource(titleRes),
                    inputTransformation = InputTransformation.maxLengthReject(NutritionRepository.MAX_MEMORY_TEXT_LEN),
                    characterLimit = NutritionRepository.MAX_MEMORY_TEXT_LEN,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.memoryEditorMinHeight),
                )
                if (onDelete != null) {
                    Spacer(Modifier.height(Dimens.space8))
                    AppFilledTonalButton(
                        onClick = onDelete,
                        destructive = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.action_delete)) }
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = { onConfirm(textState.text.toString().trim()) },
                enabled = textState.text.isNotBlank(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
