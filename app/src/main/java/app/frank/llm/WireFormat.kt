package app.frank.llm

import app.frank.tools.ToolSchemas
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

internal const val ANTHROPIC_VERSION = "2023-06-01"

fun toAnthropicJson(req: ChatCompletionRequest): String {
    val conversation = ProviderTurns.normalize(req)

    val body = buildJsonObject {
        put("model", JsonPrimitive(req.model))
        put("max_tokens", JsonPrimitive(req.maxTokens ?: DEFAULT_OUTPUT_TOKENS))
        put("stream", JsonPrimitive(true))
        req.temperature?.let { put("temperature", JsonPrimitive(it)) }
        anthropicToolChoice(parseToolChoice(req.toolChoice))?.let { put("tool_choice", it) }

        conversation.system?.let { system ->
            put("system", buildJsonArray { add(cachedTextBlock(system)) })
        }

        put("messages", buildJsonArray {
            conversation.turns.forEachIndexed { index, turn ->
                add(anthropicTurn(turn, cache = index == conversation.turns.lastIndex))
            }
        })

        val tools = req.tools
        if (!tools.isNullOrEmpty()) {
            put("tools", buildJsonArray {
                tools.forEachIndexed { index, tool ->
                    add(buildJsonObject {
                        put("name", JsonPrimitive(tool.function.name))
                        put("description", JsonPrimitive(tool.function.description))
                        put("input_schema", tool.function.parameters)
                        // Breakpoint on the last tool caches all tool definitions: they
                        // are large, deterministic and sent on every request.
                        if (index == tools.lastIndex) put("cache_control", ephemeralCacheControl())
                    })
                }
            })
        }
    }
    return Json.encodeToString(JsonObject.serializer(), body)
}

private fun anthropicTurn(turn: ProviderTurn, cache: Boolean = false): JsonObject = buildJsonObject {
    put("role", JsonPrimitive(turn.role))
    if (turn.plainText && !cache) {
        // A bare-string turn keeps the scalar form: Anthropic accepts a string or blocks,
        // and the shorter form is what the app has always sent for plain prose.
        put("content", JsonPrimitive((turn.parts.single() as ProviderPart.Text).text))
    } else {
        put("content", buildJsonArray {
            if (turn.plainText) {
                val text = (turn.parts.single() as ProviderPart.Text).text
                add(if (cache) cachedTextBlock(text) else textBlock(text))
            } else {
                val blocks = turn.parts.flatMap(::anthropicBlocks)
                blocks.forEachIndexed { index, block ->
                    // A breakpoint on the last block of the latest turn lets the next
                    // request reuse the whole conversation prefix at cache-read price.
                    add(if (cache && index == blocks.lastIndex) block.withCacheControl() else block)
                }
            }
        })
    }
}

private fun JsonObject.withCacheControl(): JsonObject =
    JsonObject(this + ("cache_control" to ephemeralCacheControl()))

private fun anthropicBlocks(part: ProviderPart): List<JsonObject> = when (part) {
    is ProviderPart.Text -> listOf(textBlock(part.text))

    is ProviderPart.Thinking -> part.blocks.map(::anthropicThinkingBlock)

    is ProviderPart.ToolUse -> listOf(
        buildJsonObject {
            put("type", JsonPrimitive("tool_use"))
            put("id", JsonPrimitive(part.id))
            put("name", JsonPrimitive(part.name))
            put("input", runCatching { Json.parseToJsonElement(part.arguments) }
                .getOrDefault(JsonObject(emptyMap())))
        }
    )

    is ProviderPart.ToolResult -> listOf(toolResultBlock(part))

    is ProviderPart.Image -> listOf(
        when (val image = parseDataImage(part.dataUrl, "Anthropic")) {
            is DataImage.Base64 -> buildJsonObject {
                put("type", JsonPrimitive("image"))
                put("source", buildJsonObject {
                    put("type", JsonPrimitive("base64"))
                    put("media_type", JsonPrimitive(image.mediaType))
                    put("data", JsonPrimitive(image.data))
                })
            }

            is DataImage.Omitted -> textBlock(image.text)
        }
    )
}

private fun anthropicThinkingBlock(block: ThinkingBlock): JsonObject = when (block.type) {
    "redacted_thinking" -> buildJsonObject {
        put("type", JsonPrimitive("redacted_thinking"))
        put("data", JsonPrimitive(block.data.orEmpty()))
    }

    else -> buildJsonObject {
        put("type", JsonPrimitive("thinking"))
        put("thinking", JsonPrimitive(block.thinking.orEmpty()))
        put("signature", JsonPrimitive(block.signature.orEmpty()))
    }
}

private fun textBlock(text: String): JsonObject = buildJsonObject {
    put("type", JsonPrimitive("text"))
    put("text", JsonPrimitive(text))
}

private fun toolResultBlock(result: ProviderPart.ToolResult): JsonObject = buildJsonObject {
    put("type", JsonPrimitive("tool_result"))
    put("tool_use_id", JsonPrimitive(result.toolUseId))
    put("content", JsonPrimitive(result.text))
    // Anthropic's structural failure flag. Every failure result carries
    // ToolSchemas.ERROR_PREFIX (the dispatch funnel and MessageMapper guarantee it), so
    // deriving the flag from the prefix keeps is_error in step with what the model
    // reads instead of being a second, separately-maintained signal.
    if (result.text.startsWith(ToolSchemas.ERROR_PREFIX)) put("is_error", JsonPrimitive(true))
}

/**
 * Anthropic prompt-cache breakpoint: the API caches every token up to the marked
 * block, so marking the last tool and the system block turns the whole static
 * prefix (tools + instructions) into a 0.1x cache read on follow-up rounds.
 */
private fun ephemeralCacheControl(): JsonObject = buildJsonObject {
    put("type", JsonPrimitive("ephemeral"))
}

private fun cachedTextBlock(text: String): JsonObject = buildJsonObject {
    put("type", JsonPrimitive("text"))
    put("text", JsonPrimitive(text))
    put("cache_control", ephemeralCacheControl())
}

/**
 * Maps the neutral tool_choice onto Anthropic's. "none" and a nameless function choice
 * have no Anthropic equivalent (callers omit tools instead), so they map to nothing.
 */
private fun anthropicToolChoice(choice: ToolChoice): JsonObject? = when (choice) {
    ToolChoice.Auto -> buildJsonObject { put("type", JsonPrimitive("auto")) }
    ToolChoice.Required -> buildJsonObject { put("type", JsonPrimitive("any")) }
    is ToolChoice.Function -> choice.name?.let { name ->
        buildJsonObject {
            put("type", JsonPrimitive("tool"))
            put("name", JsonPrimitive(name))
        }
    }

    ToolChoice.Absent, ToolChoice.None -> null
}

/**
 * Reduces `POST /messages` data lines to [ChatEvent]s. The Messages API streams text,
 * thinking and tool arguments as deltas and closes the turn with message_stop; a
 * mid-stream error frame is terminal, and an EOF without a delivered stop reason is a
 * truncation, not a Done.
 */
internal fun anthropicEvents(events: Flow<String>): Flow<ChatEvent> = flow {
    val content = StringBuilder()
    val reasoning = StringBuilder()
    val toolCalls = mutableListOf<ToolCall>()
    var currentToolId = ""
    var currentToolName = ""
    val currentToolArgs = StringBuilder()
    val thinkingBlocks = mutableListOf<ThinkingBlock>()
    var activeBlockType: String? = null
    val currentThinking = StringBuilder()
    val currentSignature = StringBuilder()
    var currentRedactedData: String? = null
    // Null until a message_delta delivers the real stop_reason: the EOF fallback below
    // must be able to tell a delivered stop reason from a stream that was cut before
    // finishing.
    var finishReason: String? = null

    var sawEvent = false
    // Stop reading the socket right after message_stop; Anthropic may hold the connection
    // open and reading to EOF could hang until the socket timeout. It doubles as the
    // "a terminal event was already sent" flag, so the EOF policy below runs only once.
    var stopped = false

    // Extended-thinking tool loops require every thinking/redacted block to travel
    // back verbatim on the next request. Blocks are captured in order and parked on
    // the first tool call (the tool-call payload already round-trips through Room and
    // backups); MessageMapper maps them to Thinking parts for the Anthropic encoder.
    fun callListWithThinkingBlocks(): List<ToolCall> {
        val replayable = thinkingBlocks.filter { it.isReplayable() }
        if (replayable.isEmpty() || toolCalls.isEmpty()) return toolCalls.toList()
        val first = toolCalls.first()
        if (first.function.thinkingBlocks.isNotEmpty()) return toolCalls.toList()
        return listOf(
            first.copy(
                function = first.function.copy(thinkingBlocks = replayable)
            )
        ) + toolCalls.drop(1)
    }
    events.takeWhile { !stopped }.collect { data ->
        sawEvent = true
        val event = runCatching { LlmClient.json.parseToJsonElement(data) as JsonObject }
            .getOrNull() ?: return@collect
        val type = event["type"]?.jsonPrimitive?.content ?: return@collect

        when (type) {
            "error" -> {
                // Mid-stream error frames (e.g. overloaded_error) are terminal: without
                // this branch the partial reply would be synthesized into a Done below.
                stopped = true
                val err = event["error"] as? JsonObject
                emit(
                    ChatEvent.Error(
                        ProviderErrorKind.PROVIDER,
                        err?.get("message")?.jsonPrimitive?.content ?: "",
                    )
                )
            }

            "message_start" -> {
                val message = event["message"] as? JsonObject
                anthropicUsage(message?.get("usage") as? JsonObject)?.let { emit(it) }
            }

            "content_block_start" -> {
                val block = event["content_block"] as? JsonObject
                when (block?.get("type")?.jsonPrimitive?.content) {
                    "thinking" -> {
                        activeBlockType = "thinking"
                        currentThinking.clear()
                        currentSignature.clear()
                    }
                    "redacted_thinking" -> {
                        activeBlockType = "redacted_thinking"
                        currentRedactedData = block["data"]?.jsonPrimitive?.content.orEmpty()
                    }
                    "tool_use" -> {
                        activeBlockType = null
                        currentToolId = block["id"]?.jsonPrimitive?.content ?: ""
                        currentToolName = block["name"]?.jsonPrimitive?.content ?: ""
                        currentToolArgs.clear()
                    }
                    else -> activeBlockType = null
                }
            }

            "content_block_delta" -> {
                val delta = event["delta"] as? JsonObject
                when (delta?.get("type")?.jsonPrimitive?.content) {
                    "text_delta" -> {
                        val text = delta["text"]?.jsonPrimitive?.content ?: ""
                        content.append(text)
                        emit(ChatEvent.Token(text))
                    }

                    "thinking_delta" -> {
                        val text = delta["thinking"]?.jsonPrimitive?.content ?: ""
                        reasoning.append(text)
                        currentThinking.append(text)
                        emit(ChatEvent.Reasoning(text))
                    }

                    "signature_delta" -> {
                        delta["signature"]?.jsonPrimitive?.content?.let { currentSignature.append(it) }
                    }

                    "input_json_delta" -> {
                        val partial = delta["partial_json"]?.jsonPrimitive?.content ?: ""
                        currentToolArgs.append(partial)
                        emit(ChatEvent.ToolCallDelta(currentToolName.takeIf { it.isNotEmpty() }))
                    }
                }
            }

            "content_block_stop" -> {
                when (activeBlockType) {
                    "thinking" -> {
                        thinkingBlocks += ThinkingBlock(
                            type = "thinking",
                            thinking = currentThinking.toString(),
                            signature = currentSignature.toString(),
                        )
                        currentThinking.clear()
                        currentSignature.clear()
                    }
                    "redacted_thinking" -> {
                        thinkingBlocks += ThinkingBlock(
                            type = "redacted_thinking",
                            data = currentRedactedData,
                        )
                        currentRedactedData = null
                    }
                }
                activeBlockType = null
                if (currentToolId.isNotEmpty()) {
                    toolCalls += ToolCall(
                        id = currentToolId,
                        type = "function",
                        function = FunctionCall(
                            currentToolName,
                            currentToolArgs.toString(),
                        ),
                    )
                    currentToolId = ""
                    currentToolName = ""
                    currentToolArgs.clear()
                }
            }

            "message_delta" -> {
                val delta = event["delta"] as? JsonObject
                delta?.get("stop_reason")?.jsonPrimitive?.content?.let {
                    finishReason = when (it) {
                        "end_turn" -> "stop"
                        "tool_use" -> "tool_calls"
                        "max_tokens" -> "length"
                        else -> it
                    }
                }
                anthropicUsage(event["usage"] as? JsonObject)?.let { emit(it) }
            }

            "message_stop" -> {
                stopped = true
                emit(
                    ChatEvent.Done(
                        content = content.toString(),
                        toolCalls = callListWithThinkingBlocks(),
                        finishReason = finishReason ?: "stop",
                        reasoning = reasoning.toString(),
                    )
                )
            }
        }
    }

    if (!stopped) {
        val terminal = terminalOrError(sawEvent, finishReason)
        if (terminal != null) {
            emit(terminal)
        } else {
            // Stop reason delivered but the socket closed before message_stop: the reply
            // is semantically complete.
            emit(
                ChatEvent.Done(
                    content = content.toString(),
                    toolCalls = callListWithThinkingBlocks(),
                    finishReason = finishReason ?: "stop",
                    reasoning = reasoning.toString(),
                )
            )
        }
    }
}

/** Anthropic reports input-side usage on message_start and output on message_delta. */
private fun anthropicUsage(usage: JsonObject?): ChatEvent.Usage? {
    if (usage == null) return null
    val event = ChatEvent.Usage(
        inputTokens = usage["input_tokens"]?.jsonPrimitive?.intOrNull,
        cachedReadTokens = usage["cache_read_input_tokens"]?.jsonPrimitive?.intOrNull,
        cacheWriteTokens = usage["cache_creation_input_tokens"]?.jsonPrimitive?.intOrNull,
        outputTokens = usage["output_tokens"]?.jsonPrimitive?.intOrNull,
    )
    val empty = event.inputTokens == null && event.cachedReadTokens == null &&
        event.cacheWriteTokens == null && event.outputTokens == null
    return event.takeUnless { empty }
}
