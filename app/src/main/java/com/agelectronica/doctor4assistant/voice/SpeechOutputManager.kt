package com.agelectronica.doctor4assistant.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import android.os.Handler
import android.os.Looper
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpeechOutputManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private var tts: TextToSpeech? = null
    private var isReady = false
    private val pending = mutableSetOf<String>()
    private val main = Handler(Looper.getMainLooper())
    private var onQueueDrained: (() -> Unit)? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val mxLocale = Locale("es", "MX")
                val res = tts?.setLanguage(mxLocale)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale("es", "ES"))
                }
                tts?.setSpeechRate(1.0f)
                // Tono grave para una voz más masculina
                tts?.setPitch(0.82f)
                pickMaleVoice()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = complete(utteranceId)
                    @Deprecated("Interfaz de Android")
                    override fun onError(utteranceId: String?) = complete(utteranceId)
                })
                isReady = true
            }
        }
    }

    /** Elige la voz en español que más probablemente sea masculina (es-MX primero). */
    private fun pickMaleVoice() {
        val engine = tts ?: return
        val voices = runCatching { engine.voices }.getOrNull() ?: return
        val best = voices
            .filter { it.locale.language == "es" && it.features?.contains("notInstalled") != true }
            .maxByOrNull { v ->
                val n = v.name.lowercase()
                var score = 0
                if (n.contains("female")) score -= 50
                else if (n.contains("male")) score += 50
                if (n.contains("-esd-") || n.contains("-eed-")) score += 25
                score += when (v.locale.country) { "MX" -> 20; "US" -> 10; "419" -> 10; else -> 5 }
                if (!v.isNetworkConnectionRequired) score += 2
                score + v.quality / 100
            }
        if (best != null) runCatching { engine.voice = best }
    }

    fun setOnQueueDrainedListener(listener: () -> Unit) {
        onQueueDrained = listener
    }

    fun speakQueued(rawText: String) {
        if (!isReady) return
        val clean = TechnicalSpeechFormatter.formatForSpeech(rawText)
        if (clean.isBlank()) return

        _isSpeaking.value = true
        val params = Bundle()
        val id = UUID.randomUUID().toString()
        pending.add(id)
        val result = runCatching { tts?.speak(clean, TextToSpeech.QUEUE_ADD, params, id) }.getOrNull()
        if (result != TextToSpeech.SUCCESS) complete(id)
    }

    private fun complete(id: String?) {
        main.post {
            if (id != null && pending.remove(id) && pending.isEmpty()) {
                _isSpeaking.value = false
                onQueueDrained?.invoke()
            }
        }
    }

    fun stop() {
        pending.clear()
        _isSpeaking.value = false
        runCatching { tts?.stop() }
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        isReady = false
    }
}
