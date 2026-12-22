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
    @Test fun commercialNames() {
        assertEquals("Creality 3D", Format.formatForSpeech("CREALITY 3D"))
        assertEquals("Power HD 20 kilogramos servo", Format.formatForSpeech("POWERHD 20KG servo"))
        assertEquals("Okay Star Springer CP Creality Shutter timers Futaba Waveshare",
            Format.formatForSpeech("OKAYSTAR SPRINGER CPCREALITY SHUTTER TIMRS FUTABA WAVESHARE"))
    }
    @Test fun cameraUnits() {
        assertEquals("doce megapíxeles", Format.formatForSpeech("12 MP"))
        assertEquals("Lente 2.7 milímetros gran angular", Format.formatForSpeech("Lente 2.7 mm gran angular"))
        assertEquals("positivo negativo HDMI", Format.formatForSpeech("POS NEG HDMI"))
    }
    @Test fun removeControls() {
        assertEquals("", Format.formatForSpeech("MOSTRAR: 1,2,3"))
        assertEquals("Sensor", Format.formatForSpeech("MARCA SENSOR ver detalles escanea el QR Mostrar: 2"))
        assertEquals("", Format.formatForSpeech("el modelo que ves en pantalla"))
    }
}
