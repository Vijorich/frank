package app.frank.connections

enum class ProviderKind(val defaultBaseUrl: String?) {
    OPENAI_COMPAT("https://api.openai.com/v1"),
    ANTHROPIC_COMPAT("https://api.anthropic.com/v1/"),
    GEMINI_COMPAT("https://generativelanguage.googleapis.com/v1beta"),
}
