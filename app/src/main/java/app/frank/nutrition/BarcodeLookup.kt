package app.frank.nutrition

import androidx.appcompat.app.AppCompatDelegate
import app.frank.nutrition.off.FoodSearchRanker
import app.frank.nutrition.off.OffApi
import app.frank.nutrition.off.OffProductMapper
import app.frank.nutrition.off.OffRateLimiter
import app.frank.tools.lenientText
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.Locale

fun normalizeBarcode(raw: String?): String? {
    val digits = (raw ?: "").filter { it in '0'..'9' }
    if (digits.length !in 8..14) return null
    return digits
}

/**
 * The app's language for OFF. The in-app override lives in
 * [AppCompatDelegate]; plain-JVM unit tests have no framework, so the fallback
 * keeps them on English instead of failing.
 */
internal fun currentAppLanguage(): String = runCatching {
    (AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()).language
}.getOrDefault(Locale.getDefault().language).lowercase(Locale.ROOT)

/**
 * Search-a-licious `langs`: the app language first, English second. The
 * endpoint defaults to `["en"]`, and product names are stored per language;
 * live checks against Cyrillic queries returned about five times more hits
 * with `langs=ru,en` than with the default.
 */
internal fun defaultSearchLangs(): String {
    val language = currentAppLanguage()
    return if (language.isEmpty() || language == "und" || language == "en") "en"
    else "$language,en"
}

/**
 * Quote one Lucene term so user text cannot become an operator. Search-a-licious
 * parses `q` with Lucene syntax; a bare `:`, `*`, `(`, `"`, `AND`/`OR`/`NOT`
 * silently changes the query. Quoting makes each term literal.
 */
internal fun quoteSearchTerm(raw: String): String =
    "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/**
 * Build a query that matches all user terms. The old whole-query phrase was safe
 * but too strict: `"brand product 400 g"` only matched an exact adjacent phrase.
 * Quoting each term and joining with AND keeps the injection protection while
 * restoring recall; `boost_phrase=true` still favours adjacent matches.
 */
internal fun buildSearchQuery(raw: String): String {
    val terms = raw.trim().split(Regex("\\s+"))
        .filter { term -> term.any { it.isLetterOrDigit() } }
        // "Nutella 400 g" must not require "400" and "g" as mandatory Lucene
        // terms: the product name is the query, the weight is a disambiguator.
        .filterNot {
            WEIGHT_TOKEN.matches(it) || UNIT_WORD.matches(it) || BARE_NUMBER.matches(it)
        }
    if (terms.isEmpty()) return quoteSearchTerm(raw.trim())
    return terms.joinToString(" AND ") { quoteSearchTerm(it) }
}

private val WEIGHT_TOKEN =
    Regex("""^\d+(?:[.,]\d+)?(mg|kg|g|ml|l|oz|lb)$""", RegexOption.IGNORE_CASE)
private val UNIT_WORD = Regex("""^(mg|kg|g|ml|l|oz|lb)$""", RegexOption.IGNORE_CASE)
private val BARE_NUMBER = Regex("""^\d+(?:[.,]\d+)?$""")

class BarcodeLookup(
    private val client: HttpClient = sharedClient,
    private val cacheFile: File? = null,
    private val now: () -> Long = System::currentTimeMillis,
    /** `langs` for a search, resolved per request so a language switch is picked up. */
    private val searchLangs: () -> String = ::defaultSearchLangs,
    /** Shared per process in the app; tests inject [OffRateLimiter.Unlimited]. */
    rateLimiter: OffRateLimiter = OffRateLimiter(),
    /** Product-name language for the barcode route, resolved per request. */
    private val language: () -> String = ::currentAppLanguage,
) {

    /** One search page: the rows the endpoint returned plus what a caller needs to
     *  page further. [hasMore] is the server's own answer (it counts raw hits before
     *  the app drops rows without a name or nutrition), so a page that filters down
     *  to fewer rows than the screen shows does not end the list early. */
    data class SearchPage(
        val results: List<FoodResult>,
        val hasMore: Boolean,
        /** Total hits the endpoint reported for the query, when it sent a count. */
        val total: Int? = null,
        /** Server-computed page count, when sent: the exact paging stop. */
        val pageCount: Int? = null,
    )

    /**
     * The caller's slice of the cached page: the search screen collapses records
     * that would print the same row, a caller printing more fields keeps them, and
     * both are then bounded by the caller's [limit].
     */
    private fun SearchPage.pick(collapseIdenticalRows: Boolean, requested: Int): SearchPage {
        val rows = if (collapseIdenticalRows) {
            FoodSearchRanker.collapseIdentical(results)
        } else {
            results
        }
        return copy(results = rows.take(requested))
    }

    /**
     * One cache row: the RAW Open Food Facts product JSON, or a confirmed miss
     * (`raw == null`), with its fetch time. Keeping the raw product means a
     * mapping change re-maps the existing rows instead of invalidating the whole
     * disk cache, and [lastModifiedT] lets a stale row be revalidated against the
     * server's own "last modified" instead of waiting out a long TTL blind.
     */
    @Serializable
    private data class CacheEntry(
        val key: String = "",
        val barcode: String,
        val lang: String = "",
        val raw: String? = null,
        /** Mapped completeness at write time, so loading the file needs no mapping. */
        val completeness: Double? = null,
        val cachedAt: Long,
        /** Last network check, successful or failed; a failed check defers the next try. */
        val checkedAt: Long = 0L,
        val lastModifiedT: Long? = null,
        val schemaVersion: Int = 0,
    ) {
        val found: Boolean get() = raw != null

        fun expired(nowMs: Long): Boolean = when {
            !found -> nowMs - cachedAt > NOT_FOUND_TTL_MS
            (completeness ?: 0.0) >= 0.8 -> nowMs - cachedAt > COMPLETE_TTL_MS
            else -> nowMs - cachedAt > FOUND_TTL_MS
        }

        /** A row whose product carries a date is re-fetched once the row is old
         *  enough; there is no conditional request or 304 path. */
        fun needsRevalidation(nowMs: Long): Boolean = found && lastModifiedT != null &&
            nowMs - maxOf(cachedAt, checkedAt) > REVALIDATE_MS
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val api = OffApi(client, rateLimiter)

    /** Guards [mem], [searchMem], [diskLoaded], [inFlight] and [searchInFlight]. */
    private val mutex = Mutex()
    private val mem = LinkedHashMap<String, CacheEntry>()
    private var diskLoaded = false

    /** The background job that owns an in-flight fetch; one request per barcode. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = mutableMapOf<String, Deferred<FoodResult?>>()

    /** Identity of a cached search: the normalized query plus what changes its answer. */
    private data class SearchCacheKey(
        val query: String,
        val langs: String,
        val page: Int,
    )

    private data class SearchCached(val page: SearchPage, val cachedAt: Long)

    /** LRU (LinkedHashMap order) of the last few query result sets. In memory only. */
    private val searchMem = LinkedHashMap<SearchCacheKey, SearchCached>()
    private val searchInFlight = mutableMapOf<SearchCacheKey, Deferred<SearchPage>>()

    /** The product for [barcode], or null when OFF has none. A failed request
     *  throws [OffApi.Failure], the app's one OFF failure type. */
    suspend fun lookup(barcode: String): FoodResult? {
        val lang = language()
        val key = cacheKey(barcode, lang)
        val nowMs = now()
        val entry = cachedEntry(key)
        if (entry != null) {
            val cached = entry.toFood()
            if (entry.found && cached == null) {
                // The raw payload no longer maps (corrupt row or a product whose
                // nutrition no longer parses): drop it and ask the server.
                dropEntry(key)
            } else if (!entry.expired(nowMs)) {
                if (!entry.needsRevalidation(nowMs)) return cached
                // Past the revalidation window a product OFF dates is checked once;
                // a network failure serves the stale row instead of failing a scan.
                return revalidate(key, barcode, lang, cached)
            }
        }
        return fetch(key, barcode, lang)
    }

    /** One coalesced network fetch; the only writer of a cache row. */
    private suspend fun fetch(key: String, barcode: String, lang: String): FoodResult? {
        val deferred = mutex.withLock {
            inFlight[key] ?: scope.async {
                try {
                    val product = api.product(barcode, productFields(lang))
                    val food = product?.let { OffProductMapper.map(it, barcode, "barcode", lang) }
                    // A product without usable nutrition is a miss, not a found row:
                    // storing its raw JSON would re-map to null on every read and hit
                    // the network again instead of honoring the negative TTL.
                    val raw = if (food != null) product.toString() else null
                    cacheResult(
                        key = key,
                        barcode = barcode,
                        lang = lang,
                        raw = raw,
                        completeness = food?.completeness,
                        lastModifiedT = (product?.get("last_modified_t") as? JsonPrimitive)?.longOrNull,
                    )
                    food
                } finally {
                    mutex.withLock { inFlight.remove(key) }
                }
            }.also { inFlight[key] = it }
        }
        return deferred.await()
    }

    /** A dated cache hit past [REVALIDATE_MS]: refresh, or keep the stale row on failure. */
    private suspend fun revalidate(
        key: String,
        barcode: String,
        lang: String,
        cached: FoodResult?,
    ): FoodResult? = try {
        fetch(key, barcode, lang)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // Retry no sooner than another revalidation window: a scan must not turn
        // an offline device into a request per tap.
        markChecked(key)
        cached
    }

    suspend fun search(
        query: String,
        limit: Int = 10,
        page: Int = 1,
        /** The search screen's row rule. A caller whose text names more than the
         *  row does passes `false` (see [FoodSearchRanker.collapseIdentical]). */
        collapseIdenticalRows: Boolean = true,
    ): List<FoodResult> =
        searchPage(query, limit, page, collapseIdenticalRows).results

    /**
     * A search hit only carries the nutriments the Search-a-licious index keeps
     * (no caffeine, no full composition). On pick, fetch the barcode product
     * once so the portion dialog and the logged row get the full label data;
     * fall back to the hit when the product page is unavailable.
     */
    suspend fun enrich(food: FoodResult): FoodResult {
        if (food.source != "search") return food
        return try {
            lookup(food.barcode) ?: food
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            food
        }
    }

    /**
     * Plain-text product search, one page at a time. Packaged/branded food is the case
     * Open Food Facts covers; generic whole foods still need manual entry. The endpoint is
     * Search-a-licious (10 searches/min/IP), so callers must search on submit, never on
     * every keystroke.
     *
     * We fetch one [SEARCH_FETCH_SIZE]-row candidate pool and re-rank locally,
     * because the endpoint's relevance can put an unrelated product first. `page`
     * is the server page, so a UI showing 50 rows advances one 50-row page at a
     * time; a tool asking for 5 gets the best 5 of those 50.
     *
     * Results are cached in memory for [SEARCH_TTL_MS]. A repeat of the same query
     * inside a minute is the common case (reopening the sheet, a rotation, retrying
     * after a typo fix) and each repeat otherwise costs one slot of a 10/min budget.
     * Only non-empty result sets are stored, so a bare miss still re-asks.
     *
     * The cached page holds every ranked row; [collapseIdenticalRows] is applied
     * to the caller's copy, because the screen's row rule and `search_food`'s
     * fuller text need different slices of the same fetch. A failed request throws
     * [OffApi.Failure].
     */
    suspend fun searchPage(
        query: String,
        limit: Int = SEARCH_PAGE_SIZE,
        page: Int = 1,
        collapseIdenticalRows: Boolean = true,
    ): SearchPage {
        val q = query.trim()
        if (q.length < 2) return SearchPage(emptyList(), hasMore = false, total = 0)
        val requested = limit.coerceIn(1, SEARCH_FETCH_SIZE)
        val fetchSize = SEARCH_FETCH_SIZE
        val pageNumber = page.coerceAtLeast(1)
        val langs = searchLangs()
        val lang = language()
        val key = SearchCacheKey(q.lowercase(Locale.ROOT), langs, pageNumber)
        cachedSearch(key)?.let { return it.pick(collapseIdenticalRows, requested) }

        val deferred = mutex.withLock {
            searchInFlight[key] ?: scope.async {
                try {
                    val body = api.search(buildSearchQuery(q), langs, pageNumber, fetchSize, SEARCH_FIELDS)
                    val hits = body["hits"] as? JsonArray ?: throw OffApi.Failure.Malformed()
                    val scored = hits.mapNotNull { element ->
                        val hit = element as? JsonObject ?: return@mapNotNull null
                        val code = hit.lenientText("code")?.trim()?.ifBlank { null } ?: return@mapNotNull null
                        val food = OffProductMapper.map(hit, code, "search", lang)
                            ?: return@mapNotNull null
                        if (food.obsolete) return@mapNotNull null
                        food to (hit["_score"] as? JsonPrimitive)?.doubleOrNull
                    }
                    val ranked = FoodSearchRanker.rank(
                        scored.map { it.first },
                        scored.map { it.second },
                        q,
                    )
                    val allResults = ranked.take(fetchSize)
                    val total = (body["count"] as? JsonPrimitive)?.intOrNull
                    val pageCount = (body["page_count"] as? JsonPrimitive)?.intOrNull
                    val exact = (body["is_count_exact"] as? JsonPrimitive)?.booleanOrNull
                    // The server pages raw hits, so the offset must use the raw page
                    // size, not the post-filter row count: a page that drops rows
                    // must not look like it left data behind.
                    val rawOffset = pageNumber * fetchSize
                    val hasMore = when {
                        pageCount != null -> pageNumber < pageCount
                        total != null -> rawOffset < total || (exact == false && hits.size >= fetchSize)
                        else -> hits.size >= fetchSize
                    }
                    // Cache the whole fetched page, not the caller's slice: a tool
                    // asking for 5 must not hide the rest from the 50-row UI.
                    val pageResult = SearchPage(allResults, hasMore, total, pageCount)
                    cacheSearch(key, pageResult)
                    pageResult.pick(collapseIdenticalRows, requested)
                } finally {
                    mutex.withLock { searchInFlight.remove(key) }
                }
            }.also { searchInFlight[key] = it }
        }
        return deferred.await()
    }

    /** A cached row, or null when absent or evicted. TTL/revalidation is the
     *  caller's decision: it needs the mapped product to size the row. */
    private suspend fun cachedEntry(key: String): CacheEntry? = mutex.withLock {
        if (!diskLoaded) loadDisk()
        val entry = mem.remove(key) ?: return@withLock null
        mem[key] = entry
        entry
    }

    private suspend fun dropEntry(key: String) {
        mutex.withLock {
            mem.remove(key)
            persistPayload()
        }
    }

    /** A row whose network check failed is not rechecked on every scan. The
     *  deferral is in-memory only: persisting it would rewrite the whole raw
     *  cache just to bump a timestamp. */
    private suspend fun markChecked(key: String) {
        mutex.withLock {
            mem[key]?.let { mem[key] = it.copy(checkedAt = now()) }
        }
    }

    /** The mapped product from the row's raw JSON, or null for a miss/corrupt row. */
    private fun CacheEntry.toFood(): FoodResult? {
        val payload = raw ?: return null
        val product = runCatching {
            json.parseToJsonElement(payload) as? JsonObject
        }.getOrNull() ?: return null
        return runCatching { OffProductMapper.map(product, barcode, "barcode", lang) }.getOrNull()
    }

    /** A cached page, or null when absent, stale or evicted. Moves the entry to
     *  the young end so the LRU order is the insertion order of [searchMem]. */
    private suspend fun cachedSearch(key: SearchCacheKey): SearchPage? = mutex.withLock {
        val entry = searchMem.remove(key) ?: return@withLock null
        if (now() - entry.cachedAt > SEARCH_TTL_MS) return@withLock null
        searchMem[key] = entry
        entry.page
    }

    private suspend fun cacheSearch(key: SearchCacheKey, page: SearchPage) {
        if (page.results.isEmpty()) return
        mutex.withLock {
            searchMem.remove(key)
            searchMem[key] = SearchCached(page, now())
            while (searchMem.size > SEARCH_MEM_MAX) {
                val eldest = searchMem.keys.firstOrNull() ?: break
                searchMem.remove(eldest)
            }
        }
    }

    private suspend fun cacheResult(
        key: String,
        barcode: String,
        lang: String,
        raw: String?,
        completeness: Double?,
        lastModifiedT: Long?,
    ) {
        mutex.withLock {
            mem.remove(key)
            val nowMs = now()
            mem[key] = CacheEntry(
                key = key,
                barcode = barcode,
                lang = lang,
                raw = raw,
                completeness = completeness,
                cachedAt = nowMs,
                checkedAt = nowMs,
                lastModifiedT = lastModifiedT,
                schemaVersion = CACHE_SCHEMA,
            )
            evictOverflow()
            persistPayload()
        }
    }

    private fun evictOverflow() {
        while (mem.size > MEM_MAX) {
            val eldest = mem.keys.firstOrNull() ?: break
            mem.remove(eldest)
        }
    }

    private suspend fun loadDisk() {
        diskLoaded = true
        val f = cacheFile ?: return
        val items = withContext(Dispatchers.IO) {
            runCatching {
                if (f.isFile) json.decodeFromString(
                    ListSerializer(CacheEntry.serializer()),
                    f.readText()
                )
                else emptyList()
            }.getOrDefault(emptyList())
        }
        val nowMs = now()
        items.forEach { entry ->
            if (entry.schemaVersion != CACHE_SCHEMA || entry.key.isBlank()) return@forEach
            // No mapping here: completeness is stored on the row, so the first
            // lookup after startup does not parse every raw product under the lock.
            if (!entry.expired(nowMs)) mem[entry.key] = entry
        }
        evictOverflow()
    }

    /** Called while [mutex] is held: the snapshot and the file write stay together. */
    private suspend fun persistPayload() {
        val f = cacheFile ?: return
        val payload = json.encodeToString(ListSerializer(CacheEntry.serializer()), mem.values.toList())
        withContext(Dispatchers.IO) {
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(payload)
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            }
        }
    }

    private fun cacheKey(barcode: String, lang: String): String = "$lang|$barcode"

    private fun productFields(lang: String): String {
        val safe = lang.trim().lowercase(Locale.ROOT)
        val localized = if (safe.length in 2..3 && safe != "und") {
            ",product_name_$safe,ingredients_text_$safe"
        } else {
            ""
        }
        return BASE_FIELDS + localized
    }

    companion object {
        /** Full v3 projection: enough for logging, portions, scores and honest caveats. */
        private const val BASE_FIELDS =
            "code,product_name,brands,quantity,product_quantity,product_quantity_unit," +
                "serving_size,serving_quantity,serving_quantity_unit,nutriments,nutrition," +
                "nutriscore_grade,nova_group,nutrient_levels," +
                "allergens,allergens_tags,traces_tags,additives_tags,ingredients_text," +
                "completeness,data_quality_bugs_tags,data_quality_errors_tags," +
                "data_quality_warnings_tags,last_modified_t,unique_scans_n,obsolete," +
                "image_front_url,image_front_small_url,image_nutrition_url"

        /** Fields the Search-a-licious index actually carries (see its config). */
        private const val SEARCH_FIELDS =
            "code,product_name,brands,quantity,product_quantity,product_quantity_unit," +
                "serving_size,serving_quantity,serving_quantity_unit," +
                "nutriments,nutriscore_grade,nova_group,nutrient_levels," +
                "allergens,traces,additives,obsolete,data_quality_errors_tags," +
                "data_quality_bugs_tags,data_quality_warnings,completeness," +
                "unique_scans_n,last_modified_t,ingredients_text," +
                "image_front_url,image_front_small_url"

        private const val MEM_MAX = 64
        /** Query result sets kept in memory; each is at most 100 rows. */
        private const val SEARCH_MEM_MAX = 8
        /** How long a query result set stays valid: OFF data evolves, minutes is enough. */
        private const val SEARCH_TTL_MS = 5L * 60 * 1000
        private const val FOUND_TTL_MS = 30L * 24 * 60 * 60 * 1000
        private const val COMPLETE_TTL_MS = 180L * 24 * 60 * 60 * 1000
        private const val NOT_FOUND_TTL_MS = 6L * 60 * 60 * 1000
        /** Dated products are checked weekly, strictly inside the short TTL, so a
         *  thin record can be revalidated with the stale-row fallback before it
         *  hard-expires at [FOUND_TTL_MS]. */
        private const val REVALIDATE_MS = 7L * 24 * 60 * 60 * 1000

        /** One request carries a screenful and a meaningful reranking pool. */
        private const val SEARCH_FETCH_SIZE = 50
        /** UI default: show the whole fetched page. */
        private const val SEARCH_PAGE_SIZE = 50

        /** Bump when the CACHE ROW SHAPE changes. Mapped-field changes no longer
         *  invalidate the cache: the row keeps the raw product and re-maps on read. */
        private const val CACHE_SCHEMA = 4

        /** One process-wide client with explicit timeouts, shared by every lookup. */
        private val sharedClient by lazy {
            HttpClient(OkHttp) {
                expectSuccess = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 10_000
                    requestTimeoutMillis = 20_000
                    socketTimeoutMillis = 20_000
                }
            }
        }
    }
}
