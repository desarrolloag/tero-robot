package com.agelectronica.doctor4assistant.domain

import java.text.Normalizer

enum class Intent { INSTITUTIONAL, PRODUCT }

internal fun plainText(text: String): String = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    .replace(Regex("""\p{M}+"""), "").replace(Regex("[^a-z0-9]+"), " ").trim()

object IntentClassifier {
    private val corporate = Regex("""\b(que (marcas?|lineas?|venden?|vendes|manejan?|manejas|tienen de|categorias?)|horarios?|donde estan|factur\w*|como pago|pagos?|envios?|sucursales?|sucursal|garantias?|direccion)\b""")
    private val overview = Regex("""\b(vendes|venden|manejas|manejan|tienen|ofrecen|distribuyen)\b""")
    private val general = Regex("""\b(marcas?|lineas?|categorias?)\b""")
    private val code = Regex("""\b(?=[a-z0-9]*[a-z])(?=[a-z0-9]*\d)[a-z0-9]+\b""")
    private val product = Regex("""\b(axelera|metis|dmx|controlador|qr|sku|numero de parte|piocreat|elegoo|uni t|unit|anycubic|esp32|esp|impresion 3d|resina|secador|nvidia|jetson|orin|raspberry|raspi|rpi|orange pi|rock pi|seeed|dfrobot|arduino|creality|bambu ?lab|waveshare|hailo|coral|xiao|powerhd|futaba|sbc|single board computer|mini (computadora|pc)|placa|edge ai|ia en el borde|(?:ai|inteligencia artificial) embebida|impresora|filamento|sensor|termometro|motor|stepper|paso a paso|micro ?controlador|servo(?:motor)?|capacitor|condensador|resistencia|transistor|diodo|relevador|rele|led|bateria|camara|accesorio|lente|cable|carcasa|montura|fuente|adaptador|conector|modulo|voltaje|volt|corriente|amperio|pin|protocolo|gpio|spi|uart|usb|hdmi|wifi|bluetooth|mosfet|robot|dron|tarjeta|kit|pantalla|multimetro|osciloscopio|soldadura|bocina|potenciometro|display|sop|dip|positivo|negativo)(?:es|s)?\b|\b\d+ (v|ma|a|uf|nf|ohms?|mm|gb|mhz|mp|kg)\b""")
    private val followUp = Regex("""\b(otros?|otras?|mas|alternativas?|eso no|no (quiero|me interesa|te pedi|me entendiste)|el anterior|cuanto cuesta|ese|esa|qr|codigo|numero de parte|dame (uno|una|dos|tres)|primero|segundo|tercero)\b""")

    fun classify(query: String, history: List<String>): Intent {
        val q = plainText(query)
        if (corporate.containsMatchIn(q) || (overview.containsMatchIn(q) && general.containsMatchIn(q)))
            return Intent.INSTITUTIONAL
        if (code.containsMatchIn(q) || product.containsMatchIn(q)) return Intent.PRODUCT
        if (followUp.containsMatchIn(q) && history.lastOrNull()?.let { classify(it, emptyList()) } == Intent.PRODUCT)
            return Intent.PRODUCT
        return Intent.INSTITUTIONAL
    }
}
