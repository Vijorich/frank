package app.frank.nutritionui

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.backup.CappedInputStream
import app.frank.backup.FullBackupReadme
import app.frank.backup.FullBackupSources
import app.frank.backup.ParsedFullBackup
import app.frank.backup.fullBackupReadme
import app.frank.backup.readFullBackup
import app.frank.backup.restoreFullBackup
import app.frank.backup.writeFullExportZip
import app.frank.nutrition.ImportOutcome
import app.frank.nutrition.ImportRow
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.parseLoggedAt
import app.frank.nutrition.parseMealCsv
import app.frank.nutrition.resolveZone
import app.frank.ui.AppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** CSV import lifecycle; error reasons are rendered by the content (strings stay
 *  in composition). */
sealed interface CsvState {
    data object Idle : CsvState

    @Immutable
    data class Preview(val outcome: ImportOutcome) : CsvState
    data object Error : CsvState

    @Immutable
    data class Done(val added: Int, val skipped: Int) : CsvState
}

/** Full-backup restore lifecycle. */
sealed interface RestoreState {
    data object Idle : RestoreState
    data object Error : RestoreState
    data object ParseError : RestoreState

    @Immutable
    data class Done(
        val meals: Int,
        val water: Int,
        val weight: Int,
        val photosComplete: Boolean,
    ) : RestoreState
}

/** One-shot events the shell renders with platform APIs. */
sealed interface BackupEffect {
    /** The encrypted export was streamed into [file]; the shell opens the share sheet on it. */
    @Immutable
    data class ExportReady(val file: File) : BackupEffect
}

/** Which of the transfer operations [BackupUiState.busy] is running. The rows own a
 *  spinner each, so the state has to name the one that is spinning: one shared
 *  boolean would paint every row that can be busy. */
enum class BackupOp { Restore, Csv }

@Immutable
data class BackupUiState(
    val mealCount: Int = 0,
    val waterCount: Int = 0,
    val weightCount: Int = 0,
    val chatCount: Int = 0,
    val recipeCount: Int = 0,
    val dateFormat: String? = null,
    /** The profile zone: display dates and clocks (the auto-backup stamp) follow
     *  it, not the device's. */
    val zone: ZoneId = ZoneId.systemDefault(),
    val csv: CsvState = CsvState.Idle,
    val restore: RestoreState = RestoreState.Idle,
    val pendingRestore: ParsedFullBackup? = null,
    val busy: BackupOp? = null,
    val building: Boolean = false,
    val ready: Boolean = false,
    val exportError: Boolean = false,
    /** Photos the last export had to leave out (size cap or unreadable file);
     *  a complete export reports 0. */
    val exportDroppedPhotos: Int = 0,
)

class BackupViewModel(private val sources: FullBackupSources) : ViewModel() {

    private val repo: NutritionRepository = sources.nutritionRepo

    private val async = MutableStateFlow(BackupUiState())

    private val _effects = Channel<BackupEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `LaunchedEffect` in the shell. */
    val effects: Flow<BackupEffect> = _effects.receiveAsFlow()

    val state: StateFlow<BackupUiState> = combine(
        repo.meals,
        repo.water,
        repo.weight,
        combine(
            sources.chatStore.sessions,
            sources.householdStore.recipes
        ) { s, r -> s.size to r.size },
        combine(repo.settings, async) { s, a ->
            Triple(s.dateFormat, resolveZone(s.timezone), a)
        },
    ) { meals, water, weight, (chats, recipes), (dateFormat, zone, a) ->
        a.copy(
            mealCount = meals.size,
            waterCount = water.size,
            weightCount = weight.size,
            chatCount = chats,
            recipeCount = recipes,
            dateFormat = dateFormat,
            zone = zone,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), async.value)

    fun onCsvPicked(uri: Uri?, resolver: ContentResolver) {
        if (async.value.busy != null || async.value.building) return
        busy(BackupOp.Csv, { it.copy(csv = CsvState.Error) }) { s ->
            val text = readPickedText(uri, resolver)
            if (text == null) {
                s.copy(csv = CsvState.Error)
            } else {
                val parsed = withContext(Dispatchers.Default) { runCatching { parseMealCsv(text) } }
                parsed.fold(
                    onSuccess = { s.copy(csv = CsvState.Preview(it)) },
                    onFailure = { s.copy(csv = CsvState.Error) },
                )
            }
        }
    }

    fun onBackupPicked(uri: Uri?, resolver: ContentResolver, password: CharArray) {
        if (async.value.busy != null || async.value.building) return
        busy(BackupOp.Restore, { it.copy(restore = RestoreState.ParseError) }) { s ->
            // The archive streams straight from the provider into the parser (capped
            // there): it never materializes as one in-memory ByteArray, so even a
            // multi-hundred-MiB pick cannot OOM the import. Open and consume in ONE
            // scope on IO — the provider read and the blocking parse share the right
            // dispatcher, and the stream cannot leak when the scope dies mid-parse.
            val p = withContext(Dispatchers.IO) {
                uri?.let { u -> resolver.openInputStream(u)?.use { readFullBackup(it, password) } }
            }
            // The resume can still throw when the scope died mid-parse; a result
            // that will never reach the state must not leak its staging dir.
            if (p != null && !currentCoroutineContext().isActive) {
                p.releaseStagedPhotos()
                throw CancellationException("backup pick abandoned")
            }
            if (p == null) {
                s.copy(restore = RestoreState.ParseError)
            } else {
                // A replaced pending restore must not leak its staged photo files.
                s.pendingRestore?.releaseStagedPhotos()
                s.copy(pendingRestore = p)
            }
        }
    }

    fun importCsv(rows: List<ImportRow>) {
        if (async.value.busy != null || async.value.building) return
        busy(BackupOp.Csv, { it.copy(csv = CsvState.Error) }) { s ->
            val result = withContext(Dispatchers.Default) {
                var skipped = 0
                var added = 0
                rows.forEach { row ->
                    importRow(repo, row) { ok -> if (ok) added++ else skipped++ }
                }
                added to skipped
            }
            s.copy(csv = CsvState.Done(result.first, result.second))
        }
    }

    fun confirmRestore() {
        if (async.value.busy != null || async.value.building) return
        // Atomically claim the pending restore: exactly one caller gets it, it is no
        // longer visible to dismissRestore while the restore runs, and a second tap
        // finds nothing — the restore cannot run twice against the same parsed backup,
        // and the staged photo files have exactly one owner (the running restore).
        var claimed: ParsedFullBackup? = null
        async.update { s ->
            // update() may retry this lambda on CAS contention: assign on every
            // invocation so a stale value from a failed attempt never survives.
            claimed = s.pendingRestore
            if (claimed == null) s else s.copy(pendingRestore = null)
        }
        val parsed = claimed ?: return
        busy(BackupOp.Restore, { it.copy(restore = RestoreState.Error) }) { s ->
            // Post-claim the restore must not die with the screen: a cancelled run that
            // already committed the DB transaction would leave settings and photos
            // half-restored with no way back except re-picking the archive. Finish the
            // job uncancellable, then report.
            val result = runCatching {
                withContext(Dispatchers.IO + NonCancellable) { restoreFullBackup(parsed, sources) }
            }
            // Release the staging files before any rethrow: the CE path must not leak them.
            parsed.releaseStagedPhotos()
            result.onFailure { if (it is CancellationException) throw it }
            result.fold(
                onSuccess = { outcome ->
                    // Back on the main dispatcher here: the locale apply recreates
                    // the activity through the AppCompat delegate on 12L and below.
                    AppLanguage.apply(parsed.backup.settings?.appLanguage ?: AppLanguage.SYSTEM)
                    val nutrition = parsed.backup.nutrition
                    s.copy(
                        restore = RestoreState.Done(
                            meals = nutrition.meals.size,
                            water = nutrition.water.size,
                            weight = nutrition.measurements.count {
                                it.metric == MetricKind.WEIGHT
                            },
                            photosComplete = outcome.photosComplete,
                        )
                    )
                },
                onFailure = { s.copy(restore = RestoreState.Error) },
            )
        }
    }

    fun dismissRestore() = async.update {
        it.pendingRestore?.releaseStagedPhotos()
        it.copy(pendingRestore = null)
    }

    fun export(
        target: File,
        password: CharArray,
        readme: FullBackupReadme = ::fullBackupReadme,
    ) {
        // A restore concurrently adopting store read-models would let the archive mix
        // pre- and post-restore domains — refuse to build while one is in flight.
        if (async.value.building || async.value.busy != null) return
        async.update { it.copy(building = true, exportError = false, exportDroppedPhotos = 0) }
        viewModelScope.launch {
            // Streamed straight into [target]: the archive (photos included) never
            // materializes as one in-memory ByteArray, so even a multi-hundred-MiB
            // export cannot OOM the share flow.
            val result =
                runCatching {
                    withContext(Dispatchers.IO) {
                        writeFullExportZip(sources, target, password, readme = readme)
                    }
                }
            async.update {
                it.copy(
                    building = false,
                    exportError = result.isFailure,
                    exportDroppedPhotos = result.getOrNull()?.droppedPhotos ?: 0,
                )
            }
            result.onSuccess { _effects.trySend(BackupEffect.ExportReady(target)) }
        }
    }

    fun onExportShared() = async.update { it.copy(ready = true) }

    /** Marks [op] busy around the block and always clears it afterwards; cancellation
     *  propagates (a cancelled job must not write state back). The block receives a
     *  snapshot; at completion only the fields it actually changed are applied to the
     *  latest state — [BackupUiState.csv], [BackupUiState.restore] and
     *  [BackupUiState.pendingRestore] are the only fields busy blocks may set, so a
     *  mutation landing while the job ran (onExportShared's ready flag, a replacement
     *  pendingRestore) is not clobbered by the stale snapshot. A failed block lands in
     *  [onError]'s state — per call site, so a CSV flow reports into the CSV slot and a
     *  restore flow into the restore slot. */
    private fun busy(
        op: BackupOp,
        onError: (BackupUiState) -> BackupUiState,
        block: suspend (BackupUiState) -> BackupUiState,
    ) {
        async.update { it.copy(busy = op) }
        viewModelScope.launch {
            val base = async.value
            val outcome = try {
                Result.success(block(base))
            } catch (e: CancellationException) {
                async.update { it.copy(busy = null) }
                throw e
            } catch (e: Throwable) {
                // Any failure — OutOfMemoryError from a hostile pick included — must land
                // in the error states below, never crash the scope.
                Result.failure(e)
            }
            async.update { current ->
                val computed = outcome.getOrElse { onError(current) }
                current.copy(
                    busy = null,
                    csv = if (computed.csv != base.csv) computed.csv else current.csv,
                    restore = if (computed.restore != base.restore) computed.restore else current.restore,
                    pendingRestore = if (computed.pendingRestore !== base.pendingRestore) {
                        computed.pendingRestore
                    } else {
                        current.pendingRestore
                    },
                )
            }
        }
    }

    /** Reads a user-picked text file off the main thread; null when unreadable or when
     *  the provider stream exceeds the codec's pick cap (error state). */
    private suspend fun readPickedText(uri: Uri?, resolver: ContentResolver): String? = uri?.let {
        withContext(Dispatchers.IO) {
            runCatching {
                resolver.openInputStream(it)?.use { s -> CappedInputStream(s).reader().readText() }
            }.getOrNull()
        }
    }

    private fun importRow(
        repo: NutritionRepository,
        row: ImportRow,
        onResult: (Boolean) -> Unit,
    ) {
        val fields = NutritionRepository.MealFields(
            description = row.description,
            mealType = row.mealType,
            calories = row.calories,
            proteinG = row.proteinG,
            carbsG = row.carbsG,
            fatG = row.fatG,
            fiberG = row.fiberG,
            sugarG = row.sugarG,
            caffeineMg = row.caffeineMg,
            sodiumMg = row.sodiumMg,
            notes = row.notes,
        )
        // CSV dates are offset-less local strings; every read surface keys on
        // Instant.parse, so resolve to a real instant here exactly like the
        // coach-tool import path does. Unresolvable rows are skipped, not re-dated.
        val zone = row.timezone?.let { tz ->
            // A typo'd timezone cell must not silently re-attribute the row's day.
            runCatching { ZoneId.of(tz) }.getOrNull() ?: run { onResult(false); return }
        } ?: repo.zone()
        val raw = row.loggedAtIso
        val loggedAt = when {
            raw == null -> Instant.now().toString()
            else -> {
                val parsed = parseLoggedAt(raw, zone).getOrNull() ?: run { onResult(false); return }
                parsed.instant.toString()
            }
        }
        val logged = repo.logMeal(fields, loggedAt, idempotencyKey = "", sourceId = row.sourceId)
        onResult(!logged.deduplicated)
    }
}
