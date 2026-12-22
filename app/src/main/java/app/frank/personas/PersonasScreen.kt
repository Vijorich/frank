@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.frank.personas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppFab
import app.frank.ui.AppIconButton
import app.frank.ui.ConfirmDialog
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.RoutedScreen
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.LocalWidthClass
import app.frank.ui.MenuAction
import app.frank.ui.RowMenuState
import app.frank.ui.StackedListItemPosition
import app.frank.ui.PersonaAvatar
import app.frank.ui.WidthClass
import app.frank.ui.animatedListItem
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.StateFlow

data class PersonasScreenDeps(
    val repo: PersonaRepository,
) {
    fun personasState(): StateFlow<List<Persona>> = repo.personas

    fun selectedState(): StateFlow<String?> = repo.selected

    companion object {
        fun fromGraph(): PersonasScreenDeps = PersonasScreenDeps(App.graph.personaRepo)
    }
}

@Composable
fun PersonasScreen(
    onAddPersona: () -> Unit = {},
    onEditPersona: (String) -> Unit = {},
    onBack: () -> Unit = {},
    editingPersonaId: String? = null,
    deps: PersonasScreenDeps = PersonasScreenDeps.fromGraph(),
    vm: PersonasViewModel = viewModel { PersonasViewModel(deps) },
) {
    val state by vm.state.collectAsStateWithLifecycle()
    PersonasContent(
        state = state,
        onAddPersona = onAddPersona,
        onEditPersona = onEditPersona,
        onBack = onBack,
        editingPersonaId = editingPersonaId,
        onSelect = vm::select,
        onRequestDelete = vm::requestDelete,
        onConfirmDelete = vm::confirmDelete,
    )
}

/** Stateless personas-list renderer; selection/deletion live in [PersonasViewModel]. */
@Composable
internal fun PersonasContent(
    state: PersonasUiState,
    onAddPersona: () -> Unit,
    onEditPersona: (String) -> Unit,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    onRequestDelete: (Persona?) -> Unit,
    onConfirmDelete: () -> Unit,
    editingPersonaId: String? = null,
) {
    val expanded = LocalWidthClass.current == WidthClass.EXPANDED
    RoutedScreen(
        title = stringResource(R.string.personas_title),
        onBack = onBack,
        backTestTag = "personas-back",
        fab = { fabState ->
            AppFab(
                label = stringResource(R.string.cd_add_persona),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = onAddPersona,
                state = fabState,
                modifier = Modifier.testTag("personas-add-fab"),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .contentColumn(list = true)
                    .fillMaxSize()
                    .selectableGroup()
                    .consumeWindowInsets(padding),
                contentPadding = PaddingValues(
                    start = padding.calculateStartPadding(LocalLayoutDirection.current),
                    top = padding.calculateTopPadding() + Dimens.space8,
                    end = padding.calculateEndPadding(LocalLayoutDirection.current),
                    bottom = Dimens.scrollFabClearance + padding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
            ) {
                if (state.personas.isEmpty()) {
                    item(key = "personas_empty", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.personas_empty_title),
                            description = stringResource(R.string.personas_empty_desc),
                            icon = ImageVector.vectorResource(R.drawable.face),
                        )
                    }
                }
                itemsIndexed(state.personas, key = { _, it -> it.id }, contentType = { _, _ -> "personarow" }) { index, p ->
                    val pos = stackedListItemPosition(index, state.personas.size)
                    PersonaRow(
                        p,
                        // Answered inside the row, not in this item scope.
                        isSelected = {
                            if (expanded) {
                                editingPersonaId == p.id
                            } else {
                                state.selectedId == p.id
                            }
                        },
                        onClick = { onSelect(p.id) },
                        onEdit = { onEditPersona(p.id) },
                        onDelete = if (p.isDefault) null else ({ onRequestDelete(p) }),
                        modifier = animatedListItem(),
                        position = pos,
                    )
                }
            }
        }
    }

    state.pendingDelete?.let { p ->
        ConfirmDialog(
            title = stringResource(R.string.personas_delete_title, p.name),
            text = stringResource(R.string.personas_delete_text),
            onConfirm = onConfirmDelete,
            onDismiss = { onRequestDelete(null) },
        )
    }
}

@Composable
fun PersonaRow(
    p: Persona,
    isSelected: () -> Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
) {
    val editLabel = stringResource(R.string.action_edit)
    val deleteLabel = stringResource(R.string.action_delete)
    val moreLabel = stringResource(R.string.cd_more)
    val defaultLabel = stringResource(R.string.personas_default)
    val selected = isSelected()
    val menuState = remember { RowMenuState() }
    // Gutter outside, unpadded anchor inside: pressPosition and the popup must share
    // the same origin.
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = screenGutter())
    ) {
        Box(Modifier.fillMaxWidth()) {
            ExpressiveListItem(
                headline = p.name,
                supportingText = if (p.isDefault) defaultLabel else null,
                position = position,
                // Custom actions live on the row itself: it is the node a TalkBack
                // user lands on, and it merges its own children.
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        customActions =
                            listOf(CustomAccessibilityAction(editLabel) { onEdit(); true }) +
                                listOfNotNull(onDelete?.let { CustomAccessibilityAction(deleteLabel) { it(); true } })
                    }
                    .testTag("persona-row-${p.id}"),
                leading = {
                    PersonaAvatar(
                        size = Dimens.avatarRow,
                        selected = selected,
                    ) { Text(p.emoji, style = MaterialTheme.typography.titleMedium) }
                },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIconButton(onClick = { menuState.openAtLastPress() }) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.more_vert),
                                contentDescription = moreLabel
                            )
                        }
                    }
                },
                selected = selected,
                selectionRole = Role.RadioButton,
                onClick = onClick,
                onLongClickLabel = moreLabel,
                menuState = menuState,
            )
            AppActionsMenu(
                expanded = menuState.expanded,
                onDismissRequest = { menuState.close() },
                offset = menuState.offset,
                dragState = menuState,
                actions = buildList {
                    add(MenuAction(editLabel) { onEdit() })
                    onDelete?.let { onDeleteAction ->
                        add(MenuAction(deleteLabel, destructive = true) { onDeleteAction() })
                    }
                }.toImmutableList(),
            )
        }
    }
}
