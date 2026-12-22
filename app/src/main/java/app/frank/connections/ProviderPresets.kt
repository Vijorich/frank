package app.frank.connections

import androidx.annotation.StringRes
import app.frank.R

/**
 * One-tap entry for the Add-provider screen: a friendly label plus the wire
 * kind and base URL the connection needs, so a BYOM user never has to know an
 * endpoint by heart. The list is deliberately the handful of providers that
 * cover the product's needs; anything else (a gateway, a reseller, a
 * self-hosted server, including one on this device) is added by picking the
 * matching preset and replacing its base URL. A loopback server runs keyless
 * over plain http; a server across the LAN needs its own https:// URL, since
 * plain http is allowed only on loopback.
 */
data class ProviderPreset(
    @StringRes val labelRes: Int,
    val kind: ProviderKind,
    val baseUrl: String,
    /** Earlier preset URLs that still resolve to this vendor label. */
    val legacyBaseUrls: List<String> = emptyList(),
)

object ProviderPresets {
    val all: List<ProviderPreset> = listOf(
        ProviderPreset(R.string.preset_openai, ProviderKind.OPENAI_COMPAT, "https://api.openai.com/v1"),
        ProviderPreset(R.string.preset_anthropic, ProviderKind.ANTHROPIC_COMPAT, "https://api.anthropic.com/v1/"),
        ProviderPreset(R.string.preset_google_gemini, ProviderKind.GEMINI_COMPAT, "https://generativelanguage.googleapis.com/v1beta"),
        ProviderPreset(R.string.preset_openrouter, ProviderKind.OPENAI_COMPAT, "https://openrouter.ai/api/v1"),
        ProviderPreset(
            R.string.preset_deepseek,
            ProviderKind.OPENAI_COMPAT,
            "https://api.deepseek.com",
            legacyBaseUrls = listOf("https://api.deepseek.com/v1"),
        ),
    )

    private fun normalize(url: String): String = url.trim().trimEnd('/')

    /**
     * The preset a (kind, base URL) pair still names, or null once the URL was
     * edited away from every preset. Whitespace and a trailing slash are ignored
     * so the lookup matches validation/saving and legacy preset endpoints.
     */
    fun find(kind: ProviderKind, baseUrl: String?): ProviderPreset? {
        val url = baseUrl?.let(::normalize)?.takeIf { it.isNotEmpty() } ?: return null
        return all.firstOrNull { preset ->
            preset.kind == kind && (
                normalize(preset.baseUrl) == url ||
                    preset.legacyBaseUrls.any { normalize(it) == url }
                )
        }
    }
}

/**
 * One entry of the Add-provider selector: either a preset's wire kind + URL or
 * a bare kind choice whose URL follows [ProviderKind.defaultBaseUrl]. Equality
 * is value-based, so a picked preset stays selected in the menu until the URL
 * is edited away from it.
 */
data class ProviderChoice(val kind: ProviderKind, val baseUrl: String? = null) {
    val resolvedBaseUrl: String get() = baseUrl ?: kind.defaultBaseUrl.orEmpty()
}
