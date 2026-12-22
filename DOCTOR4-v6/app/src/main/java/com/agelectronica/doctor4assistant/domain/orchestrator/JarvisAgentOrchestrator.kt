package com.agelectronica.doctor4assistant.domain.orchestrator

import com.agelectronica.doctor4assistant.data.local.config.ConfigRepository
import com.agelectronica.doctor4assistant.data.local.db.CatalogDatabaseHelper
import com.agelectronica.doctor4assistant.data.local.knowledge.InstitutionalContextLoader
import com.agelectronica.doctor4assistant.data.remote.ChatMessageDto
import com.agelectronica.doctor4assistant.data.remote.NimStreamEvent
import com.agelectronica.doctor4assistant.data.remote.NvidiaNimClient
import com.agelectronica.doctor4assistant.domain.model.AgentPhase
import com.agelectronica.doctor4assistant.domain.model.ChatTurn
import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import com.agelectronica.doctor4assistant.domain.model.RobotEmotion
import com.agelectronica.doctor4assistant.domain.search.HybridProductSearchUseCase
import com.agelectronica.doctor4assistant.robot.RobotHardwareController
import com.agelectronica.doctor4assistant.voice.SpeechInputManager
import com.agelectronica.doctor4assistant.voice.SpeechOutputManager
import com.agelectronica.doctor4assistant.voice.TechnicalSpeechFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class AssistantUiState(
    val phase: AgentPhase = AgentPhase.IDLE,
    val emotion: RobotEmotion = RobotEmotion.NEUTRAL,
    val turns: List<ChatTurn> = emptyList(),
    val activeProducts: List<ProductRecord> = emptyList(),
    val partialTranscript: String = "",
    val sttAvailable: Boolean = true,
    val sttHint: String = "",
    val indexedProductsCount: Int = 0,
    val activeModel: String = "",
    val errorBanner: String? = null
)

@Singleton
class JarvisAgentOrchestrator @Inject constructor(
    private val configRepository: ConfigRepository,
    private val dbHelper: CatalogDatabaseHelper,
    private val hybridSearch: HybridProductSearchUseCase,
    private val contextLoader: InstitutionalContextLoader,
    private val nimClient: NvidiaNimClient,
    private val speechIn: SpeechInputManager,
    private val speechOut: SpeechOutputManager,
    private val robotHardware: RobotHardwareController
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeQueryJob: Job? = null
    private var idleJob: Job? = null
    private var epoch = 0
    private var silenceRetries = 0

    private companion object {
        const val GREETING = "Hola, soy Tero, el asistente de AG Electrónica. Pregúntame por componentes, números de parte o soluciones de Edge AI. Prometo no juzgar ese proyecto que \"solo necesita una resistencia más\"."
        const val IDLE_RESET_MS = 60_000L
        const val MIC_REOPEN_DELAY_MS = 450L
    }

    private val _uiState = MutableStateFlow(
        AssistantUiState(
            sttAvailable = speechIn.isSttAvailable,
            activeModel = configRepository.aiConfig.value.activeModel,
            turns = listOf(
                ChatTurn(
                    isUser = false,
                    text = GREETING
                )
            )
        )
    )
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val count = dbHelper.getRecordCount()
            _uiState.update { it.copy(indexedProductsCount = count) }
        }
        scope.launch {
            speechIn.partialText.collect { partial ->
                _uiState.update { it.copy(partialTranscript = partial) }
            }
        }
        scope.launch {
            speechIn.statusHint.collect { hint ->
                _uiState.update { it.copy(sttHint = hint) }
            }
        }
        scope.launch {
            configRepository.aiConfig.collect { cfg ->
                _uiState.update { it.copy(activeModel = cfg.activeModel) }
            }
        }
        speechOut.setOnQueueDrainedListener {
            // No reabrir el micrófono mientras la respuesta sigue llegando
            if (_uiState.value.phase == AgentPhase.SPEAKING &&
                _uiState.value.turns.lastOrNull()?.isStreaming != true
            ) {
                resumeListeningSoon(configRepository.aiConfig.value.continuousListeningDefault)
            }
        }
    }

    /** Pausa breve tras hablar para no captar el eco de la propia bocina. */
    private fun resumeListeningSoon(continuous: Boolean) {
        if (continuous && speechIn.isSttAvailable) {
            val e = epoch
            scope.launch {
                delay(MIC_REOPEN_DELAY_MS)
                if (e == epoch && !speechOut.isSpeaking.value && _uiState.value.phase != AgentPhase.LISTENING) {
                    beginListening()
                }
            }
        } else {
            setPhase(AgentPhase.IDLE, RobotEmotion.NEUTRAL)
        }
    }

    private fun scheduleIdleReset() {
        idleJob?.cancel()
        val st = _uiState.value
        if (st.turns.size <= 1 && st.activeProducts.isEmpty()) return
        idleJob = scope.launch {
            delay(IDLE_RESET_MS)
            val p = _uiState.value.phase
            if ((p == AgentPhase.IDLE || p == AgentPhase.ERROR) && !speechOut.isSpeaking.value) resetConversation()
        }
    }

    /** Limpia historial y fichas (nuevo cliente). */
    fun resetConversation() {
        epoch++
        silenceRetries = 0
        idleJob?.cancel()
        activeQueryJob?.cancel()
        nimClient.cancelActiveStream()
        speechOut.stop()
        speechIn.stopListening()
        _uiState.update {
            it.copy(
                turns = listOf(ChatTurn(isUser = false, text = GREETING)),
                activeProducts = emptyList(),
                partialTranscript = "",
                errorBanner = null
            )
        }
        setPhase(AgentPhase.IDLE, RobotEmotion.NEUTRAL)
    }

    fun startListening() {
        silenceRetries = 0
        beginListening()
    }

    private fun beginListening() {
        if (!speechIn.isSttAvailable) {
            setPhase(AgentPhase.IDLE, RobotEmotion.NEUTRAL)
            return
        }
        speechOut.stop()
        setPhase(AgentPhase.LISTENING, RobotEmotion.LISTENING)
        speechIn.startListening(
            onResult = { spoken -> submitUserQuery(spoken) },
            onSilenceRetry = {
                if (_uiState.value.phase == AgentPhase.LISTENING &&
                    configRepository.aiConfig.value.continuousListeningDefault
                ) {
                    if (silenceRetries < 1) {
                        silenceRetries++
                        beginListening()
                    } else {
                        // Nadie habla: cerrar el micrófono y esperar (evita captar charla ajena)
                        silenceRetries = 0
                        speechIn.stopListening()
                        setPhase(AgentPhase.IDLE, RobotEmotion.NEUTRAL)
                    }
                }
            }
        )
    }

    /**
     * Barge-in inmediato: corta TTS, cancela stream HTTP de NIM y reactiva escucha.
     */
    fun interruptAndListen() {
        activeQueryJob?.cancel()
        nimClient.cancelActiveStream()
        speechOut.stop()
        robotHardware.stopAllMotion()
        if (speechIn.isSttAvailable) {
            startListening()
        } else {
            setPhase(AgentPhase.IDLE, RobotEmotion.NEUTRAL)
        }
    }

    fun submitUserQuery(rawQuery: String) {
        // Corrige cómo el dictado suele escribir "NVIDIA Jetson"
        val query = TechnicalSpeechFormatter.fixDictation(rawQuery.trim())
        if (query.isEmpty()) return

        epoch++
        silenceRetries = 0
        activeQueryJob?.cancel()
        nimClient.cancelActiveStream()
        speechIn.stopListening()
        speechOut.stop()

        val userTurn = ChatTurn(isUser = true, text = query)
        val assistantTurnId = System.nanoTime()

        _uiState.update { state ->
            state.copy(
                errorBanner = null,
                partialTranscript = "",
                turns = state.turns.takeLast(10) + userTurn + ChatTurn(
                    id = assistantTurnId,
                    isUser = false,
                    text = "",
                    isStreaming = true
                )
            )
        }
        setPhase(AgentPhase.THINKING, RobotEmotion.THINKING)

        activeQueryJob = scope.launch {
            val candidates = hybridSearch.search(query, limit = 5)
            _uiState.update { it.copy(activeProducts = emptyList()) }

            val catalogContext = if (candidates.isEmpty()) {
                ""
            } else {
                candidates.mapIndexed { i, p ->
                    "[${i + 1}] NUM_PARTE: ${p.numParte} | DESCRIPCIÓN: ${p.ces}" +
                        (if (p.ruta.isNotBlank()) " | LÍNEA/CATEGORÍA: ${p.ruta}" else "")
                }.joinToString("\n")
            }

            val aiCfg = configRepository.aiConfig.value
            val sucursalCfg = configRepository.sucursalConfig.value
            val systemPrompt = contextLoader.buildSystemPrompt(query, sucursalCfg, catalogContext)

            val historyMessages = _uiState.value.turns
                .dropLast(1)
                .takeLast(6)
                .map { ChatMessageDto(role = if (it.isUser) "user" else "assistant", content = it.text) }

            val messages = listOf(ChatMessageDto(role = "system", content = systemPrompt)) + historyMessages

            val fullBuffer = StringBuilder()
            val sentenceBuffer = StringBuilder()
            val spokenText = StringBuilder()
            var spokenSentences = 0
            var done = false
            var muted = false

            // Las fichas salen de la MISMA fuente que la voz: los [n] que el modelo declara en MOSTRAR
            fun pickProducts(): List<ProductRecord> {
                if (candidates.isEmpty()) return emptyList()
                val m = Regex("MOSTRAR\\s*:\\s*([^\\n]*)", RegexOption.IGNORE_CASE).find(fullBuffer)
                if (m != null) {
                    val v = m.groupValues[1]
                    if (v.contains("NINGUN", ignoreCase = true)) return emptyList()
                    val sel = Regex("\\d+").findAll(v)
                        .mapNotNull { it.value.toIntOrNull() }
                        .distinct()
                        .mapNotNull { candidates.getOrNull(it - 1) }
                        .take(3)
                        .toList()
                    if (sel.isNotEmpty()) return sel
                }
                return candidates.filter {
                    it.matchSource == "EXACT_CODE" || it.matchSource == "PREFIX_CODE" || it.matchSource == "FTS5_AND"
                }.take(3)
            }

            fun finishTurn(finalText: String) {
                done = true
                val shown = pickProducts()
                _uiState.update { it.copy(activeProducts = shown) }
                updateAssistantTurn(
                    assistantTurnId,
                    TechnicalSpeechFormatter.cleanForDisplay(
                        TechnicalSpeechFormatter.sanitizeIdentity(TechnicalSpeechFormatter.stripMarker(finalText))
                    ),
                    shown,
                    isStreaming = false
                )
                if (!speechOut.isSpeaking.value) {
                    resumeListeningSoon(aiCfg.continuousListeningDefault)
                }
            }

            nimClient.streamChat(aiCfg, messages).collect { event ->
                when (event) {
                    is NimStreamEvent.Token -> {
                        if (done) return@collect
                        fullBuffer.append(event.text)
                        // Tras el tope de frases se sigue leyendo solo para obtener la línea MOSTRAR
                        if (muted) return@collect
                        sentenceBuffer.append(event.text)

                        if (_uiState.value.phase == AgentPhase.THINKING) {
                            setPhase(AgentPhase.SPEAKING, RobotEmotion.SPEAKING)
                        }

                        val visible = TechnicalSpeechFormatter.stripMarker(fullBuffer.toString())
                        updateAssistantTurn(
                            assistantTurnId,
                            TechnicalSpeechFormatter.cleanForDisplay(TechnicalSpeechFormatter.sanitizeIdentity(visible)),
                            emptyList(),
                            isStreaming = true
                        )

                        val buffered = sentenceBuffer.toString()
                        // Un punto solo cierra frase si va seguido de espacio y no es "1." de una lista
                        val lastBoundary = buffered.indices.lastOrNull { k ->
                            val ch = buffered[k]
                            ch == '!' || ch == '?' || ch == '\n' ||
                                (ch == '.' && k + 1 < buffered.length && buffered[k + 1].isWhitespace() &&
                                    !isListNumber(buffered, k))
                        } ?: -1
                        if (lastBoundary >= 18) {
                            val readySentence = TechnicalSpeechFormatter.stripMarker(buffered.substring(0, lastBoundary + 1)).trim()
                            val remainder = buffered.substring(lastBoundary + 1)
                            sentenceBuffer.clear()
                            sentenceBuffer.append(remainder)
                            if (readySentence.isNotBlank()) {
                                val safe = TechnicalSpeechFormatter.sanitizeIdentity(readySentence)
                                speechOut.speakQueued(safe)
                                spokenText.append(safe).append(' ')
                                spokenSentences++
                                // Tope: Tero no da discursos (máx. 4 frases)
                                if (spokenSentences >= 4) muted = true
                            }
                        }
                    }

                    is NimStreamEvent.Completed -> {
                        if (done) return@collect
                        if (!muted) {
                            val remaining = TechnicalSpeechFormatter.stripMarker(sentenceBuffer.toString()).trim()
                            if (remaining.isNotEmpty()) {
                                val safe = TechnicalSpeechFormatter.sanitizeIdentity(remaining)
                                speechOut.speakQueued(safe)
                                spokenText.append(safe)
                            }
                            sentenceBuffer.clear()
                        }
                        val finalText = if (muted) {
                            spokenText.toString()
                        } else {
                            TechnicalSpeechFormatter.stripMarker(fullBuffer.toString()).ifBlank {
                                val msg = if (candidates.isNotEmpty()) {
                                    "Encontré algunas opciones en el catálogo. Puedes revisar los códigos en pantalla."
                                } else {
                                    "No recibí respuesta. Por favor intenta nuevamente."
                                }
                                speechOut.speakQueued(msg)
                                msg
                            }
                        }
                        finishTurn(finalText)
                    }

                    is NimStreamEvent.Error -> {
                        if (done) return@collect
                        done = true
                        // Sin conexión con la IA: mostrar lo que sí encontró el catálogo local
                        val shown = candidates.filter {
                            it.matchSource == "EXACT_CODE" || it.matchSource == "PREFIX_CODE" || it.matchSource == "FTS5_AND"
                        }.take(3)
                        val fallbackMsg = if (shown.isNotEmpty()) {
                            "Tengo un pequeño problema para conectarme, pero aquí tienes las opciones que encontré en el catálogo."
                        } else {
                            event.message
                        }
                        _uiState.update { it.copy(activeProducts = shown, errorBanner = event.message) }
                        updateAssistantTurn(assistantTurnId, fallbackMsg, shown, isStreaming = false)
                        speechOut.speakQueued(fallbackMsg)
                        setPhase(AgentPhase.ERROR, RobotEmotion.NEUTRAL)
                    }
                }
            }
        }
    }

    // "1." / "2." de una lista numerada no es fin de frase
    private fun isListNumber(buf: String, dot: Int): Boolean {
        var j = dot - 1
        var n = 0
        while (j >= 0 && buf[j].isDigit()) { n++; j-- }
        return n in 1..2 && (j < 0 || buf[j].isWhitespace() || buf[j] == ':')
    }

    private fun updateAssistantTurn(
        turnId: Long,
        text: String,
        products: List<ProductRecord>,
        isStreaming: Boolean
    ) {
        _uiState.update { state ->
            state.copy(
                turns = state.turns.map { turn ->
                    if (turn.id == turnId) {
                        turn.copy(text = text, products = products, isStreaming = isStreaming)
                    } else {
                        turn
                    }
                }
            )
        }
    }

    private fun setPhase(phase: AgentPhase, emotion: RobotEmotion) {
        _uiState.update { it.copy(phase = phase, emotion = emotion) }
        robotHardware.onEmotionChanged(emotion)
        if (phase == AgentPhase.IDLE || phase == AgentPhase.ERROR) scheduleIdleReset() else idleJob?.cancel()
    }

    fun shutdown() {
        activeQueryJob?.cancel()
        nimClient.cancelActiveStream()
        speechIn.release()
        speechOut.release()
    }
}
