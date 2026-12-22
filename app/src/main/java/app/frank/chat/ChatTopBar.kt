package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.personas.Persona
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppIconButton
import app.frank.ui.AppSelectionMenuContent
import app.frank.ui.LocalWidthClass
import app.frank.ui.MenuAction
import app.frank.ui.MenuActionGroup
import app.frank.ui.MenuOption
import app.frank.ui.RowMenuState
import app.frank.ui.WidthClass
import app.frank.ui.pressPosition
import app.frank.ui.rememberSelectionWhileOpen
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun ChatTopBar(
    chatTitle: String,
    currentModelName: String,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
    onRenameRequest: () -> Unit,
    modelMenuEnabled: Boolean,
    onOpenModels: () -> Unit,
    onOpenPersonas: () -> Unit,
    onOpenKnowledge: () -> Unit,
    personas: ImmutableList<Persona>,
    activePersonaId: String,
    onSelectPersona: (String) -> Unit,
) {
    val overflowMenu = remember { RowMenuState() }
    // Persona is the coach's identity - it changes voice and behavior, so it belongs
    // in the header. The model is technical context and stays in the overflow menu.
    val activePersonaName = personas.firstOrNull { it.id == activePersonaId }
        ?.name
        ?.takeIf { it.isNotBlank() }
    val subtitle = activePersonaName ?: currentModelName
    // One merged semantics node: TalkBack announces title + persona/model as a
    // single label instead of two stops for one logical bar. The bar renders the
    // subtitle in Material's own subtitle slot, which owns the subtitle type and
    // the collapse behaviour; the visible subtitle text is cleared because its
    // words are already in the title's description.
    val showSubtitle = subtitle != chatTitle
    val spokenTitle = if (showSubtitle) "$chatTitle, $subtitle" else chatTitle
    TopAppBar(
        // The chat's own name is the identity; the persona/model is context, shown
        // as the subtitle (in expanded list-detail there is no back arrow to fall
        // back on).
        title = {
            Text(
                chatTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics { contentDescription = spokenTitle },
            )
        },
        subtitle = if (showSubtitle) {
            {
                Text(
                    subtitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // Both fall back to the app name while unresolved (session not
                    // loaded, or no provider has a model): never render "Frank" over
                    // "Frank".
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        } else {
            {}
        },
        scrollBehavior = scrollBehavior,
        navigationIcon = {
            // Detail pane is paired with the list only on EXPANDED; COMPACT and
            // MEDIUM are single-pane, so the back affordance is required there.
            if (LocalWidthClass.current != WidthClass.EXPANDED) {
                AppIconButton(onClick = onBack) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.arrow_back),
                        contentDescription = stringResource(R.string.cd_back)
                    )
                }
            }
        },
        actions = {
            // Labels, icons and the three lists are rebuilt on every ChatContent
            // recomposition (per streamed token): remember them so the menus get the
            // same instances and skip.
            val renameLabel = stringResource(R.string.action_rename)
            val personaLabel = stringResource(R.string.chat_menu_persona)
            val modelLabel = stringResource(R.string.chat_menu_model)
            val knowledgeLabel = stringResource(R.string.chat_menu_knowledge)
            val chatGroupLabel = stringResource(R.string.chat_menu_group_chat)
            val coachGroupLabel = stringResource(R.string.chat_menu_group_coach)
            val managePersonasLabel = stringResource(R.string.personas_manage)
            val editIcon = ImageVector.vectorResource(R.drawable.edit)
            val personaIcon = ImageVector.vectorResource(R.drawable.face)
            val modelIcon = ImageVector.vectorResource(R.drawable.hub)
            val knowledgeIcon = ImageVector.vectorResource(R.drawable.lightbulb)
            // The caller's callbacks are inline lambdas, new on every ChatContent
            // recomposition: keying the remembered lists on them would rebuild them
            // per token. Stable wrappers read the latest callback at invocation, so
            // the lists (and the menu that consumes them) keep one identity.
            val latestRename by rememberUpdatedState(onRenameRequest)
            val latestOpenModels by rememberUpdatedState(onOpenModels)
            val latestOpenKnowledge by rememberUpdatedState(onOpenKnowledge)
            val latestOpenPersonas by rememberUpdatedState(onOpenPersonas)
            val latestSelectPersona by rememberUpdatedState(onSelectPersona)
            val latestActivePersonaId by rememberUpdatedState(activePersonaId)
            val stableRename: () -> Unit = remember { { latestRename() } }
            val stableOpenModels: () -> Unit = remember { { latestOpenModels() } }
            val stableOpenKnowledge: () -> Unit = remember { { latestOpenKnowledge() } }
            val stableOpenPersonas: () -> Unit = remember { { latestOpenPersonas() } }
            val stableSelectPersona: (String) -> Unit = remember { { id -> latestSelectPersona(id) } }
            val personaOptions = remember(personas) {
                personas.map { MenuOption(it.id, it.name) }.toImmutableList()
            }
            // Two plates: the chat's own actions, then the coach's identity switches.
            // Persona opens its own list as a cascading submenu anchored at the row,
            // so the choice sits where the row is instead of at the button that opened
            // the parent menu.
            val overflowGroups = remember(
                renameLabel,
                personaLabel,
                modelLabel,
                knowledgeLabel,
                chatGroupLabel,
                coachGroupLabel,
                managePersonasLabel,
                editIcon,
                personaIcon,
                modelIcon,
                knowledgeIcon,
                modelMenuEnabled,
                overflowMenu,
                personaOptions,
            ) {
                listOf(
                    MenuActionGroup(
                        label = chatGroupLabel,
                        actions = listOf(
                            MenuAction(renameLabel, leadingIcon = editIcon) { stableRename() },
                        ).toImmutableList(),
                    ),
                    MenuActionGroup(
                        label = coachGroupLabel,
                        actions = listOf(
                            MenuAction(
                                personaLabel,
                                leadingIcon = personaIcon,
                                submenu = { scope ->
                                    AppSelectionMenuContent(
                                        options = personaOptions,
                                        // The pick applies at once; the child is still
                                        // animating out, so it keeps the picture it
                                        // opened with (the check mark would otherwise
                                        // jump while the plate shrinks).
                                        selectedKey = rememberSelectionWhileOpen(
                                            scope.menuState.expanded,
                                            latestActivePersonaId,
                                        ),
                                        onSelectRequest = { id ->
                                            // The pick closes both levels: the chat is
                                            // the thing being changed, not the menu.
                                            overflowMenu.close()
                                            stableSelectPersona(id)
                                        },
                                        onDismissRequest = { scope.dismiss() },
                                        dragState = scope.menuState,
                                        vibrant = true,
                                        actions = listOf(
                                            MenuAction(
                                                managePersonasLabel,
                                                leadingIcon = personaIcon,
                                            ) {
                                                overflowMenu.close()
                                                stableOpenPersonas()
                                            },
                                        ).toImmutableList(),
                                    )
                                },
                            ),
                            MenuAction(
                                modelLabel,
                                leadingIcon = modelIcon,
                                enabled = modelMenuEnabled
                            ) { stableOpenModels() },
                            MenuAction(
                                knowledgeLabel,
                                leadingIcon = knowledgeIcon,
                            ) { stableOpenKnowledge() },
                        ).toImmutableList(),
                    ),
                ).toImmutableList()
            }
            Box {
                AppIconButton(
                    onClick = { overflowMenu.openAtLastPress() },
                    modifier = Modifier.pressPosition(overflowMenu),
                    tooltip = stringResource(R.string.cd_more),
                ) {
                    Icon(
                        ImageVector.vectorResource(
                            R.drawable.more_vert
                        ), contentDescription = stringResource(R.string.cd_more)
                    )
                }
                AppActionsMenu(
                    expanded = overflowMenu.expanded,
                    onDismissRequest = { overflowMenu.close() },
                    offset = overflowMenu.offset,
                    dragState = overflowMenu,
                    groups = overflowGroups,
                )
            }
        },
    )
}
