package app.frank.chatvm

import app.frank.llm.ChatEvent
import timber.log.Timber

/**
 * Turn-scoped stream accounting: billed-token totals across the turn's rounds, the
 * per-round usage log, and the estimate fallback for streams that never report
 * input-side usage.
 */
internal class StreamAccounting(private val model: String) {

    /** Billed tokens accumulated across this turn's rounds. */
    var turnTokens = 0L
        private set

    /** Records one round's usage. Billing telemetry per round: actual input/output
     *  tokens split by price class. Cheap to log; the validation hook for cache
     *  changes. */
    fun recordUsage(usage: ChatEvent.Usage?) {
        if (usage == null) return
        turnTokens += (usage.inputTokens ?: 0).toLong() + (usage.cachedReadTokens ?: 0).toLong() +
            (usage.cacheWriteTokens ?: 0).toLong() + (usage.outputTokens ?: 0).toLong()
        Timber.i(
            "llm usage %s: in=%d cached=%d write=%d out=%d",
            model,
            usage.inputTokens ?: 0,
            usage.cachedReadTokens ?: 0,
            usage.cacheWriteTokens ?: 0,
            usage.outputTokens ?: 0,
        )
    }

    /** No input-side usage landed (streams without stream_options, gateway retries,
     *  total_tokens-only servers): spent-only accounting would never trip — bill the
     *  round's pre-flight estimate so the ceiling stays engaged. Input-only on
     *  purpose, like the estimate itself. */
    fun recordMissingInputEstimate(roundEstimate: Long) {
        turnTokens += roundEstimate
        Timber.w(
            "llm usage %s: no input tokens reported; billing the %d-token estimate",
            model,
            roundEstimate
        )
    }
}

/** Later usage events overwrite the fields they carry: Anthropic splits input
 *  (message_start) and output (message_delta) across events, while some
 *  OpenAI-compatible servers attach cumulative usage to every chunk — summing
 *  would double-count both. */
internal fun ChatEvent.Usage?.merge(next: ChatEvent.Usage): ChatEvent.Usage =
    ChatEvent.Usage(
        inputTokens = next.inputTokens ?: this?.inputTokens,
        cachedReadTokens = next.cachedReadTokens ?: this?.cachedReadTokens,
        cacheWriteTokens = next.cacheWriteTokens ?: this?.cacheWriteTokens,
        outputTokens = next.outputTokens ?: this?.outputTokens,
    )
