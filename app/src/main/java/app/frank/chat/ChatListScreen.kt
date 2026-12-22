@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.frank.chat

import android.annotation.SuppressLint
import android.content.res.Resources
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.ChatListEffect
import app.frank.chatvm.ChatListError
import app.frank.chatvm.ChatListUiState
import app.frank.chatvm.ChatListViewModel
import app.frank.nav.LocalTopLevelReselect
import app.frank.nav.tabRootContentWindowInsets
import app.frank.nav.tabRootTopBarWindowInsets
import app.frank.personas.Persona
import app.frank.personas.PersonaRepository
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppButton
import app.frank.ui.topAppBarTitleGutter
import app.frank.ui.AppFab
import app.frank.ui.AppIconButton
import app.frank.ui.AppSearchBar
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ErrorInline
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FrankTextStyles
import app.frank.settings.LocalDateFormat
import app.frank.ui.LocalWidthClass
import app.frank.ui.MenuAction
import app.frank.ui.RowMenuState
import app.frank.ui.StackedListItemPosition
import app.frank.ui.PersonaAvatar
import app.frank.ui.WidthClass
import app.frank.ui.animatedListItem
import app.frank.ui.effectsContentTransform
import app.frank.ui.EffectsCrossfade
import app.frank.ui.rememberFabExpandState
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberCanScroll
import app.frank.ui.rememberTabReselectScrollToTop
import app.frank.ui.stackedListItemPosition
import app.frank.ui.stackedListItemShapes
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.minutes

data class ChatListScreenDeps(
    val personaRepo: PersonaRepository,
    val listDeps: ChatListDeps,
) {
    companion object {
        fun fromGraph(): ChatListScreenDeps =
            ChatListScreenDeps(
                personaRepo = App.graph.personaRepo,
                listDeps = App.graph.chatListDeps,
            )
    }
}

@Composable
fun ChatListScreen(
    deps: ChatListScreenDeps = ChatListScreenDeps.fromGraph(),
    // Scoped to this NavEntry by the ViewModelStore decorator; the Navigator's
    // onChatRoutePopped cleanup is a separate side effect in AppNav, so no VM is
    // forwarded between composables.
    listVm: ChatListViewModel = viewModel {
        ChatListViewModel(
            deps = deps.listDeps,
            personaRepo = deps.personaRepo,
        )
    },
    onOpenChat: (String) -> Unit = {},
    selectedChatId: String? = null,
) {
    val state by listVm.state.collectAsStateWithLifecycle()
    val query = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val draftRequest by PendingChatDraft.request.collectAsStateWithLifecycle()
    SideEffect(draftRequest) {
        if (draftRequest > 0 && PendingChatDraft.claim()) {
            listVm.createChat(onOpenChat)
        }
    }
    val deletedMessage = stringResource(R.string.chat_deleted_snackbar)
    val undoLabel = stringResource(R.string.action_undo)
    val snackbar = rememberEffectSnackbarHost(listVm.effects, listVm) { effect ->
        when (effect) {
            is ChatListEffect.ChatDeleted -> destructiveUndo(deletedMessage, undoLabel) {
                listVm.undoDeleteChat(effect.id)
            }
        }
    }
    // The query bridge is the screen's other open-ended VM subscription.
    LaunchedEffect(listVm) {
        snapshotFlow { query.text.toString() }.collect(listVm::onQueryChange)
    }

    ChatListContent(
        state = state,
        query = query,
        snackbarHostState = snackbar.host,
        onCreateChat = { listVm.createChat(onOpenChat) },
        onOpenChat = onOpenChat,
        onRenameChat = listVm::renameChat,
        onDeleteChat = listVm::deleteChat,
        onRetry = { listVm.retry(it, onOpenChat) },
        selectedChatId = selectedChatId,
    )
}

/** Stateless chat-list renderer; all repository-backed data arrives in one state.
 *  Rename targets and text drafts survive recreation. */
@Composable
internal fun ChatListContent(
    state: ChatListUiState,
    query: TextFieldState,
    snackbarHostState: SnackbarHostState,
    onCreateChat: () -> Unit,
    onOpenChat: (String) -> Unit,
    onRenameChat: (String, String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onRetry: (ChatListError) -> Unit,
    selectedChatId: String? = null,
) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameInitial by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val topAppBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(
        state = topAppBarState,
        canScroll = rememberCanScroll(listState, topAppBarState),
    )
    val scrollToTop = rememberTabReselectScrollToTop()
    val reselects = LocalTopLevelReselect.current
    LaunchedEffect(reselects) {
        reselects.collectLatest { scrollToTop.scrollToTop(listState, scrollBehavior) }
    }
    // Resolved once for every row: per-item CompositionLocal reads re-subscribed
    // each recycled row to context/date-format lookups.
    @SuppressLint("LocalContextResourcesRead")
    val res = LocalContext.current.resources
    val dateFormat = LocalDateFormat.current
    // Resolved once for the rows: a per-row width-class read would subscribe every
    // chat row to the same local.
    val expanded = LocalWidthClass.current == WidthClass.EXPANDED

    val fab = rememberFabExpandState()
    Scaffold(
        modifier = Modifier
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .nestedScroll(fab.nestedScrollConnection),
        // Tab root: the suite is an overlay (NavSuiteOverlay); the list reserves
        // the bar's footprint through the content insets (its contentPadding
        // adds padding.calculateBottomPadding()), and the viewport never
        // changes with suite visibility.
        contentWindowInsets = tabRootContentWindowInsets(),
        topBar = {
            MediumFlexibleTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.chats_title),
                        // Same MEDIUM+ gutter alignment as the Settings root title.
                        modifier = Modifier.padding(start = topAppBarTitleGutter()),
                    )
                },
                windowInsets = tabRootTopBarWindowInsets(),
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            AppFab(
                label = stringResource(R.string.cd_new_chat),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = onCreateChat,
                state = fab,
                modifier = Modifier.testTag("chatListNewChatFab"),
            )
        },
    ) { padding ->
        val sessions = state.sessions
        val contentHits = state.contentHits
        // The empty state and the list are two states of one slot (DESIGN.md §3.5
        // "Content swap"): they crossfade on the effects token, and the slot lays
        // the incoming state out at its final size.
        EffectsCrossfade(targetState = sessions.isEmpty()) { empty ->
            if (empty) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
                ) {
                    ChatListStoreError(
                        error = state.error,
                        onRetry = onRetry,
                        modifier = Modifier.padding(
                            horizontal = Dimens.space24,
                            vertical = Dimens.space8,
                        ),
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        EmptyState(
                            size = app.frank.ui.EmptyStateSize.FULL,
                            title = stringResource(R.string.chats_empty),
                            icon = ImageVector.vectorResource(R.drawable.chat_fill),
                        )
                    }
                }
            } else {
                var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(1.minutes)
                        nowMs = System.currentTimeMillis()
                    }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(
                            start = padding.calculateStartPadding(LocalLayoutDirection.current),
                            top = padding.calculateTopPadding(),
                            end = padding.calculateEndPadding(LocalLayoutDirection.current),
                        )
                        .consumeWindowInsets(padding)
                        .imePadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        Modifier
                            .contentColumn(list = true)
                            .fillMaxSize(),
                    ) {
                        ChatListStoreError(
                            error = state.error,
                            onRetry = onRetry,
                            modifier = Modifier.padding(
                                horizontal = Dimens.space24,
                                vertical = Dimens.space8,
                            ),
                        )
                        AppSearchBar(
                            state = query,
                            hint = stringResource(R.string.chats_search_hint),
                            clearDescription = stringResource(R.string.cd_clear_search),
                            modifier = Modifier.padding(vertical = Dimens.space8),
                            testTag = "chatSearch",
                        )
                        val queryText = query.text.toString()
                        val visible = remember(sessions, queryText, contentHits) {
                            filterSessions(sessions, queryText, contentHits)
                        }
                        val noMatch = visible.isEmpty()
                        // The search's empty state and the chat list are two states of
                        // one slot (DESIGN.md §3.5 "Content swap"): they crossfade on
                        // the effects token.
                        EffectsCrossfade(
                            targetState = noMatch,
                            modifier = Modifier.weight(1f),
                        ) { isNoMatch ->
                            if (isNoMatch) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        // The list branch takes its bottom clearance in
                                        // contentPadding; this branch scrolls, so the
                                        // clearance is the box's own bottom padding —
                                        // without it the state centres behind the bar.
                                        .padding(bottom = padding.calculateBottomPadding())
                                        .verticalScroll(rememberScrollState()),
                                ) {
                                    EmptyState(
                                        size = app.frank.ui.EmptyStateSize.SECTION,
                                        title = stringResource(R.string.chats_no_matches),
                                        icon = ImageVector.vectorResource(R.drawable.search),
                                        description = stringResource(R.string.chats_no_matches_desc),
                                        action = {
                                            AppTextButton(onClick = { query.clearText() }) {
                                                Text(stringResource(R.string.action_clear_search))
                                            }
                                        },
                                    )
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .selectableGroup(),
                                    contentPadding = PaddingValues(
                                        top = Dimens.space8,
                                        bottom = Dimens.scrollFabClearance +
                                            padding.calculateBottomPadding(),
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(
                                        Dimens.stackedListGap,
                                    ),
                                ) {
                                    itemsIndexed(
                                        visible,
                                        key = { _, it -> it.id },
                                        contentType = { _, _ -> "chatrow" },
                                    ) { index, s ->
                                        val pos = stackedListItemPosition(index, visible.size)
                                        ChatRow(
                                            s,
                                            nowMs = nowMs,
                                            contentSnippet = contentHits[s.id],
                                            res = res,
                                            dateFormat = dateFormat,
                                            onClick = { onOpenChat(s.id) },
                                            onRename = {
                                                // Do not preseed the English DEFAULT_TITLE literal.
                                                renameInitial = s.title
                                                    .takeIf { it != ChatSession.DEFAULT_TITLE }
                                                    .orEmpty()
                                                renameId = s.id
                                            },
                                            onDelete = { onDeleteChat(s.id) },
                                            persona = state.personaFor(s),
                                            position = pos,
                                            routeSelected = expanded && selectedChatId == s.id,
                                            showRouteSelection = expanded,
                                            modifier = animatedListItem(),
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

    renameId?.let { id ->
        ChatRenameDialog(
            initial = renameInitial,
            onConfirm = { title ->
                onRenameChat(id, title)
                renameId = null
            },
            onDismiss = { renameId = null },
        )
    }
}

@Composable
private fun ChatListStoreError(
    error: ChatListError?,
    onRetry: (ChatListError) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (error == null) return
    ErrorInline(
        message = stringResource(R.string.status_request_failed),
        retryLabel = stringResource(R.string.action_retry),
        onRetry = { onRetry(error) },
        modifier = modifier.testTag("chatListStoreError"),
    )
}

@Composable
private fun ChatRenameDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberSaveable(initial, saver = TextFieldState.Saver) { TextFieldState(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chats_rename_title)) },
        text = {
            AppTextField(
                state = state,
                label = stringResource(R.string.chats_rename_label),
                singleLine = true,
                inputTransformation = InputTransformation.maxLengthTrim(MAX_CHAT_TITLE_CHARS),
                characterLimit = MAX_CHAT_TITLE_CHARS,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            AppButton(
                onClick = { onConfirm(state.text.toString().trim()) },
                enabled = state.text.isNotBlank(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

internal fun filterSessions(
    sessions: List<ChatSession>,
    query: String,
    contentHits: Map<String, String> = emptyMap(),
): List<ChatSession> {
    val q = query.trim()
    if (q.isEmpty()) return sessions
    return sessions.filter {
        it.title.contains(q, ignoreCase = true) || it.preview.contains(q, ignoreCase = true) ||
            contentHits.containsKey(it.id)
    }
}

@Composable
private fun ChatRow(
    s: ChatSession,
    nowMs: Long,
    contentSnippet: String?,
    res: Resources,
    dateFormat: String?,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    persona: Persona?,
    modifier: Modifier = Modifier,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    routeSelected: Boolean = false,
    showRouteSelection: Boolean = false,
) {
    val renameAction = stringResource(R.string.action_rename)
    val deleteAction = stringResource(R.string.action_delete)
    val moreAction = stringResource(R.string.cd_more)
    val title = chatDisplayTitle(s.title)

    val menuState = remember { RowMenuState() }
    // The gutter is outside the anchor: pressPosition and the popup must share the
    // inner box's origin, otherwise the menu opens shifted by the gutter.
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
    ) {
        // Non-saveable per-id state: rememberSwipeToDismissBoxState would restore a
        // dismissed row to the dismissed anchor and re-fire onDismiss after Undo.
        // The clip follows the row's own shape: a selected row morphs to the
        // selected shape, which differs from the base segment shape at the corners.
        val segmentShape = stackedListItemShapes(position).let { shapes ->
            if (routeSelected) shapes.selectedShape else shapes.shape
        }
        val threshold = SwipeToDismissBoxDefaults.positionalThreshold
        val dismissState = remember(s.id) {
            SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold)
        }
        // The delete backdrop exists only while the row is actually dragged toward
        // the end-to-start anchor. (progress is 1f at rest when settled, so it
        // cannot express "is swiping".)
        val deleteRevealed = remember(dismissState) {
            derivedStateOf {
                dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart
            }
        }
        SwipeToDismissBox(
            state = dismissState,
            modifier = Modifier
                .fillMaxWidth()
                .clip(segmentShape),
            backgroundContent = {
                // Project design decision on top of M3's SwipeToDismissBox:
                // destructive delete is revealed only on the end-to-start swipe.
                // The row's own content covers this layer at rest; only a left drag reveals it.
                if (deleteRevealed.value) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .testTag("chatSwipeDelete-${s.id}"),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.delete),
                            contentDescription = deleteAction,
                            modifier = Modifier.padding(horizontal = Dimens.space24),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            },
            enableDismissFromStartToEnd = false,
            onDismiss = { direction ->
                if (direction == SwipeToDismissBoxValue.EndToStart) onDelete()
            },
        ) {
            Box(Modifier.fillMaxWidth()) {
                // A renamed chat swaps its title on the effects token (DESIGN.md
                // §3.5 "Content swap"). The shared list item takes a plain
                // headline, so the swap is realized on the row's own content: the
                // title changes, the row keeps its place and its menu.
                val titleTransform = effectsContentTransform()
                AnimatedContent(
                    targetState = title,
                    transitionSpec = { titleTransform },
                    label = "chatRowTitle",
                ) { currentTitle ->
                    ExpressiveListItem(
                        headline = currentTitle,
                        supportingText = contentSnippet ?: s.preview.ifEmpty { null },
                        position = position,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat-row-${s.id}"),
                        // In route-selection mode the leading slot belongs to M3's
                        // display-only radio: the title needs that width, and the
                        // persona avatar returns with the mode.
                        leading = if (showRouteSelection) {
                            null
                        } else {
                            {
                                // The persona identity avatar from PersonasScreen: tinted
                                // MaterialShapes.Flower with the emoji inside, carrying the
                                // persona name as its content description. Always the selected
                                // (Flower) shape; the morph lives on the persona picker rows.
                                PersonaAvatar(
                                    size = Dimens.avatarRow,
                                    modifier = persona?.name?.takeIf { it.isNotBlank() }
                                        ?.let { name -> Modifier.semantics { contentDescription = name } }
                                        ?: Modifier,
                                ) {
                                    Text(
                                        persona?.emoji.orEmpty(),
                                        style = MaterialTheme.typography.titleMedium,
                                        // The emoji is the avatar's decoration; the name above is its label.
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                }
                            }
                        },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    formatRelativeTime(s.updatedAt, nowMs, res, dateFormat),
                                    // The row's one live number: tabular so it never jitters
                                    // while it ticks (§3.2).
                                    style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AppIconButton(onClick = { menuState.openAtLastPress() }) {
                                    Icon(
                                        ImageVector.vectorResource(R.drawable.more_vert),
                                        contentDescription = moreAction
                                    )
                                }
                            }
                        },
                        selected = routeSelected,
                        selectionRole = if (showRouteSelection) Role.RadioButton else null,
                        onClick = onClick,
                        onLongClickLabel = moreAction,
                        menuState = menuState,
                    )
                }
                AppActionsMenu(
                    expanded = menuState.expanded,
                    onDismissRequest = { menuState.close() },
                    offset = menuState.offset,
                    dragState = menuState,
                    actions = listOf(
                        MenuAction(renameAction) { onRename() },
                        MenuAction(deleteAction, destructive = true) { onDelete() },
                    ).toImmutableList(),
                )
            }
        }
    }
}
