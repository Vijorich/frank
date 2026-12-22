package app.frank.db

import app.frank.StringsResolver
import app.frank.chat.ChatStore
import app.frank.health.HealthProfileStore
import app.frank.household.HouseholdStore
import app.frank.nutrition.NutritionStore
import app.frank.personas.PersonaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * Store factories for tests. Production constructors load asynchronously on a background
 * dispatcher; these block until the initial load completed and hand back a fully
 * populated store, preserving the old "constructed == loaded" contract tests rely on.
 *
 * The wait is bounded: under Robolectric the first DB open can wedge on the
 * nativeruntime zip-filesystem race (robolectric/robolectric#10116, fixed only in
 * 4.18-SNAPSHOT) — an unbounded `awaitReady` then parks the test thread forever and
 * silently stalls the whole fork. A timeout turns that into one loud failure with a
 * stack pointing at the suspension, and the fork moves on.
 */
object TestStores {
    private const val READY_TIMEOUT_MS = 60_000L

    private fun loader() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun <T> loaded(build: () -> T, awaitReady: suspend (T) -> Unit): T =
        runBlocking {
            withTimeout(READY_TIMEOUT_MS) {
                build().also { awaitReady(it) }
            }
        }

    fun nutrition(
        db: AppDatabase,
        scope: CoroutineScope = loader(),
        debounceMs: Long = 300L,
        retryBaseMs: Long = 2_000L,
        faultInjector: (() -> Unit)? = null,
    ): NutritionStore = loaded(
        { NutritionStore(db, scope, debounceMs, retryBaseMs, faultInjector) },
        { it.awaitReady() },
    )

    fun household(
        db: AppDatabase,
        scope: CoroutineScope = loader(),
        debounceMs: Long = 300L,
        retryBaseMs: Long = 2_000L,
        faultInjector: (() -> Unit)? = null,
    ): HouseholdStore = loaded(
        { HouseholdStore(db, scope, debounceMs, retryBaseMs, faultInjector) },
        { it.awaitReady() },
    )

    fun chat(
        db: AppDatabase,
        photosRoot: File,
        sessionSyncIntervalMs: Long = 0L,
        strings: StringsResolver = StringsResolver.placeholder,
        scope: CoroutineScope = loader(),
    ): ChatStore = loaded(
        { ChatStore(db, photosRoot, sessionSyncIntervalMs, strings, scope) },
        { it.awaitReady() },
    )

    fun personas(
        db: AppDatabase,
        scope: CoroutineScope = loader(),
        faultInjector: (() -> Unit)? = null,
    ): PersonaStore = loaded(
        { PersonaStore(db, scope, faultInjector) },
        { it.awaitReady() },
    )

    fun health(
        db: AppDatabase,
        scope: CoroutineScope = loader(),
        debounceMs: Long = 300L,
        retryBaseMs: Long = 2_000L,
        faultInjector: (() -> Unit)? = null,
    ): HealthProfileStore = loaded(
        { HealthProfileStore(db, scope, debounceMs, retryBaseMs, faultInjector) },
        { it.awaitReady() },
    )
}
