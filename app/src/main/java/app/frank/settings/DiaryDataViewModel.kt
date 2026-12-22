package app.frank.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.chat.ChatSession
import app.frank.ui.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class DiaryDataUiState(
    val sessions: List<ChatSession> = emptyList(),
    val hasNutritionData: Boolean = false,
    /** Body records (every measurement, weight included) are a separate data kind
     *  from nutrition: they gate their own destructive action, never the food one. */
    val hasMeasurements: Boolean = false,
    val confirmWipe: Boolean = false,
    val confirmClearChats: Boolean = false,
    val confirmWipeMeasurements: Boolean = false,
    /** Which "start over" confirm is open: null = none, false = keep provider
     *  keys, true = the full wipe that also disconnects providers. */
    val pendingReset: Boolean? = null,
    /** The narrow personalization reset confirm dialog. */
    val confirmResetPersonalization: Boolean = false,
    val resettingPersonalization: Boolean = false,
    /** Any personalization store's last write failed; drives the retry banner. */
    val personalizationWriteFailed: Boolean = false,
)

class DiaryDataViewModel(
    private val deps: DiaryDataScreenDeps,
) : ViewModel() {

    private val dialogs = MutableStateFlow(DiaryDataDialogs())
    private val resettingPersonalization = MutableStateFlow(false)

    /** Emits once a personalization reset (or its retry) succeeded. */
    private val _resetFinished = Channel<Unit>(Channel.BUFFERED)
    val resetFinished: Flow<Unit> = _resetFinished.receiveAsFlow()
    private val hasNutritionData =
        combine(
            deps.nutritionRepo.meals,
            deps.nutritionRepo.water,
            deps.nutritionRepo.settings,
        ) { meals, water, settings ->
            // Two independent guards, both about nutrition only:
            // - hidden water is not data: with tracking off its entries must not
            //   claim the diary has content (they stay stored either way);
            // - measurements (weight included) are body records, not food: they
            //   gate the measurements action below, never this one.
            meals.isNotEmpty() || (settings.waterTrackingEnabled && water.isNotEmpty())
        }
    private val hasMeasurements = deps.nutritionRepo.measurements.map { it.isNotEmpty() }

    val state: StateFlow<DiaryDataUiState> = combine(
        deps.sessionsState(),
        hasNutritionData,
        hasMeasurements,
        dialogs,
        resettingPersonalization,
    ) { sessions, hasNutritionData, hasMeasurements, d, resetting ->
        DiaryDataUiState(
            sessions = sessions,
            hasNutritionData = hasNutritionData,
            hasMeasurements = hasMeasurements,
            confirmWipe = d.confirmWipe,
            confirmClearChats = d.confirmClearChats,
            confirmWipeMeasurements = d.confirmWipeMeasurements,
            pendingReset = d.pendingReset,
            confirmResetPersonalization = d.confirmResetPersonalization,
            resettingPersonalization = resetting,
        )
    }.combine(deps.personalizationWriteFailed) { s, failed ->
        s.copy(personalizationWriteFailed = failed)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DiaryDataUiState(
            sessions = deps.sessionsState().value,
            hasNutritionData =
                deps.nutritionRepo.meals.value.isNotEmpty() ||
                    (deps.nutritionRepo.settings.value.waterTrackingEnabled &&
                        deps.nutritionRepo.water.value.isNotEmpty()),
            hasMeasurements = deps.nutritionRepo.measurements.value.isNotEmpty(),
        ),
    )

    fun requestWipe(open: Boolean) = dialogs.update { it.copy(confirmWipe = open) }

    fun requestClearChats(open: Boolean) = dialogs.update { it.copy(confirmClearChats = open) }

    fun requestWipeMeasurements(open: Boolean) =
        dialogs.update { it.copy(confirmWipeMeasurements = open) }

    fun requestResetApp(open: Boolean?) = dialogs.update { it.copy(pendingReset = open) }

    fun requestResetPersonalization(open: Boolean) =
        dialogs.update { it.copy(confirmResetPersonalization = open) }

    /** Confirms the narrow personalization reset; emits [resetFinished] on success
     *  so the screen can show its done snackbar. */
    fun confirmResetPersonalization() {
        if (resettingPersonalization.value) return
        dialogs.update { it.copy(confirmResetPersonalization = false) }
        resettingPersonalization.value = true
        viewModelScope.launch {
            try {
                deps.resetPersonalization()
                if (!deps.personalizationResetFailed.value) _resetFinished.trySend(Unit)
            } finally {
                resettingPersonalization.value = false
            }
        }
    }

    /** Retries from the write-failure banner; the resetter's retry replays the
     *  failed stores and, if the persona step failed, re-runs the reset first. */
    fun retryPersonalization() {
        if (resettingPersonalization.value) return
        resettingPersonalization.value = true
        viewModelScope.launch {
            try {
                deps.retryPersonalization()
                if (!deps.personalizationResetFailed.value) _resetFinished.trySend(Unit)
            } finally {
                resettingPersonalization.value = false
            }
        }
    }

    fun wipeNutrition() {
        val repo = deps.nutritionRepo
        // Measurements (weight included) are deliberately NOT cleared here:
        // body records own their own destructive action.
        repo.clearMeals()
        repo.clearWater()
        // The stored auto-backup password protected the data that is now gone:
        // it leaves the keystore with them, so the next backup asks fresh. The
        // vault delete is a blocking Keystore/SharedPreferences write, so it
        // runs off Main like every other secrets probe (BackupSecrets.refreshPasswordSet).
        viewModelScope.launch(Dispatchers.IO) { deps.clearBackupSecrets() }
        requestWipe(false)
    }

    fun clearChats() {
        // ChatStore.clearAll() blocks: one Room write transaction over every
        // session and message row plus a recursive delete of the whole photo
        // corpus. Never on Main.immediate — a large history would stall input
        // long enough to ANR.
        viewModelScope.launch(Dispatchers.IO) {
            // Release the run sessions BEFORE the rows go, the same contract
            // as ChatListViewModel.deleteChat: an in-flight turn must see the
            // drop first, not keep streaming into an already-deleted chat.
            deps.runManager.dropAll()
            deps.chatStore.clearAll()
        }
        requestClearChats(false)
    }

    fun wipeMeasurements() {
        deps.nutritionRepo.clearMeasurements()
        requestWipeMeasurements(false)
    }

    /**
     * The full "start over" action. Like BackupViewModel.confirmRestore the run
     * must not die with the screen once the DB transaction has committed, so the
     * reset runs uncancellable on IO; [AppLanguage.apply] needs the main thread
     * (it recreates the activity through the AppCompat delegate on 12L and below).
     */
    fun resetApp(wipeProviders: Boolean) {
        requestResetApp(null)
        viewModelScope.launch {
            withContext(Dispatchers.IO + NonCancellable) {
                deps.resetApp(wipeProviders)
            }
            // The default language (system) is part of the defaults the reset
            // restores; the backup restore applies it the same way.
            AppLanguage.apply(AppLanguage.SYSTEM)
        }
    }

    private data class DiaryDataDialogs(
        val confirmWipe: Boolean = false,
        val confirmClearChats: Boolean = false,
        val confirmWipeMeasurements: Boolean = false,
        val pendingReset: Boolean? = null,
        val confirmResetPersonalization: Boolean = false,
    )
}
