package com.agelectronica.doctor4assistant.voice

object TechnicalSpeechFormatter {

    private const val OPAQUE_CODE = "el modelo que ves en pantalla"

    /** Quita Markdown (asteriscos, viñetas, encabezados) para mostrar texto limpio. */
    fun cleanForDisplay(raw: String): String = raw
        .replace(Regex("\\*{1,3}"), "")
        .replace("`", "")
        .replace(Regex("(?m)^\\s*#{1,6}\\s*"), "")
        .replace(Regex("(?m)^\\s*[-•]\\s+"), "")
        .replace(Regex("(?i)\\bSeed\\s+Studio\\b"), "Seeed Studio")
        .replace(Regex("(?i)\\bPiocreate\\b"), "Piocreat")
        .replace(Regex("(?i)\\bPiocreat(?:\\s+Piocreat)+\\b"), "Piocreat")
        .trim()

    /** Quita la línea de control "MOSTRAR: 1,2" (completa o a medias) del texto del modelo. */
    val marker = Regex("""(?im)(?:^|\s)\s*\**mostrar\b(?:[ \t]*:[ \t]*|[ \t]+(?=\d|ninguno))([^\r\n]*)""")
    private val incomplete = Regex("""(?i)(?:^|\n)\s*\**m(?:o(?:s(?:t(?:r(?:a(?:r)?)?)?)?)?)?\s*$""")

    fun stripMarker(t: String): String = incomplete.replace(
        marker.find(t)?.let { t.take(it.range.first) } ?: t, ""
    ).trimEnd()

    private val leakRegex = Regex(
        "modelo de lenguaje|(creado|entrenado|desarrollado) por (nvidia|investigadores|un equipo)|investigadores de|nemotron|soy una? (ia|inteligencia artificial)|large language",
        RegexOption.IGNORE_CASE
    )

    /** Reemplaza frases donde el modelo revela quién es en realidad. */
    fun sanitizeIdentity(text: String): String {
        val sentences = Regex("[^.!?\\n]+[.!?]?\\s*").findAll(text).map { it.value }.toList()
        if (sentences.none { leakRegex.containsMatchIn(it) }) return text
        val out = StringBuilder()
        var replaced = false
        for (s in sentences) {
            if (leakRegex.containsMatchIn(s)) {
                if (!replaced) out.append("Soy Tero, el asistente de AG Electrónica. ")
                replaced = true
            } else out.append(s)
        }
        return out.toString().trim()
    }

    private val jetsonVariants = "jackson|jason|jaxon|yeison|yetson|yetzon|jetzon|jeston|jetsen|yeston|yeyson|jetsón|yétson"

    /** Corrige errores típicos del dictado: "envidia Jackson" -> "NVIDIA Jetson". */
    fun fixDictation(raw: String): String = raw
        .replace(Regex("""(?i)\bbamb(?:ola|ula|u|ú)\s*-?\s*(?:lab|lap|la)?\b"""), "Bambu Lab")
        .replace(Regex("""(?i)\barduino\s+(?:1|uno|un|juno|huno)\s*-?\s*(?:q|cu|ku)\b"""), "Arduino UNO Q")
        .replace(Regex("""(?i)\b(?:axelera|axel era|acelera ai|aceleratoria)\b"""), "Axelera")
        .replace(Regex("""(?i)\b(?:seed|si|sid)\s+studio\b"""), "Seeed Studio")
        .replace(Regex("""(?i)\bpiocreat[e]?\b|\bpio\s*creat[e]?\b|\bpiocreit\b"""), "Piocreat")
        .replace(Regex("""(?i)\buni\s*-?\s*t\b"""), "UNI-T")
        .replace(Regex("""(?i)\b(?:rasberi|rasberry|raspberi)\s+(?:pai|pi)\b"""), "Raspberry Pi")
        .replace(Regex("""(?i)\besp\s+32\b"""), "ESP32")
        .replace(Regex("\\b(?:envidia|en vidia|nvidia)\\b", RegexOption.IGNORE_CASE), "NVIDIA")
        .replace(Regex("\\b($jetsonVariants)\\b", RegexOption.IGNORE_CASE)) { m ->
            // "Jason/Jackson" solo se corrige si el contexto es de tarjetas NVIDIA
            val v = m.value.lowercase()
            val ambiguous = v == "jason" || v == "jackson" || v == "jaxon"
            if (!ambiguous || Regex("nvidia|orin|nano|xavier|agx|kit", RegexOption.IGNORE_CASE).containsMatchIn(raw.replace("envidia", "nvidia", ignoreCase = true))) "Jetson" else m.value
        }

    private val codeRegex = Regex("\\b[A-Za-z0-9]+(?:[-_/][A-Za-z0-9]+)+\\b|\\b[A-Za-z0-9]{7,}\\b")
    private val numberUnit = Regex("^\\d+[A-Za-z]{1,4}$")

    /**
     * Nombres tipo JETSON-ORIN-NANO-8GB-KIT se leen como palabras ("Jetson Orin Nano 8GB Kit").
     * Códigos opacos como AN80T51 no se deletrean: se remite a la pantalla.
     */
    private fun speakCode(token: String): String {
        if (numberUnit.matches(token) || token.endsWith("KOHMS", ignoreCase = true)) return token
        val parts = token.split(Regex("[-_/]"))
        val hasDigit = token.any { it.isDigit() }
        if (parts.size == 1) {
            return if (hasDigit && token.any { it.isLetter() }) OPAQUE_CODE else token
        }
        val words = parts.count { p -> p.length >= 3 && p.all { it.isLetter() } }
        if (hasDigit && words * 2 < parts.size) return OPAQUE_CODE
        return parts.joinToString(" ") { p ->
            if (p.length >= 3 && p.all { it.isLetter() }) p.lowercase().replaceFirstChar { it.uppercase() } else p
        }
    }

    private val brands = mapOf(
        "CREALITY" to "Creality", "OKAYSTAR" to "Okay Star", "SPRINGER" to "Springer",
        "POWERHD" to "Power HD", "CPCREALITY" to "CP Creality", "SHUTTER" to "Shutter",
        "TIMRS" to "timers", "FUTABA" to "Futaba", "WAVESHARE" to "Waveshare"
    )
    private val preserve = setOf("HDMI", "GPIO", "USB", "GND", "VCC", "PWM", "I2C", "SPI",
        "UART", "TTL", "ADC", "DAC", "RGB", "PCB", "DC", "AC", "ID")
    private val capitals = Regex("""\b\p{Lu}{3,}\b""")
    private val garbage = Regex("""(?i)\b(el modelo que ves en pantalla|marca|ver detalles|escanea el qr(?: de cada opción para consultar precio y existencia\.?)?)\b\.?""")

    /** Correcciones previas a la conversión de mayúsculas y códigos (si no, "1/2W" se lee como código opaco). */
    private fun preSpeech(t: String): String = t
        .replace(Regex("""(?i)\bPiocreat[e]?(?:\s+Piocreat[e]?)+\b"""), "Piocreat")
        .replace(Regex("""(?i)\bPiocreate\b"""), "Piocreat")
        .replace(Regex("""(?i)\bSeee?d\s*Studio\b"""), "Sid Studio")
        .replace(Regex("""(?i)\bSEEED\b"""), "Sid")
        .replace(Regex("""(?i)\bUNI\s*-\s*T\b"""), "Uni ti")
        .replace(Regex("""(?i)(?<![\d.,/])1\s*/\s*2\s*W\b"""), "medio watt")
        .replace(Regex("""(?i)(?<![\d.,/])0?[.,]5\s*W\b"""), "medio watt")
        .replace(Regex("""(?i)(?<![\d.,/])1\s*/\s*4\s*W\b"""), "un cuarto de watt")
        .replace(Regex("""(?i)(?<![\d.,/])1\s*W\b"""), "un watt")
        .replace(Regex("""(?i)(?<![\d.,/])(\d+(?:[.,]\d+)?)\s*W\b"""), "$1 watts")
        .replace(Regex("""(?i)(?<![\d.,/])1\s*KG\b"""), "un kilogramo")
        .replace(Regex("""\bE\s*/\s*S\b"""), "entradas y salidas")
        .replace(Regex("""(?i)\bI\s*/\s*O\b"""), "entradas y salidas")

    fun formatForSpeech(rawText: String): String {
        val normalized = capitals.replace(preSpeech(rawText)) { match ->
            val word = match.value
            brands[word] ?: if (word in preserve) word else word.lowercase().replaceFirstChar { it.uppercase() }
        }
        var text = cleanForDisplay(stripMarker(normalized))
            .replace(garbage, " ")
            .replace(Regex("""(?i)\b12\s*MP\b"""), "doce megapíxeles")
            .replace(Regex("""(?i)(\d+)\s*MP\b"""), "$1 megapíxeles")
            .replace(Regex("""(?i)(\d+)\s*KG\b"""), "$1 kilogramos")
            .replace(Regex("""(?i)(\d+)\s*mm\b"""), "$1 milímetros")
            .replace(Regex("""(?i)\bPOS\b"""), "positivo")
            .replace(Regex("""(?i)\bNEG\b"""), "negativo")
            .replace(Regex("https?://\\S+"), "nuestro sitio web agelectronica punto com")
            .let { codeRegex.replace(it) { m -> speakCode(m.value) } }
            // Evita "el el modelo que ves en pantalla"
            .replace(Regex("\\b(?:el|la|los|las|un|una)\\s+$OPAQUE_CODE", RegexOption.IGNORE_CASE), OPAQUE_CODE)
            .replace(Regex("[*#_`~>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val replacements = listOf(
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*[uµ]F\\b", RegexOption.IGNORE_CASE) to "$1 microfaradios",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*nF\\b", RegexOption.IGNORE_CASE) to "$1 nanofaradios",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*pF\\b", RegexOption.IGNORE_CASE) to "$1 picofaradios",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*VAC\\b", RegexOption.IGNORE_CASE) to "$1 volts de corriente alterna",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*VDC\\b", RegexOption.IGNORE_CASE) to "$1 volts de corriente directa",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*V\\b") to "$1 volts",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*mA\\b") to "$1 miliamperes",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*A\\b") to "$1 amperes",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*(?:kΩ|KOHMS?)\\b", RegexOption.IGNORE_CASE) to "$1 kilohms",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*(?:Ω|OHMS?)\\b", RegexOption.IGNORE_CASE) to "$1 ohms",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*MHz\\b", RegexOption.IGNORE_CASE) to "$1 megahertz",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*GHz\\b", RegexOption.IGNORE_CASE) to "$1 gigahertz",
            Regex("\\b(\\d+(?:\\.\\d+)?)\\s*kHz\\b", RegexOption.IGNORE_CASE) to "$1 kilohertz",
            Regex("\\bAG\\s+Electrónica\\b", RegexOption.IGNORE_CASE) to "A G Electrónica",
            Regex("\\bS\\.A\\.P\\.I\\.\\s*de\\s*C\\.V\\.\\b", RegexOption.IGNORE_CASE) to "SAPI de C V",
            Regex("\\bSAPI\\s*de\\s*C\\.?V\\.?\\b", RegexOption.IGNORE_CASE) to "SAPI de C V",
            Regex("\\bPCB\\b") to "P C B",
            Regex("\\bSMD\\b") to "S M D",
            Regex("\\bGPIO\\b") to "G P I O",
            Regex("\\bSBC\\b") to "S B C",
            Regex("\\bIoT\\b") to "I o T",
            Regex("\\bLiDAR\\b", RegexOption.IGNORE_CASE) to "Láidar",
            Regex("\\b(\\d+)\\s*GB\\b", RegexOption.IGNORE_CASE) to "$1 gigas",
            Regex("\\b(\\d+)\\s*MB\\b", RegexOption.IGNORE_CASE) to "$1 megas",
            Regex("\\b(\\d+)\\s*TB\\b", RegexOption.IGNORE_CASE) to "$1 teras",
            Regex("\\bNVIDIA\\b", RegexOption.IGNORE_CASE) to "Envidia",
            Regex("\\bJetson\\b", RegexOption.IGNORE_CASE) to "Yétson",
            Regex("\\bRaspberry Pi\\b", RegexOption.IGNORE_CASE) to "Raspberi Pai",
            Regex("\\bUSB\\b") to "U S B",
            Regex("\\bTERO\\b") to "Tero",
            Regex("\\bNIM\\b") to "Nim",
            Regex("\\bIA\\b") to "inteligencia artificial",
            Regex("(?i)\\bprecision\\b") to "precisión",
            Regex("(?i)\\bWatts\\b") to "watts"
        )

        for ((pattern, repl) in replacements) {
            text = pattern.replace(text, repl)
        }
        return text.replace(OPAQUE_CODE, "").replace(Regex("\\s+"), " ").trim()
    }
}
