package app.frank.chatvm

import app.frank.connections.ProviderKind
import app.frank.llm.ChatCompletionRequest
import app.frank.llm.ChatEvent
import app.frank.llm.LlmClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class FakeLlm(private vararg val script: List<ChatEvent>) : LlmClient() {
    val requests = mutableListOf<ChatCompletionRequest>()

    override fun streamChat(
        baseUrl: String,
        apiKey: String,
        req: ChatCompletionRequest,
        kind: ProviderKind?,
    ): Flow<ChatEvent> {
        requests += req
        val ev = script.getOrElse(requests.size - 1) { script.last() }
        return flowOf(*ev.toTypedArray())
    }
}