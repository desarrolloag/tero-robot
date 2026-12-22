package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.data.local.config.AiConfig
import com.agelectronica.doctor4assistant.data.local.config.DeviceSecrets
import com.agelectronica.doctor4assistant.data.local.config.resolveNvidiaKey
import com.agelectronica.doctor4assistant.data.remote.*
import java.io.File
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito

class NimTest {
    private val order = listOf("nvidia/nemotron-3-ultra-550b-a55b", "nvidia/nemotron-3.5-lightning-30b-a3b", "nvidia/nemotron-3.5-super-vl-120b-a12b")

    @Test fun keyPriority() {
        assertEquals("panel", resolveNvidiaKey(" panel ", "integrada"))
        assertEquals("integrada", resolveNvidiaKey(null, "integrada"))
        assertEquals("integrada", resolveNvidiaKey("  ", "integrada"))
        assertEquals("", resolveNvidiaKey(null, ""))
    }

    @Test fun alignedDefaults() {
        val cfg = Json.decodeFromString<AiConfig>(File("src/main/assets/config/ai_config.json").readText())
        assertEquals(AiConfig(maxTokens = 420), cfg)
        assertEquals(order, cfg.availableModels)
        assertEquals(order.first(), cfg.activeModel)
        assertEquals(order.first(), ChatCompletionRequest(messages = emptyList(), maxTokens = 420).model)
    }

    private fun simulate(vararg codes: Int): List<NimStreamEvent> = MockWebServer().use { server ->
        server.start()
        codes.forEach { code ->
            val response = MockResponse().setResponseCode(code)
            if (code == 200) response.setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Hola\"}}]}\n\ndata: [DONE]\n\n")
            server.enqueue(response)
        }
        val secrets = Mockito.mock(DeviceSecrets::class.java)
        Mockito.`when`(secrets.apiKey()).thenReturn("prueba-local")
        val cfg = AiConfig(endpointUrl = server.url("/chat").toString(), maxTokens = 420, availableModels = order + order)
        val events = runBlocking { withTimeout(5000) { NvidiaNimClient(secrets).streamChat(cfg, emptyList()).toList() } }
        assertEquals(codes.size, server.requestCount)
        val models = codes.map { Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject.getValue("model").jsonPrimitive.content }
        assertEquals(order.take(codes.size), models)
        events
    }

    @Test fun unauthorizedMovesToLightning() {
        assertEquals(listOf(NimStreamEvent.Token("Hola", order[1]), NimStreamEvent.Completed), simulate(401, 200))
    }
    @Test fun forbiddenAndGoneMoveToSuper() {
        assertEquals(NimStreamEvent.Completed, simulate(403, 410, 200).last())
    }
    @Test fun unavailableStopsAfterThree() {
        val error = simulate(404, 401, 403).single() as NimStreamEvent.Error
        assertTrue(error.message.contains("Revisa la clave"))
    }
    @Test fun rateLimitDoesNotRetry() {
        assertTrue(simulate(429).single() is NimStreamEvent.Error)
    }
}
