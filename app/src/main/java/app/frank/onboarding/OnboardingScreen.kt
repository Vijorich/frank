package app.frank.onboarding

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.frank.App
import app.frank.R
import app.frank.connections.ConnectionRegistry
import app.frank.connections.chipLabel
import app.frank.goals.GoalForm
import app.frank.health.HealthProfileRepository
import app.frank.models.ModelSelection
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.WeightStats
import app.frank.nutrition.maxByLoggedAt
import app.frank.providers.AddProviderEffect
import app.frank.providers.AddProviderViewModel
import app.frank.providers.ProvidersScreenDeps
import app.frank.settings.UiPrefs
import app.frank.ui.AppButton
import app.frank.ui.AppButtonSize
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens
import app.frank.ui.ErrorInline
import app.frank.ui.animateDeterminateProgress
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.stepContentTransform
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class OnboardingScreenDeps(
    val registry: ConnectionRegistry,
    val modelSelection: ModelSelection,
    val healthProfileRepo: HealthProfileRepository,
    val nutritionRepo: NutritionRepository,
    val uiPrefs: UiPrefs,
    val exit: (android.content.Context) -> Unit,
) {
    companion object {
        fun fromGraph() = OnboardingScreenDeps(
            registry = App.graph.registry,
            modelSelection = App.graph.modelSelection,
            healthProfileRepo = App.graph.healthProfileRepo,
            nutritionRepo = App.graph.nutritionRepo,
            uiPrefs = App.graph.uiPrefs,
            exit = { ctx -> OnboardingPrefs.setDone(ctx) },
        )
    }
}

/**
 * Saves the goals-step draft across rotation/process death. [GoalForm] itself is
 * a Compose snapshot-state form, so the saver persists its [GoalForm.snapshot]
 * and reconstructs the form from the repositories on restore.
 */
private class GoalFormSaver(
    private val repo: NutritionRepository,
    private val profileRepo: HealthProfileRepository,
    private val today: () -> LocalDate,
    private val singleEntryDraft: Boolean = false,
) : Saver<GoalForm, List<String?>> {
    override fun SaverScope.save(value: GoalForm): List<String?> = value.snapshot()

    override fun restore(value: List<String?>): GoalForm? =
        GoalForm(repo, profileRepo, singleEntryDraft, today).apply { restoreSignature(value) }
}

/**
 * Onboarding wizard. Deliberate deviation from the project's ViewModel/MVI
 * convention: the screen is a linear form with no domain state of
 * its own — the page counter and staged drafts are pure navigation/editor state
 * that [rememberSaveable] restores after process death, and every committed
 * write goes straight to the stores ([GoalForm], [HealthProfileRepository],
 * [ConnectionRegistry], [UiPrefs]). The provider step reuses the settings flow's
 * [AddProviderViewModel] (injected as [providerVm] so tests can supply their own).
 */
@Composable
fun OnboardingScreen(
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    deps: OnboardingScreenDeps = OnboardingScreenDeps.fromGraph(),
    providerVm: AddProviderViewModel = viewModel {
        AddProviderViewModel(ProvidersScreenDeps.fromGraph())
    },
) {
    val pages = remember { onboardingPages() }
    var page by rememberSaveable { mutableStateOf(pages.first()) }
    val currentPage = if (page in pages) page else pages.first()
    val firstPage = onboardingIsFirstPage(currentPage, pages)

    val ctx = LocalContext.current
    val registryState by deps.registry.state.collectAsStateWithLifecycle()
    val connections = registryState.connections
    val profile by deps.healthProfileRepo.profile.collectAsStateWithLifecycle()
    val weights by deps.nutritionRepo.weight.collectAsStateWithLifecycle()
    val providerState by providerVm.state.collectAsStateWithLifecycle()
    val aiFeaturesEnabled by deps.uiPrefs.aiFeaturesEnabled.collectAsStateWithLifecycle()
    val connectFailedMsg = stringResource(R.string.prov_connect_failed)
    val avatarFailedMsg = stringResource(R.string.profile_avatar_failed)
    val snackbar = rememberEffectSnackbarHost(providerVm.effects, providerVm) { effect ->
        when (effect) {
            is AddProviderEffect.ShowStatus -> show(effect.status.chipLabel(ctx), replace = true)
            AddProviderEffect.ConnectFailed -> show(connectFailedMsg, replace = true)
            // No screen to navigate back to: a committed connection just swaps the
            // provider step's picker data source.
            AddProviderEffect.Done -> Unit
        }
    }

    // The wizard's domain writes are immediate, but the goals step is a draft:
    // without a saver a rotation silently reset unsaved edits to the stored goals
    // while the page counter survived.
    val goalsFormSaver = remember(deps.nutritionRepo, deps.healthProfileRepo) {
        GoalFormSaver(
            repo = deps.nutritionRepo,
            profileRepo = deps.healthProfileRepo,
            today = { LocalDate.now(deps.nutritionRepo.zone()) },
            singleEntryDraft = true,
        )
    }
    val goalsForm = rememberSaveable(
        deps.nutritionRepo,
        deps.healthProfileRepo,
        saver = goalsFormSaver,
    ) {
        GoalForm(
            deps.nutritionRepo,
            deps.healthProfileRepo,
            singleEntryDraft = true,
            today = { LocalDate.now(deps.nutritionRepo.zone()) },
        )
    }
    var goalsValid by remember { mutableStateOf(false) }
    val providerGate = providerStepNextEnabled(aiFeaturesEnabled, connections)
    var completing by remember { mutableStateOf(false) }
    var completionWriteFailed by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun advance() {
        onboardingNextPage(currentPage, pages)?.let { target -> page = target }
    }

    fun finish() {
        if (completing) return
        completing = true
        completionWriteFailed = false
        scope.launch {
            val persisted = try {
                // Goals/profile were saved only if their page's Next ran; flushing here
                // never writes an uncommitted draft (e.g. skipped goals). DataStore
                // preferences (appearance, AI choice) are fire-and-forget: surface a
                // failed write and arm their replay here instead of reporting a clean
                // finish while disk diverged.
                val formOk = goalsForm.flushAndCheckWrites()
                val dataStoreFailed = deps.uiPrefs.lastWriteFailed.value
                if (deps.uiPrefs.lastWriteFailed.value) deps.uiPrefs.retryPersist()
                formOk && !dataStoreFailed
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                false
            }
            completing = false
            if (persisted) {
                deps.exit(ctx)
                onDone()
            } else {
                completionWriteFailed = true
            }
        }
    }

    fun onPrimaryNext() {
        when (currentPage) {
            OnboardingPage.YOU -> {
                if (youStepNextEnabled(profile)) advance()
            }

            OnboardingPage.BODY -> {
                if (bodyStepNextEnabled(profile, weights.isNotEmpty())) advance()
            }

            OnboardingPage.GOALS -> {
                if (goalsForm.readyToCommit()) goalsForm.save()
                advance()
            }

            OnboardingPage.PROVIDER -> {
                if (providerGate) advance()
            }

            OnboardingPage.WELCOME -> finish()

            else -> advance()
        }
    }

    fun goBack() {
        // The model picker is a state of the provider step, not its own page:
        // back first folds it back into the connect form.
        if (currentPage == OnboardingPage.PROVIDER && aiFeaturesEnabled && providerState.pickingModel) {
            providerVm.dismissPicker()
            return
        }
        // Back cancels uncommitted page drafts (goals stay in rememberSaveable but are
        // never saved); immediate field/prefs writes remain as the user made them.
        onboardingPreviousPage(currentPage, pages)?.let { target -> page = target }
    }

    // First entry into the goals page seeds the direction from the weight the
    // user just entered: WHO category of their BMI (underweight gains, normal
    // maintains, overweight/obesity loses). Everything stays editable — this
    // only replaces the blank "Not set" — and the saveable flag keeps an
    // explicitly cleared goal from being re-seeded on re-entry.
    var bmiDirectionApplied by rememberSaveable { mutableStateOf(false) }
    SideEffect(currentPage) {
        if (currentPage != OnboardingPage.GOALS || bmiDirectionApplied) return@SideEffect
        bmiDirectionApplied = true
        if (profile.goalDirection != null) return@SideEffect
        val heightCm = profile.heightCm ?: return@SideEffect
        val latestWeightG = weights.maxByLoggedAt { it.loggedAtIso }?.weightG
            ?: return@SideEffect
        val bmi = WeightStats.bmi(latestWeightG, heightCm.toDouble()) ?: return@SideEffect
        val category = WeightStats.bmiCategory(bmi) ?: return@SideEffect
        goalsForm.selectDirection(goalDirectionForBmiCategory(category))
    }

    val locked = completing
    val canStepBack = onboardingPreviousPage(currentPage, pages) != null ||
        (currentPage == OnboardingPage.PROVIDER && aiFeaturesEnabled && providerState.pickingModel)

    // Gated like the footer's Back affordance — one shared value keeps the two
    // structurally in sync. The gesture handler also swallows Back while a local
    // async step (permission request, completion flush) is busy.
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = canStepBack,
        onBackCompleted = { if (!locked) goBack() },
    )
    // The wizard's root sits on the start tab's stack, so NavDisplay's own back
    // handler is enabled under this screen and would run a predictive pop that
    // previews the Health hub the user never reaches from here. This second
    // handler (composed later, so it wins whenever its gate is the live one)
    // takes the first page's gesture instead: no preview (NavigationEventInfo.None).
    // First-run committing finishes the activity (onboarding stays incomplete).
    val activity = LocalActivity.current
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = !canStepBack,
        onBackCompleted = {
            if (!locked) activity?.finish()
        },
    )

    val stepScroll = rememberScrollState()
    LaunchedEffect(currentPage) { stepScroll.scrollTo(0) }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar.host) },
        topBar = {
            StepProgress(
                progress = onboardingProgressFraction(currentPage, pages),
                stateDescription = stringResource(
                    R.string.onb_step_state,
                    onboardingStepOrdinal(currentPage, pages),
                    pages.size,
                ),
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(stepScroll),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier
                        .widthIn(max = Dimens.formContentMaxWidth)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(Dimens.space32))
                    val forwardStep = stepContentTransform(forward = true)
                    val backwardStep = stepContentTransform(forward = false)
                    AnimatedContent(
                        targetState = currentPage,
                        transitionSpec = {
                            if (
                                onboardingStepOrdinal(targetState, pages) >=
                                onboardingStepOrdinal(initialState, pages)
                            ) {
                                forwardStep
                            } else {
                                backwardStep
                            }
                        },
                        label = "onboardingStep",
                    ) { key ->
                        when (key) {
                            OnboardingPage.YOU -> YouStep(
                                profileRepo = deps.healthProfileRepo,
                                nutritionRepo = deps.nutritionRepo,
                                uiPrefs = deps.uiPrefs,
                                onAvatarFailed = { snackbar.show(avatarFailedMsg, replace = true) },
                            )

                            OnboardingPage.BODY -> BodyStep(
                                profileRepo = deps.healthProfileRepo,
                                nutritionRepo = deps.nutritionRepo,
                            )

                            OnboardingPage.FOOD -> FoodStep(
                                profileRepo = deps.healthProfileRepo,
                            )

                            OnboardingPage.GOALS -> NutritionGoalsStep(
                                form = goalsForm,
                                onValidChange = { goalsValid = it },
                            )

                            OnboardingPage.PROVIDER -> ProviderStep(
                                state = providerState,
                                connections = connections,
                                registryLoading = registryState.loading,
                                aiEnabled = aiFeaturesEnabled,
                                onAiEnabledChange = { deps.uiPrefs.setAiFeaturesEnabled(it) },
                                onConnect = providerVm::connect,
                                onChoiceChange = providerVm::setChoice,
                                onNameChange = providerVm::setName,
                                onBaseUrlChange = providerVm::setBaseUrl,
                                onApiKeyChange = providerVm::setApiKey,
                                onPickAndCommit = { model, _ ->
                                    providerVm.pickModel(model)
                                    providerVm.confirmModel()
                                },
                                onToggleFavorite = providerVm::toggleFavorite,
                                onReselectModel = providerVm::reselectModel,
                                onToggleCommittedFavorite = providerVm::toggleCommittedFavorite,
                            )

                            OnboardingPage.APPEARANCE -> AppearanceStep(uiPrefs = deps.uiPrefs)

                            OnboardingPage.WELCOME -> WelcomeStep()
                        }
                    }
                    Spacer(Modifier.height(Dimens.space32))
                }
            }
            Column(
                Modifier
                    .widthIn(max = Dimens.formContentMaxWidth)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (currentPage == OnboardingPage.WELCOME && completionWriteFailed) {
                    ErrorInline(
                        message = stringResource(R.string.write_failed_text),
                        retryLabel = stringResource(R.string.action_retry),
                        onRetry = { finish() },
                        modifier = Modifier
                            .padding(horizontal = Dimens.space16, vertical = Dimens.space8)
                            .testTag("onboarding-write-failed"),
                    )
                }
                val isWelcome = currentPage == OnboardingPage.WELCOME
                val primaryLabel = when {
                    isWelcome -> stringResource(R.string.action_start)
                    firstPage -> stringResource(R.string.action_continue)
                    else -> stringResource(R.string.action_next)
                }
                val skipTarget = onboardingSkipTarget(currentPage, pages)
                    ?.takeIf { currentPage != OnboardingPage.PROVIDER || aiFeaturesEnabled }
                StepFooter(
                    onBack = if (canStepBack && !locked) {
                        { goBack() }
                    } else {
                        null
                    },
                    onNext = if (!isWelcome) {
                        { if (!locked) onPrimaryNext() }
                    } else {
                        null
                    },
                    nextEnabled = when {
                        locked -> false
                        currentPage == OnboardingPage.YOU -> youStepNextEnabled(profile)
                        currentPage == OnboardingPage.BODY ->
                            bodyStepNextEnabled(profile, weights.isNotEmpty())
                        currentPage == OnboardingPage.GOALS -> goalsValid
                        currentPage == OnboardingPage.PROVIDER -> providerGate
                        else -> true
                    },
                    nextLabel = primaryLabel,
                    onSkipStep = skipTarget?.takeIf { !locked }?.let { target ->
                        { page = target }
                    },
                    onStart = if (isWelcome) {
                        { if (!locked) finish() }
                    } else {
                        null
                    },
                    startLabel = primaryLabel,
                    // First-run reinstall users keep their data one tap away: the
                    // backup screen opens over the wizard (its restore replaces
                    // everything and marks the wizard done), nothing is committed.
                    onRestoreFromBackup = if (firstPage) {
                        {
                            app.frank.nav.AppDeepLinks.submit(
                                app.frank.nav.AppDeepLinks.Target.Backup
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun StepProgress(progress: Float, stateDescription: String) {
    val animatedProgress = animateDeterminateProgress(progress, wavy = true)
    LinearWavyProgressIndicator(
        progress = { animatedProgress.value },
        modifier = Modifier
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
            )
            .fillMaxWidth()
            .padding(top = Dimens.space8, start = Dimens.space16, end = Dimens.space16)
            .semantics { this.stateDescription = stateDescription },
    )
}

@Composable
private fun StepFooter(
    onBack: (() -> Unit)?,
    onNext: (() -> Unit)?,
    nextEnabled: Boolean,
    onSkipStep: (() -> Unit)?,
    onStart: (() -> Unit)?,
    nextLabel: String? = null,
    startLabel: String? = null,
    onRestoreFromBackup: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16, vertical = Dimens.space16)
    ) {
        if (onSkipStep != null) {
            // Secondary, not a second primary: a text button has no resting
            // container, so a full-width one still rendered as bare centered text.
            // Tonal is M3's medium-emphasis tier — a visible full-width secondary
            // above the Back/Next row without competing with the filled Next.
            AppFilledTonalButton(
                onClick = onSkipStep,
                size = AppButtonSize.M,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.space4)
                    .testTag("wizard-skip-step"),
            ) { Text(stringResource(R.string.onb_skip_step)) }
        }
        // Restore and Continue are the first screen's two peer paths
        // (DESIGN.md §6.3). They stack instead of joining side by side: the
        // connected horizontal pair pinched both labels at compact width, so
        // each path gets its own full-width row and the shared vertical rhythm.
        if (onRestoreFromBackup != null) {
            AppFilledTonalButton(
                onClick = onRestoreFromBackup,
                size = AppButtonSize.M,
                leadingIcon = ImageVector.vectorResource(R.drawable.download),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Dimens.space8)
                    .testTag("wizard-restore-backup"),
            ) { Text(stringResource(R.string.onb_restore_backup)) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            if (onBack != null) {
                AppTextButton(
                    onClick = onBack,
                    size = AppButtonSize.M,
                    modifier = Modifier.testTag("wizard-back"),
                ) { Text(stringResource(R.string.action_back)) }
            }
            when {
                onStart != null -> AppButton(
                    onClick = onStart,
                    enabled = nextEnabled,
                    size = AppButtonSize.M,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("wizard-start")
                ) { Text(startLabel ?: stringResource(R.string.action_start)) }

                onNext != null -> AppButton(
                    onClick = onNext,
                    enabled = nextEnabled,
                    size = AppButtonSize.M,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("wizard-next"),
                ) { Text(nextLabel ?: stringResource(R.string.action_next)) }
            }
        }
    }
}
