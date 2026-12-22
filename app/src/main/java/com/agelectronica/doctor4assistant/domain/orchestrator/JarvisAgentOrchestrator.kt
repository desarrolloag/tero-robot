package com.agelectronica.doctor4assistant.domain.orchestrator

import com.agelectronica.doctor4assistant.BuildConfig
import com.agelectronica.doctor4assistant.domain.Intent
import com.agelectronica.doctor4assistant.domain.IntentClassifier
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.firstOrNull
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
    private val session = SessionContext()
    private val _diagnostic = MutableStateFlow("")
    val diagnostic = _diagnostic.asStateFlow()
    private var hideDiagnostic: Job? = null

    private fun showDiagnostic(message: String) {
        if (!BuildConfig.DEBUG) return
        hideDiagnostic?.cancel()
        _diagnostic.value = message
        if (message.isNotEmpty()) hideDiagnostic = scope.launch {
            delay(8_000)
            _diagnostic.value = ""
        }
    }

    private var activeQueryJob: Job? = null
    private var idleJob: Job? = null
    private var foreground = false
    private var resumeMic = false

    fun onStart(permitted: Boolean) {
        foreground = true
        if (resumeMic && permitted) startListening()
        resumeMic = false
    }

    fun onStop() {
        resumeMic = _uiState.value.phase == AgentPhase.LISTENING
        foreground = false
        resetConversation()
        robotHardware.stopAllMotion()
    }

    private var epoch = 0
    private var silenceRetries = 0

    private companion object {
        const val GREETING = "Hola, soy TERO, el asistente de AG Electrónica. ¿En qué puedo ayudarte hoy?"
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
        session.reset()
        showDiagnostic("")
        epoch++
        silenceRetries = 0
        idleJob?.cancel()
        activeQueryJob?.cancel()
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
        if (!foreground) return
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
                } else setPhase(AgentPhase.IDLE, RobotEmotion.NEUTRAL)
            }
        )
    }

    /**
     * Barge-in inmediato: corta TTS, cancela stream HTTP de NIM y reactiva escucha.
     */
    fun interruptAndListen() {
        epoch++
        _uiState.update { state -> state.copy(turns = state.turns.filterNot { it.isStreaming }) }
        activeQueryJob?.cancel()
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
        if (!foreground || query.isEmpty()) return

        epoch++
        silenceRetries = 0
        activeQueryJob?.cancel()
        speechIn.stopListening()
        speechOut.stop()

        showDiagnostic("")
        val history = _uiState.value.turns.filter { it.isUser }.takeLast(3).map { it.text }
        val institutional = IntentClassifier.classify(query, history) == Intent.INSTITUTIONAL
        val exclusions = session.prepare(query)
        val userTurn = ChatTurn(isUser = true, text = query)
        val assistantTurnId = System.nanoTime()

        _uiState.update { state ->
            state.copy(
                errorBanner = null,
                partialTranscript = "",
                activeProducts = emptyList(),
                turns = state.turns.filterNot { it.isStreaming }.takeLast(10) + userTurn + ChatTurn(
                    id = assistantTurnId,
                    isUser = false,
                    text = "",
                    isStreaming = true
                )
            )
        }
        setPhase(AgentPhase.THINKING, RobotEmotion.THINKING)

        activeQueryJob = scope.launch {
            val candidates = try {
                if (institutional) emptyList() else hybridSearch.search(
                    query, limit = 5, history = history, excluded = exclusions
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(errorBanner = "Catálogo no disponible") }
                emptyList()
            }
            val buffer = StringBuilder()
            val aiCfg = configRepository.aiConfig.value
            var model = ""
            var http: Int? = null
            val error = try {
                val catalogContext = if (candidates.isEmpty()) {
                    ""
                } else {
                    candidates.mapIndexed { i, p ->
                        "[${i + 1}] NUM_PARTE: ${p.numParte} | DESCRIPCIÓN: ${p.ces}" +
                            (if (p.ruta.isNotBlank()) " | LÍNEA/CATEGORÍA: ${p.ruta}" else "")
                    }.joinToString("\n")
                }

                val sucursalCfg = configRepository.sucursalConfig.value
                val systemPrompt = withContext(Dispatchers.Default) { contextLoader.buildSystemPrompt(query, sucursalCfg, catalogContext, institutional) }

                val historyMessages = _uiState.value.turns
                    .dropLast(1)
                    .takeLast(6)
                    .map { ChatMessageDto(role = if (it.isUser) "user" else "assistant", content = it.text) }

                val messages = listOf(ChatMessageDto(role = "system", content = systemPrompt)) + historyMessages

                val terminal = nimClient.streamChat(aiCfg, messages).firstOrNull { event ->
                    if (event is NimStreamEvent.Token) {
                        model = event.model
                        buffer.append(event.text)
                        check(buffer.length <= 32768)
                        false
                    } else true
                }
                when (terminal) {
                    NimStreamEvent.Completed -> null
                    is NimStreamEvent.Error -> terminal.message.also { http = terminal.status }
                    else -> "Respuesta incompleta"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "No fue posible completar la consulta."
            }
            val plan = TurnPlan.resolve(buffer.toString(), candidates, error != null)
            session.remember(plan.products)
            if (BuildConfig.DEBUG) {
                val local = plan.products.isNotEmpty() && (error != null ||
                    !Regex("""(?i)\[\d+]|mostrar\s*:?\s*\d""").containsMatchIn(buffer))
                val label = when {
                    "ultra" in model -> "Ultra"
                    "lightning" in model -> "Lightning"
                    "super" in model -> "SuperVL"
                    else -> model
                }
                val diagnostic = buildList {
                    if (error != null) add(http?.let { "ERROR RED: HTTP $it" } ?: "ERROR RED: $error")
                    if (local) add("FALLBACK LOCAL")
                    else if (error == null) add(if (buffer.isBlank()) "LLM: sin respuesta" else "LLM: $label")
                }
                showDiagnostic(diagnostic.joinToString(" · "))
            }
            _uiState.update { state ->
                state.copy(
                    activeProducts = plan.products,
                    errorBanner = error ?: state.errorBanner,
                    turns = state.turns.map { turn ->
                        if (turn.id != assistantTurnId) turn else
                            turn.copy(text = plan.text, products = plan.products, isStreaming = false)
                    }
                )
            }
            setPhase(AgentPhase.SPEAKING, RobotEmotion.SPEAKING)
            speechOut.speakQueued(plan.text)
            if (!speechOut.isSpeaking.value) resumeListeningSoon(aiCfg.continuousListeningDefault)
        }
    }

    private fun setPhase(phase: AgentPhase, emotion: RobotEmotion) {
        _uiState.update { it.copy(phase = phase, emotion = emotion) }
        robotHardware.onEmotionChanged(emotion)
        if (phase == AgentPhase.IDLE || phase == AgentPhase.ERROR) scheduleIdleReset() else idleJob?.cancel()
    }
}
