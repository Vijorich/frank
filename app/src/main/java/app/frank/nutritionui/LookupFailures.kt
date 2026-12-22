package app.frank.nutritionui

import app.frank.R
import app.frank.nutrition.off.OffApi

/** A failed Open Food Facts lookup, split by what the user should do next. Both
 *  the barcode snackbar and the search surface's error line read their copy from
 *  here, so the same thrown cause never tells two stories. */
internal enum class LookupFailure(val messageRes: Int) {
    /** Offline, timeout and every untyped cause: the request got no answer. */
    Offline(R.string.food_search_failed),
    RateLimited(R.string.food_search_rate_limited),

    /** An answer arrived but could not be read; a retry would fail the same way. */
    Malformed(R.string.food_search_malformed),

    /** The server (or a proxy) is down: waiting helps, a retry right now does not. */
    Server(R.string.food_search_server),

    /** A 4xx other than 429: the request itself was refused, not the connection. */
    Rejected(R.string.food_search_rejected),
}

/** The one mapping from a lookup failure to its kind. [OffApi.Failure] is the
 *  single OFF failure type, so this is the only place the UI classifies one. */
internal fun lookupFailureOf(t: Throwable): LookupFailure = when (t) {
    is OffApi.Failure.RateLimited -> LookupFailure.RateLimited
    is OffApi.Failure.Malformed -> LookupFailure.Malformed
    is OffApi.Failure.Http ->
        if (t.code >= 500) LookupFailure.Server else LookupFailure.Rejected
    else -> LookupFailure.Offline
}
