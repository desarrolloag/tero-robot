package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.data.local.config.AiConfig
import com.agelectronica.doctor4assistant.data.local.config.ConfigRepository
import com.agelectronica.doctor4assistant.data.local.config.SucursalConfig
import com.agelectronica.doctor4assistant.data.local.db.CatalogDatabaseHelper
import com.agelectronica.doctor4assistant.data.local.knowledge.InstitutionalContextLoader
import com.agelectronica.doctor4assistant.data.remote.NvidiaNimClient
import com.agelectronica.doctor4assistant.domain.orchestrator.JarvisAgentOrchestrator
import com.agelectronica.doctor4assistant.domain.search.HybridProductSearchUseCase
import com.agelectronica.doctor4assistant.robot.RobotHardwareController
import com.agelectronica.doctor4assistant.ui.AssistantViewModel
import com.agelectronica.doctor4assistant.voice.SpeechInputManager
import com.agelectronica.doctor4assistant.voice.SpeechOutputManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceLifecycleTest {
    @Test fun recreateOwnerWithoutDestroyingEngines() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            val input = mock(SpeechInputManager::class.java)
            val output = mock(SpeechOutputManager::class.java)
            val config = mock(ConfigRepository::class.java)
            `when`(config.aiConfig).thenReturn(MutableStateFlow(AiConfig(maxTokens = 420)))
            `when`(config.sucursalConfig).thenReturn(MutableStateFlow(SucursalConfig()))
            `when`(input.isSttAvailable).thenReturn(true)
            `when`(input.partialText).thenReturn(MutableStateFlow(""))
            `when`(input.statusHint).thenReturn(MutableStateFlow(""))
            val agent = JarvisAgentOrchestrator(config, mock(CatalogDatabaseHelper::class.java),
                mock(HybridProductSearchUseCase::class.java), mock(InstitutionalContextLoader::class.java),
                mock(NvidiaNimClient::class.java), input, output, mock(RobotHardwareController::class.java))
            val first = AssistantViewModel(agent, config)
            first.onStart(true)
            first.startListening()
            first.onStop()
            verify(input).stopListening()
            androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(first)
            val next = AssistantViewModel(agent, config)
            next.onStart(true)
            val starts = mockingDetails(input).invocations.count { it.method.name == "startListening" }
            org.junit.Assert.assertEquals(2, starts)
            verify(output, never()).release()
            next.onStop()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
