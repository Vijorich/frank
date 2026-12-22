package app.frank.providers

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderPresets

@Composable
fun ProviderKind.displayName(): String = when (this) {
    ProviderKind.OPENAI_COMPAT -> stringResource(R.string.provider_kind_openai_compat)
    ProviderKind.ANTHROPIC_COMPAT -> stringResource(R.string.provider_kind_anthropic_compat)
    ProviderKind.GEMINI_COMPAT -> stringResource(R.string.provider_kind_gemini_compat)
}

/**
 * The form/list label for a (kind, base URL) pair: the vendor preset's friendly
 * name (OpenAI, Anthropic, DeepSeek…) while the URL still matches one, otherwise
 * the wire-kind label the custom endpoint is spoken as (OpenAI-compatible…).
 */
@Composable
fun providerChoiceLabel(kind: ProviderKind, baseUrl: String?): String {
    val preset = ProviderPresets.find(kind, baseUrl)
    return if (preset != null) stringResource(preset.labelRes) else kind.displayName()
}
