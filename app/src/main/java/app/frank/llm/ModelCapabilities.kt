package app.frank.llm

/**
 * Best-effort capability flags for a model id. The /models endpoints Frank reads do
 * not advertise modalities, so this is a heuristic over known text-only families —
 * multimodal is the default, because most current chat models accept images and a
 * false "no vision" would take a working feature away. Callers must present the
 * result as a warning, never as a fact (the provider's own 400 stays the truth).
 */
object ModelCapabilities {

    /** Lowercase substrings of model ids from families with no image input. */
    private val TEXT_ONLY_PATTERNS = listOf(
        "gpt-3.5",
        "o1-mini",
        "o3-mini",
        "deepseek-chat",
        "deepseek-reasoner",
        "deepseek-v3",
        "deepseek-r1",
        // Current DeepSeek lineup: v4-pro has no image input; deepseek-flash does.
        "deepseek-v4-pro",
        "mixtral",
        "mistral-small",
        "mistral-large",
        "mistral-medium",
        "ministral",
        "codestral",
    )

    fun likelyTextOnly(modelId: String): Boolean {
        val id = modelId.lowercase()
        if (id.contains("vision") || id.contains("-vl") || id.contains("omni") ||
            id.contains("pixtral") || id.contains("gemma3") || id.startsWith("gemini-")
        ) return false
        if (id.startsWith("llama")) {
            // Llama is text-only unless the id says otherwise (…-vision, llama-4 …).
            return !id.contains("vision") && !id.startsWith("llama-4")
        }
        if (id.startsWith("qwen")) return !id.contains("vl") && !id.contains("omni")
        return TEXT_ONLY_PATTERNS.any { id.contains(it) }
    }
}
