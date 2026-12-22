package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.voice.TechnicalSpeechFormatter as Format
import org.junit.Assert.assertEquals
import org.junit.Test

class TechnicalSpeechFormatterTest {
    @Test fun stripMarker() {
        for (marker in listOf("MOSTRAR: 1", "Mostrar : 2", "mostrar 1,2", "mOsT", "MOSTRAR")) {
            assertEquals("Hola", Format.stripMarker("Hola\n$marker"))
        }
        assertEquals("Puedo mostrar opciones", Format.stripMarker("Puedo mostrar opciones"))
    }
    @Test fun sanitizeIdentity() = assertEquals("Soy Tero, el asistente de AG Electrónica.", Format.sanitizeIdentity("Soy un modelo de lenguaje."))
    @Test fun fixDictation() {
        assertEquals("NVIDIA Jetson", Format.fixDictation("envidia Jackson"))
        assertEquals("Jackson", Format.fixDictation("Jackson"))
        assertEquals("Raspberry Pi y ESP32", Format.fixDictation("rasberi pai y esp 32"))
    }
    @Test fun units() = assertEquals("0.1 microfaradios 5 volts 10 kilohms 100 ohms", Format.formatForSpeech("0.1uF 5V 10KOHMS 100OHMS"))
    @Test fun initials() = assertEquals("G P I O y U S B", Format.formatForSpeech("GPIO y USB"))
}
