package app.frank.health

import androidx.room3.withWriteTransaction
import app.frank.db.AppDatabase
import app.frank.db.DebouncedDomainStore
import app.frank.db.ProfileRow
import app.frank.db.ReadinessGatedStateFlow
import app.frank.db.WriteScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

internal enum class HealthTable { PROFILE }

class HealthProfileStore(
    private val db: AppDatabase,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val debounceMs: Long = 300L,
    private val retryBaseMs: Long = 2_000L,
    private val faultInjector: (() -> Unit)? = null,
) : DebouncedDomainStore {
    private val dao get() = db.healthDao()

    private val _ready = CompletableDeferred<Unit>()

    /** Suspends until the initial DAO load has populated the read-model. */
    override suspend fun awaitReady() = _ready.await()

    private val _profile = MutableStateFlow(HealthProfile())
    val profile: StateFlow<HealthProfile> =
        ReadinessGatedStateFlow(_profile, "HealthProfileStore.profile") { _ready.isCompleted }

    init {
        scope.launch {
            try {
                _profile.value = load()
                _ready.complete(Unit)
            } catch (e: Exception) {
                Timber.e(e, "HealthProfileStore: initial load failed")
                _ready.completeExceptionally(e)
            }
        }
    }

    private val writer = WriteScheduler(
        scope = scope,
        debounceMs = debounceMs,
        retryBaseMs = retryBaseMs,
        persist = ::persist,
    )
    override val lastWriteFailed: StateFlow<Boolean> = writer.lastWriteFailed

    private fun requireLoaded() =
        check(_ready.isCompleted) { "HealthProfileStore written before the initial load completed" }

    private val updateLock = Any()

    fun update(transform: (HealthProfile) -> HealthProfile) {
        requireLoaded()
        // Read-transform-write is atomic like the other stores' updateFlow: two
        // concurrent updates must not lose one transform's changes.
        synchronized(updateLock) {
            val next = transform(_profile.value)
            if (next == _profile.value) return
            _profile.value = next
        }
        writer.scheduleWrite(HealthTable.PROFILE)
    }

    override suspend fun flush() {
        awaitReady()
        writer.flush()
    }

    override suspend fun retryWrite() {
        writer.retryNow()
        writer.flush()
    }

    /** Replaces the profile row inside the caller's restore transaction; the read-model is
     *  published by [adopt] after the commit. */
    internal suspend fun writeRowIn(profile: HealthProfile) {
        val h = dao
        h.deleteProfileRow()
        h.upsertProfileRow(ProfileRow(profile = profile))
    }

    /** Defers debounced writes while a full-backup restore replaces the tables; see WriteScheduler. */
    override fun suspendWrites() = writer.suspendWrites()

    /** Releases [suspendWrites] and writes whatever was deferred. */
    override fun resumeWrites() = writer.resumeWrites()

    internal fun adopt(newProfile: HealthProfile) {
        requireLoaded()
        _profile.value = newProfile
    }

    private suspend fun persist(table: HealthTable): Boolean = try {
        faultInjector?.invoke()
        db.withWriteTransaction { dao.upsertProfileRow(ProfileRow(profile = _profile.value)) }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "HealthProfileStore: failed to persist %s", table)
        false
    }

    private suspend fun load(): HealthProfile = dao.profileRow()?.profile
        ?: HealthProfile().also { seed -> dao.upsertProfileRow(ProfileRow(profile = seed)) }
}
