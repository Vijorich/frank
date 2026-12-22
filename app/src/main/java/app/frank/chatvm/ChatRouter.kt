package app.frank.chatvm

import app.frank.chat.ChatSession
import app.frank.personas.PersonaRepository

object ChatRouter {

    fun resolveSystemPrompt(session: ChatSession, personaRepo: PersonaRepository): String {
        val persona = session.personaId?.let { personaRepo.find(it) } ?: personaRepo.current()
        return persona.systemPrompt
    }

    fun buildSystem(prompt: String, extra: String): String =
        prompt + if (extra.isNotBlank()) "\n\n" + extra else ""
}
