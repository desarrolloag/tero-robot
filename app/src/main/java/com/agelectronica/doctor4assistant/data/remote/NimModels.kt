package com.agelectronica.doctor4assistant.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

object NimModels {
    // Lightning como primario: latencia 2–4 s, sigue instrucciones de formato con más fidelidad.
    // Ultra queda como segunda opción para cuando Lightning no esté disponible.
    const val PRIMARY = "nvidia/nemotron-3.5-lightning-30b-a3b"
    val ordered = listOf(
        PRIMARY,
        "nvidia/nemotron-3-ultra-550b-a55b",
        "nvidia/nemotron-3.5-super-vl-120b-a12b"
    )
}

@Serializable
data class ChatMessageDto(
    val role: String,
    val content: String
)

@Serializable
data class ChatCompletionRequest(
    val model: String = NimModels.PRIMARY,
    val messages: List<ChatMessageDto>,
    val temperature: Double = 0.25,
    @SerialName("max_tokens")
    val maxTokens: Int,
    val stream: Boolean = true,
    @SerialName("chat_template_kwargs")
    val chatTemplateKwargs: Map<String, Boolean>? = null
)

@Serializable
data class ChatCompletionChunk(
    val choices: List<ChunkChoice> = emptyList()
)

@Serializable
data class ChunkChoice(
    val delta: DeltaContent? = null,
    val message: ChatMessageDto? = null
)

@Serializable
data class DeltaContent(
    val content: String? = null
)
