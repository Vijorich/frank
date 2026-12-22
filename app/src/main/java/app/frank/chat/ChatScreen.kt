package app.frank.chat

import android.content.ClipData
import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.frank.R
import app.frank.chatvm.ChatRuntime
import app.frank.chatvm.ChatViewModel
import app.frank.chatvm.TurnRequest
import app.frank.chatvm.failoverChoices
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.diaryDayKey
import app.frank.chatvm.RunStatus
import app.frank.chatwidgets.WidgetNav
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.context.ContextUsage
import app.frank.context.shouldWarnContext
import app.frank.models.ModelRef
import app.frank.capture.awaitingEncode
import app.frank.capture.PhotoPicker
import app.frank.ui.CalloutInline
import app.frank.ui.ChatKeepAwake
import app.frank.ui.ScreenSnackbar
import app.frank.ui.ConfirmDialog
import app.frank.ui.cappedContentColumn
import app.frank.ui.Dimens
import app.frank.ui.VerticalDisclosure
import app.frank.ui.rememberScreenSnackbar
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Voice-error snackbar labels resolved at event time in ChatContent's onVoiceError:
 *  building this map in composition cost six string lookups plus an allocation on
 *  every streaming-token recomposition. */
private val VoiceErrorLabelRes = mapOf(
    app.frank.capture.VoiceInputError.UNAVAILABLE to R.string.voice_err_unavailable,
    app.frank.capture.VoiceInputError.NETWORK to R.string.voice_err_network,
    app.frank.capture.VoiceInputError.BUSY to R.string.voice_err_busy,
    app.frank.capture.VoiceInputError.PERMISSION to R.string.voice_err_permission,
    app.frank.capture.VoiceInputError.NO_SPEECH to R.string.voice_err_no_speech,
    app.frank.capture.VoiceInputError.FAILED to R.string.voice_err_failed,
)

/**
 * The chat screen seam: the runtime every turn resolves against plus the chat's
 * own store and VM factory. No parallel field list on purpose — the personas,
 * connections, model selection, chat settings and nutrition repo the screen reads
 * all live on [runtime], so the screen and its ViewModel cannot be wired against
 * different objects.
 */
data class ChatScreenDeps(
    val runtime: ChatRuntime,
    val store: ChatStore,
    val vmFactory: (String) -> ChatViewModel,
)

internal fun canSend(
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): Boolean = connections.any { (_, s) -> s is ConnectionStatus.Connected }

/** Whether the chat can run a turn right now, and the setup step when it cannot. */
internal enum class ChatReadiness { READY, NO_PROVIDER, NO_MODEL }

internal fun chatReadiness(
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
    currentModelRef: ModelRef?,
): ChatReadiness {
    val connected = connections.filter { (_, status) -> status is ConnectionStatus.Connected }
    if (connected.isEmpty()) return ChatReadiness.NO_PROVIDER
    val ready = when (currentModelRef) {
        is ModelRef.Cloud -> connected.any { (conn, _) -> conn.id == currentModelRef.connId }
        null -> connected.any { (conn, _) -> conn.modelId != null }
    }
    return if (ready) ChatReadiness.READY else ChatReadiness.NO_MODEL
}

internal fun retryableLastTurn(msgs: List<StoredMessage>): Boolean {
    val lastUserIdx = msgs.indexOfLast { it.role == "user" }
    if (lastUserIdx < 0) return false
    val trailing = msgs.subList(lastUserIdx + 1, msgs.size)
    return trailing.none { it.role == "assistant" && !it.isError }
}

internal fun canRetryNow(msgs: List<StoredMessage>, busy: Boolean): Boolean =
    retryableLastTurn(msgs) && !busy

internal fun cloudModelLabel(
    connId: String,
    modelId: String,
    connections: List<Pair<ProviderConnection, ConnectionStatus>>,
): String {
    val status = connections.firstOrNull { it.first.id == connId }?.second
    return (status as? ConnectionStatus.Connected)
        ?.models?.firstOrNull { it.id == modelId }?.label
        ?: modelId
}

/** Title to display for a chat: the localized "New chat" while the session still
 *  carries the hard-coded [ChatSession.DEFAULT_TITLE], the app name while the session
 *  hasn't loaded yet, else the real title. Shared with ChatListScreen so both surfaces
 *  agree instead of one leaking the raw default. */
@Composable
internal fun chatDisplayTitle(title: String?): String = when {
    title == null -> stringResource(R.string.app_name)
    title == ChatSession.DEFAULT_TITLE -> stringResource(R.string.chats_new)
    else -> title
}

/**
 * Wiring shell: creates/holds the VM, collects its flows into [ChatUiState] and hosts
 * the error snackbar. All rendering lives in the stateless [ChatContent].
 */
@Composable
fun ChatScreen(
    chatId: String,
    deps: ChatScreenDeps,
    vm: ChatViewModel? = null,
    onBack: () -> Unit = {},
    /** True while this chat's route is still on a back stack. Guards the
     *  deleted-session auto-back below: popping an empty chat deletes its session
     *  while this pane is still composed through the exit transition, and without
     *  the guard that delete would read as "deleted elsewhere" and pop a second
     *  time — past the chat list onto the start tab. */
    routeOnStack: () -> Boolean = { true },
    onUserMessage: (String) -> Unit = {},
    onOpenProviders: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    onOpenPersonas: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onOpenMemory: () -> Unit = {},
    onOpenDiary: (String?) -> Unit = {},
    onOpenAnalytics: () -> Unit = {},
    onOpenShoppingList: () -> Unit = {},
    onOpenMeasurements: () -> Unit = {},
) {
    val snackbar = rememberScreenSnackbar()
    val vmUsed: ChatViewModel = vm ?: viewModel(
        key = chatId,
        factory = viewModelFactory { initializer { deps.vmFactory(chatId) } },
    )
    // The session is OBSERVED, not read once: with the list-detail layout the chat
    // can be deleted from the list pane while this pane stays composed, and a
    // captured session would keep rendering the deleted chat while the store
    // silently refuses every new message.
    val store = deps.store
    val sessionFlow = remember(store) { store.sessions }
    val sessions by sessionFlow.collectAsStateWithLifecycle()
    val chatState = remember(chatId, sessions) { sessions.firstOrNull { it.id == chatId } }
    DisposableEffect(chatId) {
        ChatKeepAwake.chatVisible.value = true
        onDispose { ChatKeepAwake.chatVisible.value = false }
    }
    SideEffect(chatId, store, chatState) {
        if (chatState == null && routeOnStack()) onBack()
    }
    // The ONE assembled UiState: the VM owns the combine; the shell
    // collects a single flow. The transient error slot stays event-scoped below.
    val state by vmUsed.uiState.collectAsStateWithLifecycle()
    val vmError by vmUsed.error.collectAsStateWithLifecycle()
    val customSuggestions by remember(deps.runtime.chatSettings) {
        deps.runtime.chatSettings.customSuggestions
    }.collectAsStateWithLifecycle()
    // Suggestions are view-derived presentation state, not chat domain state: the
    // VM owns turns only, so these read-model flows stay lifecycle-scoped here
    // instead of being mirrored into the streaming VM.
    val nutritionRepo = deps.runtime.nutritionRepo
    val meals by nutritionRepo.meals.collectAsStateWithLifecycle()
    val weights by nutritionRepo.weight.collectAsStateWithLifecycle()
    val nutritionSettings by nutritionRepo.settings.collectAsStateWithLifecycle()
    val suggestions = remember(customSuggestions, meals, weights, nutritionSettings, nutritionRepo) {
        val zone = nutritionRepo.zone()
        val today = java.time.LocalDate.now(zone).toString()
        val weekStart = java.time.LocalDate.now(zone).minusDays(6).toString()
        chatSuggestionSpecs(
            custom = customSuggestions,
            hour = java.time.LocalTime.now(zone).hour,
            hasMealsToday = meals.any { it.diaryDayKey(zone) == today },
            hasWeightThisWeek = weights.any {
                (dayKeyOrNull(it.loggedAtIso, zone) ?: "") >= weekStart
            },
        )
    }

    val waitReplyLabel = stringResource(R.string.snack_wait_reply)
    val retryLabel = stringResource(R.string.action_retry)

    // Keyed on the error rather than collected: a newer error must cancel the prompt
    // and its pending clearError, not queue behind it.
    LaunchedEffect(vmError) {
        val msg = vmError ?: return@LaunchedEffect
        val r = snackbar.prompt(
            message = msg,
            actionLabel = if (canRetryNow(state.messages, vmUsed.busy)) retryLabel else null,
            duration = SnackbarDuration.Long,
        )
        if (r == SnackbarResult.ActionPerformed) {
            if (!vmUsed.retryLastTurn()) snackbar.prompt(waitReplyLabel)
        }
        vmUsed.clearError()
    }

    val actions = ChatActions(
        onBack = onBack,
        onSent = { onUserMessage(chatId) },
        onOpenModels = onOpenModels,
        onOpenPersonas = onOpenPersonas,
        onOpenProfile = onOpenProfile,
        onOpenGoals = onOpenGoals,
        onOpenMemory = onOpenMemory,
        onSend = { text, images -> vmUsed.send(text, images) },
        onCancel = { vmUsed.cancel() },
        onEditSave = { id, newText, regenerate -> vmUsed.editUserMessage(id, newText, regenerate) },
        deleteUserMessage = { id -> vmUsed.deleteUserMessage(id) },
        restoreUserMessage = { removal -> vmUsed.restoreUserMessage(removal) },
        onRetryLast = { vmUsed.retryLastTurn() },
        onRetryFailed = { id -> vmUsed.retryFailedAssistant(id) },
        onContinue = { vmUsed.continueGeneration() },
        onRename = { trimmed -> vmUsed.rename(trimmed) },
        onSetPersona = { id -> vmUsed.setPersona(id) },
        onOpenProviders = onOpenProviders,
        onContinueOnProvider = { connId, modelId -> vmUsed.continueOn(connId, modelId) },
    )

    ChatContent(
        state = state,
        attachmentScope = vmUsed.attachmentScope,
        snackbar = snackbar,
        // Keyed on the chat's persona: the context-usage sheet must re-resolve when the
        // persona changes, or it accounts the previous persona's prompt.
        knowledgeDeps = remember(chatState?.personaId) {
            ContextInfoSheetDeps.fromGraph(chatPersonaId = chatState?.personaId)
        },
        waitReplyLabel = waitReplyLabel,
        suggestions = suggestions,
        // Remembered on the nav callbacks: a bare constructor call would rebuild the
        // nav on every recomposition (every streaming token) and defeat skipping in
        // every widget slot downstream.
        widgetNav = remember(
            onOpenDiary,
            onOpenAnalytics,
            onOpenShoppingList,
            onOpenMeasurements,
        ) {
            WidgetNav(
                openDiary = onOpenDiary,
                openAnalytics = onOpenAnalytics,
                openShoppingList = onOpenShoppingList,
                openMeasurements = onOpenMeasurements,
            )
        },
        actions = actions,
    )
}

/**
 * Stateless chat renderer: everything comes from [state] and [actions]; only
 * view-local UI state (open dialogs, pending photo attachments) is remembered here.
 */
@Composable
internal fun ChatContent(
    state: ChatUiState,
    attachmentScope: CoroutineScope,
    snackbar: ScreenSnackbar,
    knowledgeDeps: ContextInfoSheetDeps,
    waitReplyLabel: String,
    actions: ChatActions,
    suggestions: List<ChatSuggestion> = DEFAULT_SUGGESTIONS,
    widgetNav: WidgetNav = WidgetNav.NoOp,
) {
    val ctx = LocalContext.current
    val snackCopied = stringResource(R.string.snack_copied)
    val snackWaitReply = stringResource(R.string.snack_wait_reply)
    val messageDeleted = stringResource(R.string.chat_message_deleted_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val photoEncodeFailedMsg = stringResource(R.string.photo_encode_failed)
    val cameraUnavailableMsg = stringResource(R.string.chat_camera_unavailable)
    val attachmentLimitMsg = stringResource(R.string.chat_attachments_limit, MAX_PHOTOS)
    val clipLabel = stringResource(R.string.app_name)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current

    val vmMessages = state.messages
    val isRunning = state.runStatus.running
    val vmIsRunning = state.vmIsRunning
    val connections = state.connections
    val chat = state.chat

    // One-tap failover target for the turn-error row: a Connected provider other
    // than the selected one. The action is always an explicit user tap.
    val continueOn = failoverChoices(state.currentModelRef, connections).firstOrNull()
        ?.let { choice ->
            LabeledAction(stringResource(R.string.chat_continue_on, choice.providerName)) {
                actions.onContinueOnProvider(choice.connId, choice.modelId)
            }
        }

    val attachments = rememberChatAttachments(attachmentScope, snackbar)
    val photos = attachments.photos
    val expandedWidgets = remember { mutableStateOf(setOf<String>()) }

    var renameOpen by rememberSaveable { mutableStateOf(false) }
    var contextInfoOpen by remember { mutableStateOf(false) }
    var knowledgeOpen by remember { mutableStateOf(false) }
    val autoConnect = autoConnectBusy(connections) && !isRunning
    var hintDismissed by remember { mutableStateOf(false) }
    SideEffect(autoConnect) { if (!autoConnect) hintDismissed = false }
    var waitReplyHintShown by remember { mutableStateOf(false) }
    SideEffect(vmIsRunning) { if (!vmIsRunning) waitReplyHintShown = false }
    var actionTarget by remember { mutableStateOf<StoredMessage?>(null) }
    // Saveable id, resolved against the live transcript: losing edit mode to an activity
    // recreation would silently turn the edited text into a fresh send draft.
    var editingMessageId by rememberSaveable { mutableStateOf<String?>(null) }
    var retryTarget by remember { mutableStateOf<StoredMessage?>(null) }
    var quoteToInsert by remember { mutableStateOf<String?>(null) }


    val readiness = chatReadiness(connections, state.currentModelRef)
    val canChat = readiness == ChatReadiness.READY
    // An existing transcript stays readable while the chat cannot run a turn: only
    // an empty chat (once its transcript has loaded, so startup never flashes the
    // setup state before the stored messages arrive) swaps the whole body for the
    // setup state; a chat with messages keeps them (with error retry/failover) and
    // loses only the composer.
    val showSetupState = !canChat && state.loaded && vmMessages.isEmpty()
    fun resendLast() {
        if (!actions.onRetryLast()) {
            snackbar.show(waitReplyLabel)
        }
    }

    // Tapping a suggestion prefills the composer; it never sends on its own.
    var suggestionToInsert by remember { mutableStateOf<String?>(null) }
    val draftRequest by PendingChatDraft.request.collectAsStateWithLifecycle()
    SideEffect(draftRequest, chat?.id, vmMessages.size) {
        if (draftRequest > 0 && vmMessages.isEmpty()) {
            PendingChatDraft.consume()?.let { draft ->
                // The carried draft shares the suggestion channel, so it replaces
                // any unsent text in this empty chat instead of concatenating.
                suggestionToInsert = draft.text
                // A photo carried over from the diary's "estimate by photo" flow:
                // attach it like a camera shot, and delete the temp file once the
                // encode finishes — nobody else owns it anymore.
                draft.photo?.let { photo ->
                    attachments.ingestUri(photo.uri.toUri()) { java.io.File(photo.tempPath).delete() }
                }
            }
        }
    }

    val emptyChatActive = state.loaded && vmMessages.isEmpty() && !isRunning
    // The heuristic model-vision check behind the attach warning: a text-only family
    // + pending photos promises a failed turn, so warn before sending. The provider's
    // own error stays the truth; the warning only names the suspicion.
    val effectiveModelId: String? = when (val ref = state.currentModelRef) {
        is ModelRef.Cloud -> ref.modelId
        null -> connections.firstOrNull { (c, s) -> s is ConnectionStatus.Connected && c.modelId != null }
            ?.let { (c, _) -> c.modelId }
    }
    val photoOnTextOnlyModel = photos.isNotEmpty() && photos.awaitingEncode.not() &&
        effectiveModelId != null &&
        app.frank.llm.ModelCapabilities.likelyTextOnly(effectiveModelId)
    val currentModelName: String = when (val ref = state.currentModelRef) {
        is ModelRef.Cloud -> cloudModelLabel(ref.connId, ref.modelId, connections)
        null -> connections.firstOrNull { (c, s) -> s is ConnectionStatus.Connected && c.modelId != null }
            ?.let { (c, _) -> cloudModelLabel(c.id, c.modelId!!, connections) }
            ?: stringResource(R.string.app_name)
    }
    var contextUsage by remember { mutableStateOf<ContextUsage?>(null) }
    // Keyed on the transcript revision (+the model ref, +the running flip, +the
    // knowledge deps so a persona switch re-resolves the persona prompt), not
    // content: content keys would restart the computation on every streaming
    // token flush. The revision and the transcript it reports travel in ONE
    // UiState value — TurnPersist.mutate publishes them as a single atomic
    // snapshot the combine consumes as one flow — so a restart here always
    // reads the settled transcript: an in-place edit, an undo restore or the
    // final streamed answer is visible the moment its revision arrives, with
    // no settle delay guessing how long a store write takes.
    // Token-flush bumps mid-turn restart this effect into the running guard
    // below and cost nothing; the isRunning flip at turn settle is what
    // recomputes the delivered answer.
    LaunchedEffect(
        state.transcriptRevision,
        state.currentModelRef,
        vmIsRunning,
        knowledgeDeps
    ) {
        if (vmIsRunning) return@LaunchedEffect
        val msgs = vmMessages
        contextUsage = withContext(Dispatchers.Default) {
            runCatching {
                TurnRequest.usage(knowledgeDeps.runtime, knowledgeDeps.chatPersonaId, msgs)
            }.getOrNull()
        }
    }
    val liveWidgets = remember(vmMessages, expandedWidgets.value) {
        liveWidgetIds(
            vmMessages,
            expandedWidgets.value
        )
    }
    val lastErrorId =
        remember(vmMessages) { vmMessages.lastOrNull { it.isError && it.role == "assistant" }?.id }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    // Converted once per personas change: the topBar lambda re-runs on every
    // streaming-token recomposition, and a fresh list would defeat ChatTopBar's skip.
    val personasList = remember(state.personas) { state.personas.toImmutableList() }
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            snackbarHost = { SnackbarHost(snackbar.host) },
            topBar = {
                ChatTopBar(
                    chatTitle = chatDisplayTitle(chat?.title),
                    currentModelName = currentModelName,
                    scrollBehavior = scrollBehavior,
                    onBack = actions.onBack,
                    onRenameRequest = { renameOpen = true },
                    // A connected provider without a selected model is recoverable on
                    // the Models screen; requiring a model here hid the only fix.
                    modelMenuEnabled = canSend(connections),
                    onOpenModels = actions.onOpenModels,
                    onOpenPersonas = actions.onOpenPersonas,
                    onOpenKnowledge = { knowledgeOpen = true },
                    personas = personasList,
                    activePersonaId = state.activePersonaId,
                    onSelectPersona = actions.onSetPersona,
                )
            },
            bottomBar = {
                // No provider / no model: the setup state owns the screen, so there is
                // no composer, hint or warning worth showing until a turn can run.
                if (canChat) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // The composer's conditional callouts are disclosures (DESIGN.md
                        // §3.5): they unfold from the top and shrink away instead of
                        // popping the composer (and the transcript above it) up and down.
                        VerticalDisclosure(visible = photoOnTextOnlyModel) {
                            // Tertiary: attention without failure — the send may still work
                            // (the heuristic is wrong) but the user deserves the heads-up.
                            CalloutInline(
                                message = stringResource(R.string.chat_photo_text_only_model),
                                container = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier
                                    .cappedContentColumn(list = true)
                                    .testTag("chatPhotoTextOnlyWarning")
                                    .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
                            )
                        }
                        // The context banner is a disclosure (DESIGN.md §3.5 "Disclosures"):
                        // it unfolds from the top when the warning appears and shrinks
                        // away when it does not, so the composer and the transcript
                        // below it do not jump.
                        // Retain the last warning while the banner shrinks away: the exit content is
                        // recomposed with the current usage, and a null or non-warning banner would collapse
                        // an empty strip instead of fading the real one out.
                        val bannerUsage = remember { mutableStateOf(contextUsage) }
                        // Write-before-read: the inequality guard read bannerUsage first
                        // and re-invalidated this scope; equal writes are no-ops under
                        // the default structural-equality policy anyway.
                        val currentUsage = contextUsage
                        if (currentUsage != null && shouldWarnContext(currentUsage)) {
                            bannerUsage.value = currentUsage
                        }
                        val bannerVisible = currentUsage != null && shouldWarnContext(currentUsage)
                        // Exit visuals are inert: the warning is already gone, so a tap on
                        // the retained action during the ~300 ms shrink must not open the
                        // context sheet from a banner that is animating away. The action
                        // stays composed so the fade does not lose a row mid-exit.
                        val retainedBannerExiting = !bannerVisible
                        VerticalDisclosure(visible = bannerVisible) {
                            bannerUsage.value?.let { usage ->
                                ContextWarningBanner(
                                    usage = usage,
                                    onAction = {
                                        if (!retainedBannerExiting) contextInfoOpen = true
                                    },
                                    modifier = Modifier
                                        .cappedContentColumn(list = true)
                                        .padding(horizontal = Dimens.space16, vertical = Dimens.space8),
                                )
                            }
                        }
                        ChatInputArea(
                            photos = photos,
                            autoConnect = autoConnect,
                            hintDismissed = hintDismissed,
                            onHintDismiss = { hintDismissed = true },
                            onSendMessage = { payload, dataUrls ->
                                actions.onSend(payload, dataUrls)
                            },
                            onSent = actions.onSent,
                            onAttachGallery = { attachments.pickGallery.launch(PhotoPicker.pickMultiVisual()) },
                            onAttachCamera = {
                                val (uri, file) = PhotoPicker.cameraUriProvider(ctx)
                                attachments.cameraTargetUri.value = uri.toString()
                                // A device without a camera app (or with it disabled) throws
                                // from launch: without this guard the flow dies with an
                                // uncaught ActivityNotFoundException.
                                if (runCatching { attachments.takePicture.launch(uri) }.isSuccess) {
                                    attachments.cameraTempPath.value = file.absolutePath
                                } else {
                                    attachments.cameraTargetUri.value = null
                                    file.delete()
                                    snackbar.show(cameraUnavailableMsg)
                                }
                            },
                            onRemovePhoto = { photos.removeAt(it) },
                            isRunning = vmIsRunning,
                            onCancel = actions.onCancel,
                            quoteToInsert = quoteToInsert,
                            onQuoteInserted = { quoteToInsert = null },
                            suggestionToInsert = suggestionToInsert,
                            onSuggestionInserted = { suggestionToInsert = null },
                            onVoiceError = { error ->
                                // Event callback, not composition: the string is resolved
                                // once for an immediate snackbar, so the configuration
                                // staleness the lint rule guards against cannot apply.
                                @SuppressLint("LocalContextGetResourceValueCall")
                                fun message() =
                                    ctx.getString(VoiceErrorLabelRes[error] ?: R.string.voice_err_failed)
                                snackbar.show(message())
                            },
                        )
                    }
                } else if (!showSetupState) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ChatReadinessBanner(
                            readiness = readiness,
                            onOpenProviders = actions.onOpenProviders,
                            onOpenModels = actions.onOpenModels,
                        )
                    }
                }
            },
        ) { padding ->
            if (!showSetupState) {
                ChatMessagesList(
                    loaded = state.loaded,
                    chat = chat,
                    msgs = vmMessages,
                    emptyChatActive = emptyChatActive,
                    padding = padding,
                    liveWidgets = liveWidgets,
                    onWidgetExpand = { id -> expandedWidgets.value += id },
                    streamingId = state.streamingId,
                    lastErrorId = lastErrorId,
                    runStatus = state.runStatus,
                    vmIsRunning = vmIsRunning,
                    snackbar = snackbar,
                    clipboard = clipboard,
                    clipLabel = clipLabel,
                    snackCopied = snackCopied,
                    snackWaitReply = snackWaitReply,
                    waitReplyHintShown = waitReplyHintShown,
                    onWaitReplyHintShown = { waitReplyHintShown = true },
                    onSuggestion = { suggestionToInsert = it },
                    onPickPhoto = { attachments.pickGallery.launch(PhotoPicker.pickMultiVisual()) },
                    suggestions = suggestions,
                    editingMessageId = editingMessageId,
                    onEditSave = { id, newText, regenerate ->
                        actions.onEditSave(id, newText, regenerate)
                        editingMessageId = null
                    },
                    onEditCancel = { editingMessageId = null },
                    resendLast = { resendLast() },
                    onRetryOlder = { retryTarget = it },
                    continueOn = continueOn,
                    onQuote = { quoteToInsert = it },
                    onUserMessageActions = { actionTarget = it },
                    widgetNav = widgetNav,
                    canContinue = state.canContinue,
                    onContinueTurn = actions.onContinue,
                )
            } else {
                ChatSetupState(
                    readiness = readiness,
                    onOpenProviders = actions.onOpenProviders,
                    onOpenModels = actions.onOpenModels,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding),
                )
            }
        }
    }

    actionTarget?.let { target ->
        MessageActionSheet(
            onEdit = {
                actionTarget = null
                editingMessageId = target.id
            },
            onDelete = {
                actionTarget = null
                // Undo-first (§5.7): deleting one turn is reversible, so it executes
                // immediately and the snackbar splices it back; whole-chat delete is
                // the pattern this now matches.
                scope.launch {
                    val removal = actions.deleteUserMessage(target.id)
                    if (removal != null) {
                        snackbar.destructiveUndo(messageDeleted, undoLabel) {
                            actions.restoreUserMessage(removal)
                        }
                    }
                }
            },
            onCopy = {
                actionTarget = null
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(clipLabel, target.text)))
                    snackbar.show(snackCopied)
                }
            },
            onDismiss = { actionTarget = null },
        )
    }

    retryTarget?.let { target ->
        // Retry-last stays inline (nothing after it is lost); retry-older destroys
        // every message after the failed turn — hard delete plus photo wipe — so it
        // must be confirmed first.
        ConfirmDialog(
            title = stringResource(R.string.chat_retry_title),
            text = stringResource(R.string.chat_retry_older_text),
            onConfirm = {
                // Clear before the snackbar below can outrun us: a lingering target
                // would make a second Retry tap a silent no-op.
                retryTarget = null
                if (!actions.onRetryFailed(target.id)) {
                    snackbar.show(waitReplyLabel)
                }
            },
            onDismiss = { retryTarget = null },
            confirmLabel = stringResource(R.string.action_retry),
            confirmTag = "retryOlderConfirm",
        )
    }

    if (renameOpen) {
        RenameChatDialog(
            // The raw stored value is prefilled only when it is a real title: an
            // untitled chat leaves the field blank (the placeholder shows) instead
            // of seeding the hard-coded English DEFAULT_TITLE that a save would
            // bake in as a literal.
            initialTitle = chat?.title?.takeIf { it != ChatSession.DEFAULT_TITLE } ?: "",
            onSave = { trimmed ->
                actions.onRename(trimmed)
            },
            onDismiss = { renameOpen = false },
        )
    }

    if (contextInfoOpen) {
        ContextInfoSheet(
            messages = vmMessages,
            revision = state.transcriptRevision,
            streaming = vmIsRunning,
            sessionSummary = chat?.summary?.takeIf { it.isNotBlank() },
            onDismiss = { contextInfoOpen = false },
            deps = knowledgeDeps,
        )
    }

    if (knowledgeOpen) {
        CoachKnowledgeSheet(
            onDismiss = { knowledgeOpen = false },
            deps = knowledgeDeps,
            onOpenProfile = {
                knowledgeOpen = false
                actions.onOpenProfile()
            },
            onOpenGoals = {
                knowledgeOpen = false
                actions.onOpenGoals()
            },
            onOpenMemory = {
                knowledgeOpen = false
                actions.onOpenMemory()
            },
            onOpenContextInfo = {
                knowledgeOpen = false
                contextInfoOpen = true
            },
        )
    }
}
