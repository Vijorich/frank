package app.frank.models

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.NumberFormat
import java.util.Locale

/**
 * Rough public list prices (USD per 1M tokens) keyed by model-id prefix, most
 * specific first. The point is an order-of-magnitude trust signal ("this chat
 * costs cents"), not a bill: providers change prices, gateways discount, and a
 * chat that switched models mid-way is charged here at the currently selected
 * model's price. Everything rendered from this table is labelled an estimate.
 */
object ModelPrices {

    data class Price(
        val input: Double,
        val output: Double,
        val cachedRead: Double? = null,
        val cacheWrite: Double? = null,
    )

    private val table: List<Pair<String, Price>> = listOf(
        // OpenAI (current flagship families first: first prefix match wins).
        "gpt-5.6-sol" to Price(input = 4.00, output = 20.00, cachedRead = 0.40),
        "gpt-5.5" to Price(input = 5.00, output = 30.00, cachedRead = 0.50),
        "gpt-5.4-mini" to Price(input = 0.75, output = 4.50, cachedRead = 0.075),
        "gpt-5.4" to Price(input = 2.50, output = 15.00, cachedRead = 0.25),
        "gpt-5.2" to Price(input = 1.75, output = 14.00, cachedRead = 0.175),
        "gpt-5-mini" to Price(input = 0.25, output = 2.00, cachedRead = 0.025),
        "gpt-4o-mini" to Price(input = 0.15, output = 0.60, cachedRead = 0.075),
        "gpt-4.1-mini" to Price(input = 0.40, output = 1.60, cachedRead = 0.10),
        "gpt-4.1" to Price(input = 2.00, output = 8.00, cachedRead = 0.50),
        "gpt-4o" to Price(input = 2.50, output = 10.00, cachedRead = 1.25),
        "gpt-5" to Price(input = 1.25, output = 10.00, cachedRead = 0.125),
        "chatgpt-4o" to Price(input = 2.50, output = 10.00, cachedRead = 1.25),
        "o4-mini" to Price(input = 1.10, output = 4.40, cachedRead = 0.275),
        "o3-mini" to Price(input = 1.10, output = 4.40, cachedRead = 0.55),
        "o3" to Price(input = 2.00, output = 8.00, cachedRead = 0.50),
        "o1" to Price(input = 15.00, output = 60.00, cachedRead = 7.50),
        // Anthropic.
        "claude-opus-5.5" to Price(input = 4.00, output = 20.00, cachedRead = 0.20, cacheWrite = 5.00),
        "claude-sonnet-5.5" to Price(input = 2.00, output = 10.00, cachedRead = 0.10, cacheWrite = 2.50),
        "claude-haiku-5.5" to Price(input = 0.10, output = 0.50),
        "claude-opus-4" to Price(input = 15.00, output = 75.00, cachedRead = 1.50, cacheWrite = 18.75),
        "claude-sonnet-4" to Price(input = 3.00, output = 15.00, cachedRead = 0.30, cacheWrite = 3.75),
        "claude-haiku-4" to Price(input = 1.00, output = 5.00, cachedRead = 0.10, cacheWrite = 1.25),
        "claude-3-7-sonnet" to Price(input = 3.00, output = 15.00, cachedRead = 0.30, cacheWrite = 3.75),
        "claude-3-5-haiku" to Price(input = 0.80, output = 4.00, cachedRead = 0.08),
        "claude-3-5-sonnet" to Price(input = 3.00, output = 15.00, cachedRead = 0.30),
        // Google Gemini.
        "gemini-4-carbon" to Price(input = 4.00, output = 20.00, cachedRead = 0.20),
        "gemini-4-neon" to Price(input = 3.00, output = 15.00, cachedRead = 0.15),
        "gemini-4-hydrogen" to Price(input = 1.50, output = 7.50, cachedRead = 0.075),
        "gemini-3.8-flash" to Price(input = 0.75, output = 3.75, cachedRead = 0.075),
        "gemini-3.1-pro" to Price(input = 2.00, output = 12.00, cachedRead = 0.20),
        "gemini-3.1-flash-lite" to Price(input = 0.25, output = 1.50, cachedRead = 0.025),
        "gemini-2.5-pro" to Price(input = 1.25, output = 10.00, cachedRead = 0.31),
        "gemini-2.5-flash" to Price(input = 0.30, output = 2.50, cachedRead = 0.075),
        "gemini-2.0-flash" to Price(input = 0.10, output = 0.40, cachedRead = 0.025),
        // DeepSeek (peak rates; off-peak is half).
        "deepseek-v4-pro" to Price(input = 1.32, output = 3.96, cachedRead = 0.044),
        "deepseek-v4-flash" to Price(input = 0.30, output = 1.20, cachedRead = 0.006),
        "deepseek-flash" to Price(input = 0.30, output = 1.20, cachedRead = 0.006),
        "deepseek-chat" to Price(input = 0.27, output = 1.10, cachedRead = 0.07),
        "deepseek-reasoner" to Price(input = 0.55, output = 2.19, cachedRead = 0.14),
    )

    /** First prefix match wins; null when the family is unknown (no estimate shown). */
    fun forModel(modelId: String): Price? {
        val id = modelId.lowercase()
        return table.firstOrNull { (prefix, _) -> id.startsWith(prefix) }?.second
    }

    /** Summed session cost in USD over per-message usage, or null when unpriced. */
    fun sessionCostUsd(
        modelId: String,
        usages: List<Usage4>,
    ): Double? {
        val price = forModel(modelId) ?: return null
        var cost = 0.0
        for (u in usages) {
            cost += u.inputTokens * price.input / 1_000_000
            cost += u.outputTokens * price.output / 1_000_000
            price.cachedRead?.let { cost += u.cachedReadTokens * it / 1_000_000 }
            price.cacheWrite?.let { cost += u.cacheWriteTokens * it / 1_000_000 }
        }
        return cost
    }

    /**
     * The bare localized amount for [cost] in [locale]'s digits and decimal
     * separator — no currency sign, which the copy template around it supplies.
     * Four fraction digits under a dollar ("0.0123"), two from a dollar up
     * ("1.05"): the resolution an estimate deserves. Rounds half-up and keeps
     * grouping, so a large session reads "1,234.50".
     *
     * [cost] must be finite and non-negative; the context sheet only formats a
     * positively-valued estimate.
     */
    fun formatUsd(cost: Double, locale: Locale): String {
        val places = if (cost < 1.0) 4 else 2
        val amount = BigDecimal.valueOf(cost).setScale(places, RoundingMode.HALF_UP)
        val format = NumberFormat.getNumberInstance(locale) as DecimalFormat
        format.roundingMode = RoundingMode.HALF_UP
        format.isGroupingUsed = true
        format.minimumFractionDigits = places
        format.maximumFractionDigits = places
        return format.format(amount)
    }

    /** The four persisted billing classes, so chat types stay out of this package. */
    interface Usage4 {
        val inputTokens: Int
        val cachedReadTokens: Int
        val cacheWriteTokens: Int
        val outputTokens: Int
    }
}
