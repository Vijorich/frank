package app.frank.nutritionui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.FoodResult
import app.frank.nutrition.off.OffApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The product search surface's whole state machine: query results, loading, the
 * failure kind (a typed kind, not a rendered message), server paging, the 429
 * cooldown and the one-at-a-time barcode enrichment.
 *
 * [FoodSearchScreen] only renders this holder and keeps the field, M3 SearchBar
 * container and focus/IME wiring; every request and every guard lives here so the
 * state survives
 * as a unit. The saveable fields round-trip through [FoodSearchSnapshot] on activity
 * recreation; the in-flight flags (`loading`, `loadingMore`, `enrichingRowKey`, the
 * generation) deliberately stay in memory: their coroutines die with the old
 * composition, and a restored spinner would spin forever.
 */
internal class FoodSearchState(
    private val scope: CoroutineScope,
    private val lookup: BarcodeLookup,
    private val clock: () -> Long,
) {
    // Saveable surface state: the OFF endpoint is rate-limited (10 req/min), so an
    // activity recreation must not wipe a search the user just paid a request for.
    var results by mutableStateOf<List<FoodResult>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var searched by mutableStateOf(false)
        private set
    var portionOf by mutableStateOf<FoodResult?>(null)
        private set
    // The submitted query is kept separately from the field: editing the text
    // without submitting must not page a query whose results are no longer the
    // field's, and a failure on page N must be retried as a page, not as a new
    // search.
    var resultsQuery by mutableStateOf("")
        private set
    var hasMore by mutableStateOf(false)
        private set
    var failedPage by mutableStateOf(false)
        private set
    // The failure kind, not a rendered message: a rotation after a locale change
    // must not bring back the old language.
    var error by mutableStateOf<LookupFailure?>(null)
        private set
    // A 429 buys a one-minute silence: every request in it would be refused too,
    // and the endpoint's budget is per minute. An absolute end time (0 = none) is
    // saveable, so a rotation or a low-memory recreation inside the minute keeps
    // the lockout; a plain boolean would come back unlocked with no idea when to
    // reopen. The clock comparison retires a lockout that expired while the surface
    // was gone (or while the process was dead), so a stale restore never wedges
    // submit.
    var cooldownUntilMs by mutableLongStateOf(0L)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    // Search hits lack caffeine/full composition; the picked barcode is fetched
    // once before the portion dialog opens. The row shows the wait. One enrichment
    // at a time, identified by the row's list key (not the barcode: the endpoint can
    // return the same barcode twice, and two rows must not both read as enriching).
    var enrichingRowKey by mutableStateOf<String?>(null)
        private set

    /** Next server page; not rendered, so it needs no snapshot state. */
    private var nextPage = 2
    // Bumped by every submit: a page still in flight belongs to the previous search
    // even when the query string is identical, so it must not append to the new list.
    private var searchGeneration = 0
    // Ticks while a cooldown is armed, so the error line can count down and
    // `coolingDown` flips on a recomposition instead of a stale clock read.
    private var nowMs by mutableLongStateOf(clock())

    val coolingDown: Boolean
        get() = cooldownUntilMs > nowMs

    val cooldownSeconds: Int
        get() = if (coolingDown) ((cooldownUntilMs - nowMs + 999L) / 1000L).toInt() else 0

    /** Submit the field's [query] as a fresh first page. [releaseInput] comes from
     *  inside the search bar's dialog: it clears the field's focus and the IME. */
    fun submit(query: String, releaseInput: () -> Unit) {
        val q = query.trim()
        if (q.length < 2 || loading || coolingDown) return
        // The field is the query, not a live filter: once submitted, release focus
        // and the IME so the result list owns the screen.
        releaseInput()
        loading = true
        error = null
        failedPage = false
        searchGeneration += 1
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { lookup.searchPage(q, page = 1) }
            }.onSuccess { page ->
                results = page.results
                resultsQuery = q
                hasMore = page.hasMore
                nextPage = 2
            }.onFailure { failure ->
                error = lookupFailureOf(failure)
                if (failure is OffApi.Failure.RateLimited) {
                    cooldownUntilMs = clock() +
                        (failure.retryAfterSeconds ?: RATE_LIMIT_COOLDOWN_SECONDS) * 1000L
                }
            }
            // A failure keeps the previous list: the rows on screen are still valid
            // results for an earlier query, and blanking them punishes the user for
            // one bad request. The error line above the list says what went wrong.
            loading = false
            searched = true
        }
    }

    /** Ask for the next server page for the submitted query. [queryText] is the
     *  field's current text, used only to detect an unsubmitted edit. */
    fun loadMore(queryText: String) {
        // An unsubmitted edit suspends paging: the rows below belong to the submitted
        // query, and appending hits for a query the field no longer shows would mix
        // two result sets. A failed page waits for an explicit retry instead of
        // re-asking on every scroll (the endpoint is rate-limited).
        if (loading || loadingMore || !hasMore || coolingDown) return
        if (error != null) return
        if (queryText.trim() != resultsQuery) return
        val q = resultsQuery
        if (q.length < 2) return
        val firstPage = nextPage
        val generation = searchGeneration
        loadingMore = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    // A page can filter down to zero loggable rows. Fetching the
                    // next one here avoids a dead end that the scroll trigger
                    // cannot see (the list did not grow), while bounding the spend.
                    var page = firstPage
                    var skipped = 0
                    var found = lookup.searchPage(q, page = page)
                    while (found.results.isEmpty() && found.hasMore &&
                        skipped < MAX_EMPTY_PAGE_SKIPS
                    ) {
                        page += 1
                        skipped += 1
                        found = lookup.searchPage(q, page = page)
                    }
                    Triple(page, found, skipped)
                }
            }.onSuccess { (page, found, skipped) ->
                // The query may have been resubmitted while this page was in flight:
                // appending a stale page would duplicate or mix result sets. The
                // generation catches the same query submitted again.
                if (resultsQuery == q && searchGeneration == generation) {
                    results = results + found.results
                    // If even the skip budget produced no rows, stop claiming more.
                    hasMore = found.hasMore && (found.results.isNotEmpty() || skipped == 0)
                    nextPage = page + 1
                }
            }.onFailure { failure ->
                if (resultsQuery == q && searchGeneration == generation) {
                    error = lookupFailureOf(failure)
                    failedPage = true
                    if (failure is OffApi.Failure.RateLimited) {
                        cooldownUntilMs = clock() +
                            (failure.retryAfterSeconds ?: RATE_LIMIT_COOLDOWN_SECONDS) * 1000L
                    }
                }
            }
            loadingMore = false
        }
    }

    /** Drives the cooldown countdown and retires the lockout when it expires. The
     *  screen restarts this whenever [cooldownUntilMs] changes. */
    suspend fun tick() {
        val until = cooldownUntilMs
        if (until <= 0L) return
        while (true) {
            nowMs = clock()
            val remaining = until - nowMs
            if (remaining <= 0L) break
            delay(remaining.coerceAtMost(1000L))
        }
        nowMs = clock()
        cooldownUntilMs = 0L
        if (error == LookupFailure.RateLimited) {
            error = null
            failedPage = false
        }
    }

    /** Retry the failed search: the error line's action, a fresh first page. */
    fun retrySearch(query: String) {
        error = null
        failedPage = false
        submit(query, releaseInput = {})
    }

    /** Retry the failed page instead of the search. The caller withholds this while
     *  an unsubmitted edit stands, because [loadMore] would fetch nothing. */
    fun retryPage(queryText: String) {
        error = null
        failedPage = false
        loadMore(queryText)
    }

    /** Fetch the picked row's full record, then open its portion dialog. */
    fun select(food: FoodResult, rowKey: String) {
        if (enrichingRowKey != null) return
        enrichingRowKey = rowKey
        scope.launch {
            val full = withContext(Dispatchers.IO) {
                runCatching { lookup.enrich(food) }.getOrDefault(food)
            }
            if (enrichingRowKey == rowKey) {
                enrichingRowKey = null
                portionOf = full
            }
        }
    }

    fun closePortion() {
        portionOf = null
    }

    /** The saveable slice, declared field for field so a reordering cannot smuggle
     *  a value into the wrong slot. */
    private fun snapshot(): FoodSearchSnapshot = FoodSearchSnapshot(
        results = results.take(MAX_SAVED_RESULTS),
        resultsQuery = resultsQuery,
        hasMore = hasMore,
        nextPage = nextPage,
        failedPage = failedPage,
        searched = searched,
        error = error,
        cooldownUntilMs = cooldownUntilMs,
        portionOf = portionOf,
    )

    private fun restoreFrom(snapshot: FoodSearchSnapshot) {
        results = snapshot.results
        resultsQuery = snapshot.resultsQuery
        hasMore = snapshot.hasMore
        nextPage = snapshot.nextPage
        failedPage = snapshot.failedPage
        searched = snapshot.searched
        error = snapshot.error
        cooldownUntilMs = snapshot.cooldownUntilMs
        portionOf = snapshot.portionOf
    }

    companion object {
        /** The saveable slice of the machine: results, the submitted query and the
         *  paging cursor, the search flags, the failure kind and the cooldown end
         *  time, plus the open portion dialog's product. In-flight flags stay out. */
        fun saver(
            scope: CoroutineScope,
            lookup: BarcodeLookup,
            clock: () -> Long,
        ): Saver<FoodSearchState, String> = Saver(
            save = { state ->
                searchJson.encodeToString(FoodSearchSnapshot.serializer(), state.snapshot())
            },
            // A payload this build cannot read starts the machine fresh instead of
            // crashing the surface it was meant to keep.
            restore = { encoded ->
                runCatching {
                    searchJson.decodeFromString(FoodSearchSnapshot.serializer(), encoded)
                }.getOrNull()?.let { snapshot ->
                    FoodSearchState(scope, lookup, clock).apply { restoreFrom(snapshot) }
                }
            },
        )
    }
}

/**
 * The saveable slice of [FoodSearchState] in the instance state, encoded as JSON.
 *
 * Only the rendered surface is here: a restored spinner would spin forever because
 * its coroutine died with the old composition, so the in-flight flags and the
 * search generation stay in memory. Every field has a default because `searchJson`
 * omits defaults on encode: an omitted or absent field decodes to a fresh machine.
 * The failure kind is the typed [LookupFailure], not a name and not a rendered
 * message, so a locale change after a rotation brings back the new language's copy.
 */
@Serializable
private data class FoodSearchSnapshot(
    val results: List<FoodResult> = emptyList(),
    /** The submitted query: paging compares the field against it. */
    val resultsQuery: String = "",
    val hasMore: Boolean = false,
    val nextPage: Int = 2,
    val failedPage: Boolean = false,
    val searched: Boolean = false,
    val error: LookupFailure? = null,
    val cooldownUntilMs: Long = 0L,
    val portionOf: FoodResult? = null,
)

/** The screen's state holder, restored through [FoodSearchState.saver] so a
 *  rotation keeps the search the user paid a request for. */
@Composable
internal fun rememberFoodSearchState(
    lookup: BarcodeLookup,
    clock: () -> Long,
): FoodSearchState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = FoodSearchState.saver(scope, lookup, clock)) {
        FoodSearchState(scope, lookup, clock)
    }
}

/** A 429 silences further submits for the endpoint's own per-minute window. */
private const val RATE_LIMIT_COOLDOWN_SECONDS = 60

/** Bounded auto-advance when a server page filters down to zero loggable rows. */
private const val MAX_EMPTY_PAGE_SKIPS = 2

private val searchJson = Json { ignoreUnknownKeys = true }

/** Bound the instance-state payload: a long paged session must not blow the Bundle. */
private const val MAX_SAVED_RESULTS = 100
