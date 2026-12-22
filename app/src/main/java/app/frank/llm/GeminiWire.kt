package app.frank.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Google's documented bypass value: a model turn whose function calls cannot carry a
 *  real signature (history stored before signatures were captured, or a turn another
 *  provider produced before a mid-turn model switch) must still name one, or Gemini 3
 *  rejects the whole request with 400 "missing a thought_signature". */
private const val SKIP_THOUGHT_SIGNATURE = "skip_thought_signature_validator"

/**
 * Builds the `:streamGenerateContent?alt=sse` body for a request in the app's
 * OpenAI-shaped [ChatCompletionRequest]: the model rides in the URL (the caller
 * builds it from `req.model`), the system message becomes `systemInstruction`,
 * tool results become `functionResponse` parts on user turns, and tool parameter
 * schemas are converted to the uppercase-type subset Gemini accepts.
 */
fun toGeminiJson(req: ChatCompletionRequest): String {
    val conversation = ProviderTurns.normalize(req)

    val body = buildJsonObject {
        conversation.system?.let { system ->
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray { add(buildJsonObject { put("text", JsonPrimitive(system)) }) }
                    )
                }
            )
        }

        put("contents", buildJsonArray {
            conversation.turns.forEach { add(geminiContent(it)) }
        })

        if (!req.tools.isNullOrEmpty()) {
            put("tools", buildJsonArray {
                add(buildJsonObject {
                    put("functionDeclarations", buildJsonArray {
                        req.tools.forEach { tool ->
                            add(buildJsonObject {
                                put("name", JsonPrimitive(tool.function.name))
                                put("description", JsonPrimitive(tool.function.description))
                                put("parameters", geminiSchema(tool.function.parameters))
                            })
                        }
                    })
                })
            })
            geminiToolConfig(parseToolChoice(req.toolChoice))?.let { put("toolConfig", it) }
        }

        put(
            "generationConfig",
            buildJsonObject {
                req.temperature?.let { put("temperature", JsonPrimitive(it)) }
                put("maxOutputTokens", JsonPrimitive(req.maxTokens ?: DEFAULT_OUTPUT_TOKENS))
            }
        )
    }
    return Json.encodeToString(JsonObject.serializer(), body)
}

private fun geminiContent(turn: ProviderTurn): JsonObject = buildJsonObject {
    put("role", JsonPrimitive(if (turn.role == "assistant") "model" else "user"))
    put("parts", geminiParts(turn.parts))
}

private fun geminiParts(parts: List<ProviderPart>): JsonArray = buildJsonArray {
    val calls = parts.filterIsInstance<ProviderPart.ToolUse>()
    // Gemini 3 signs the first call of a parallel batch and 400s the turn when a
    // call of the current turn comes back unsigned. Echo the captured signature
    // on its own part; a turn that has none gets the bypass sentinel on its first
    // call, which is where a real parallel-batch signature sits.
    val unsignedTurn = calls.none { it.thoughtSignature != null }
    var callIndex = 0
    parts.forEach { part ->
        when (part) {
            is ProviderPart.Text ->
                add(buildJsonObject { put("text", JsonPrimitive(part.text)) })

            is ProviderPart.Thinking -> Unit

            is ProviderPart.Image -> add(geminiImagePart(part.dataUrl))

            is ProviderPart.ToolResult -> add(geminiToolResponsePart(part))

            is ProviderPart.ToolUse -> {
                add(buildJsonObject {
                    put(
                        "functionCall",
                        buildJsonObject {
                            put("name", JsonPrimitive(part.name))
                            put(
                                "args",
                                runCatching { Json.parseToJsonElement(part.arguments) }
                                    .getOrDefault(JsonObject(emptyMap()))
                            )
                        }
                    )
                    val signature = part.thoughtSignature
                        ?: SKIP_THOUGHT_SIGNATURE.takeIf { unsignedTurn && callIndex == 0 }
                    if (signature != null) put("thoughtSignature", JsonPrimitive(signature))
                })
                callIndex++
            }
        }
    }
}

private fun geminiToolResponsePart(result: ProviderPart.ToolResult): JsonObject {
    // The API requires a response OBJECT: keep parsed objects/arrays, wrap
    // everything else (plain text, unparseable) under a "result" key.
    val response = when (val parsed = runCatching { Json.parseToJsonElement(result.text) }
        .getOrNull()) {
        is JsonObject, is JsonArray -> parsed
        else -> buildJsonObject { put("result", JsonPrimitive(result.text)) }
    }
    return buildJsonObject {
        put(
            "functionResponse",
            buildJsonObject {
                put("name", JsonPrimitive(result.name ?: result.toolUseId))
                put("response", response)
            }
        )
    }
}

private fun geminiImagePart(dataUrl: String): JsonObject =
    when (val image = parseDataImage(dataUrl, "Gemini")) {
        is DataImage.Base64 -> buildJsonObject {
            put(
                "inlineData",
                buildJsonObject {
                    put("mimeType", JsonPrimitive(image.mediaType))
                    put("data", JsonPrimitive(image.data))
                }
            )
        }

        is DataImage.Omitted -> buildJsonObject { put("text", JsonPrimitive(image.text)) }
    }

/** Maps the neutral tool_choice onto Gemini's functionCallingConfig modes. */
private fun geminiToolConfig(choice: ToolChoice): JsonObject? = when (choice) {
    // An unsupplied choice means "call them if you want": the API's own default.
    ToolChoice.Absent, ToolChoice.Auto -> geminiAutoToolConfig()

    ToolChoice.Required -> buildJsonObject {
        put("functionCallingConfig", buildJsonObject { put("mode", JsonPrimitive("ANY")) })
    }

    // A nameless function choice cannot name an allowed function, so it falls back to
    // AUTO the way an unsupplied one does.
    is ToolChoice.Function -> choice.name?.let { name ->
        buildJsonObject {
            put(
                "functionCallingConfig",
                buildJsonObject {
                    put("mode", JsonPrimitive("ANY"))
                    put("allowedFunctionNames", buildJsonArray { add(JsonPrimitive(name)) })
                }
            )
        }
    } ?: geminiAutoToolConfig()

    ToolChoice.None -> null
}

private fun geminiAutoToolConfig(): JsonObject = buildJsonObject {
    put("functionCallingConfig", buildJsonObject { put("mode", JsonPrimitive("AUTO")) })
}

/**
 * Converts a JSON-Schema tool parameter object to the subset Gemini accepts: uppercase
 * type names, and only the keys it understands. A nullable type union
 * (`"type": ["number", "null"]`) collapses to its non-null member with
 * `nullable: true`, and a `JsonNull` enum member becomes `nullable: true`.
 */
internal fun geminiSchema(schema: JsonElement): JsonElement = when (schema) {
    is JsonObject -> {
        val converted = LinkedHashMap<String, JsonElement>()
        // A null member in the type union or in the enum is the schema's only
        // nullability signal Gemini understands: it wins over a `nullable` key.
        var nullable = false
        for ((key, value) in schema) {
            when (key) {
                "type" -> {
                    val names = typeUnionNames(value)
                    val chosen = names.firstOrNull { !it.equals("null", ignoreCase = true) }
                        ?: names.firstOrNull()
                    nullable = nullable || names.any { it.equals("null", ignoreCase = true) }
                    converted[key] = JsonPrimitive(geminiTypeName(chosen))
                }

                // properties is a map of parameter name -> schema: its keys are
                // arbitrary, only the values convert.
                "properties" -> converted[key] = JsonObject(
                    (value as? JsonObject)?.entries?.associate { (name, prop) ->
                        name to geminiSchema(prop)
                    } ?: emptyMap()
                )

                "items" -> converted[key] = geminiSchema(value)
                // Gemini enum members must be values of the scalar type, so a
                // JSON null member is dropped and becomes nullable instead.
                "enum" -> {
                    val members = value as? JsonArray
                    if (members == null) {
                        converted[key] = value
                    } else {
                        val values = members.filter { it !is JsonNull }
                        nullable = nullable || values.size != members.size
                        converted[key] = JsonArray(values)
                    }
                }

                "required", "description", "format", "minimum", "maximum", "maxItems" ->
                    converted[key] = value

                "nullable" -> converted[key] = value

                // Dropped rather than rejected, because one unsupported keyword
                // 400s the whole turn: exclusiveMinimum/exclusiveMaximum (Gemini's
                // OpenAPI subset carries only the plain bounds), $schema/$id/$defs,
                // additionalProperties, and any other JSON-Schema keyword the
                // app's builders do not emit today.
                else -> Unit
            }
        }
        if (nullable) converted["nullable"] = JsonPrimitive(true)
        JsonObject(converted)
    }

    is JsonArray -> JsonArray(schema.map { geminiSchema(it) })
    else -> schema
}

/** The string members of a `type` value: either a bare name or a union array. */
private fun typeUnionNames(value: JsonElement): List<String> = when (value) {
    is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe() }
    is JsonPrimitive -> listOfNotNull(value.contentOrNullSafe())
    else -> emptyList()
}

private fun JsonPrimitive.contentOrNullSafe(): String? =
    if (isString) content else null

private fun geminiTypeName(name: String?): String = when (name?.lowercase()) {
    "string" -> "STRING"
    "integer" -> "INTEGER"
    "number" -> "NUMBER"
    "boolean" -> "BOOLEAN"
    "array" -> "ARRAY"
    "object" -> "OBJECT"
    "null" -> "NULL"
    else -> name ?: "STRING"
}

/**
 * Reduces `:streamGenerateContent?alt=sse` data lines to [ChatEvent]s. Function
 * calls arrive complete (the API streams no argument deltas); thought parts are
 * text parts flagged `thought: true`, and a thinking model's `thoughtSignature`
 * is captured per call so the next request can echo it back. A chunk carrying
 * `finishReason` is the last one — a stream that ends without it surfaced as an
 * error, not a Done.
 */
internal fun geminiEvents(events: Flow<String?>): Flow<ChatEvent> = flow {
    val content = StringBuilder()
    val reasoning = StringBuilder()
    val toolCalls = mutableListOf<ToolCall>()
    var toolIndex = 0
    var pendingSignature: String? = null
    var finishReason: String? = null
    var sawEvent = false
    var stopped = false
    events.takeWhile { !stopped }.collect { data ->
        if (data == null) return@collect
        sawEvent = true
        val obj = runCatching {
            LlmClient.json.parseToJsonElement(data) as? JsonObject
        }.getOrNull() ?: return@collect

        val err = obj["error"] as? JsonObject
        if (err != null) {
            stopped = true
            emit(
                ChatEvent.Error(
                    ProviderErrorKind.PROVIDER,
                    err["message"]?.jsonPrimitive?.content ?: "",
                )
            )
            return@collect
        }
        val candidate = (obj["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return@collect
        val parts = (candidate["content"] as? JsonObject)?.get("parts") as? JsonArray
        parts?.forEach { partEl ->
            val part = partEl as? JsonObject ?: return@forEach
            // A signature can ride its own part (a thought part before the call, or a
            // chunk trailing it) instead of the functionCall part: hold it for the call
            // it belongs to.
            part["thoughtSignature"]?.jsonPrimitive?.content?.let { pendingSignature = it }
            val text = part["text"]?.jsonPrimitive?.content
            if (text != null) {
                if (part["thought"]?.jsonPrimitive?.content == "true") {
                    reasoning.append(text)
                    emit(ChatEvent.Reasoning(text))
                } else {
                    content.append(text)
                    emit(ChatEvent.Token(text))
                }
                return@forEach
            }
            val call = part["functionCall"] as? JsonObject ?: return@forEach
            val name = call["name"]?.jsonPrimitive?.content ?: return@forEach
            val signature = pendingSignature.also { pendingSignature = null }
            toolCalls += ToolCall(
                id = "gemini_call_${toolIndex++}",
                type = "function",
                function = FunctionCall(name, call["args"]?.toString() ?: "{}", signature),
            )
            emit(ChatEvent.ToolCallDelta(name))
        }

        // Usage rides on the same final chunk as the finish reason: emit it between
        // the streamed tokens and the terminal Done, matching the OpenAI ordering.
        geminiUsage(obj["usageMetadata"] as? JsonObject)?.let { emit(it) }

        candidate["finishReason"]?.jsonPrimitive?.content?.let { raw ->
            stopped = true
            // A signature that arrived after every call belongs to the unsigned batch.
            pendingSignature?.let { sig ->
                if (toolCalls.isNotEmpty() && toolCalls.none { it.function.thoughtSignature != null }) {
                    toolCalls[0] = toolCalls[0].copy(
                        function = toolCalls[0].function.copy(thoughtSignature = sig)
                    )
                }
            }
            val stop = when {
                toolCalls.isNotEmpty() -> "tool_calls"
                raw == "STOP" -> "stop"
                raw == "MAX_TOKENS" -> "length"
                else -> raw.lowercase()
            }
            finishReason = stop
            emit(
                ChatEvent.Done(
                    content = content.toString(),
                    toolCalls = toolCalls.toList(),
                    finishReason = stop,
                    reasoning = reasoning.toString(),
                )
            )
        }
    }
    // stopped means a terminal event was already delivered (a finish reason or a
    // mid-stream error frame); what is left is the EOF-without-completion path.
    if (!stopped) {
        terminalOrError(sawEvent, finishReason)?.let { emit(it) }
    }
}

/** usageMetadata: promptTokenCount / candidatesTokenCount / cachedContentTokenCount /
 *  thoughtsTokenCount. Thoughts bill as output, so they are folded into it. */
private fun geminiUsage(usage: JsonObject?): ChatEvent.Usage? {
    if (usage == null) return null
    val input = usage["promptTokenCount"]?.jsonPrimitive?.intOrNull
    val cached = usage["cachedContentTokenCount"]?.jsonPrimitive?.intOrNull
    val output = usage["candidatesTokenCount"]?.jsonPrimitive?.intOrNull
    val thoughts = usage["thoughtsTokenCount"]?.jsonPrimitive?.intOrNull
    val event = ChatEvent.Usage(
        inputTokens = input,
        cachedReadTokens = cached,
        cacheWriteTokens = null,
        outputTokens = when {
            output == null && thoughts == null -> null
            else -> (output ?: 0) + (thoughts ?: 0)
        },
    )
    val empty = event.inputTokens == null && event.cachedReadTokens == null &&
        event.cacheWriteTokens == null && event.outputTokens == null
    return event.takeUnless { empty }
}
