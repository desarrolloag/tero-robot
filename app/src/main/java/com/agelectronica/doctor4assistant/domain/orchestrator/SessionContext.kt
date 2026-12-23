package com.agelectronica.doctor4assistant.domain.orchestrator

import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import com.agelectronica.doctor4assistant.domain.plainText

internal val accessories = setOf("lente", "cable", "carcasa", "montura", "soporte", "tornillo", "adaptador", "refaccion", "funda", "correa", "enchufe", "conector",
    "filamento", "secador", "consumible", "repuesto", "cartucho", "bobina", "boquilla")
private val boardExclusions = setOf("lente", "carcasa", "montura", "cable", "fuente", "adaptador")
private val categories = accessories + boardExclusions + setOf("camara", "sensor", "motor", "servo", "impresora", "filamento", "bateria", "capacitor", "resistencia", "pantalla", "modulo", "placa", "kit")
internal fun categoryWords(text: String): Set<String> = plainText(text).split(' ').map { word ->
    when {
        word.removeSuffix("es") in categories -> word.removeSuffix("es")
        else -> word.removeSuffix("s")
    }
}.toSet()

data class SearchExclusions(val skus: Set<String> = emptySet(), val terms: Set<String> = emptySet())

class SessionContext {
    val excludedSkus = mutableSetOf<String>()
    val excludedTerms = mutableSetOf<String>()
    var lastShownSkus: List<String> = emptyList()
        private set
    private var lastCategories = emptySet<String>()
    private val rejected = Regex("""\b(no quiero|no me interesa|eso no|no te pedi|no me entendiste)\b""")
    private val noAccessories = Regex("""\b(no|sin|nada de|ningun|ninguna)\s+(quiero\s+)?(accesorios?|refacciones|consumibles|lentes?)\b""")
    private val board = Regex("""\b(sbc|mini computadoras?|mini pc|placas?|single board computer)\b""")

    fun remember(products: List<ProductRecord>) {
        lastShownSkus = products.take(3).map { it.numParte }
        lastCategories = products.take(3).mapNotNull { product ->
            categoryWords(product.parte + " " + product.ces).firstOrNull { it in categories }
        }.toSet()
    }

    // Tomar una instantánea antes de enviar la búsqueda al hilo de E/S.
    fun prepare(query: String): SearchExclusions {
        val q = plainText(query)
        val match = rejected.find(q)
        if (match != null) {
            excludedSkus += lastShownSkus
            val negative = q.substring(match.range.last + 1).split(Regex("""\b(pero|sino|busco|quiero|necesito|dame|mejor)\b""")).first()
            val explicit = categoryWords(negative).intersect(categories)
            excludedTerms += explicit.ifEmpty { lastCategories - categoryWords(q) }
        } else {
            // Un pedido explícito posterior permite volver a buscar esa categoría.
            excludedTerms.removeAll(categoryWords(q))
        }
        // "no accesorios" / "sin accesorios": quitar consumibles, lentes, cámaras y láseres del resultado.
        if (noAccessories.containsMatchIn(q)) excludedTerms += accessories + setOf("camara", "laser", "accesorio")
        if (board.containsMatchIn(q) && (match != null || categoryWords(q).intersect(boardExclusions).isEmpty()))
            excludedTerms += boardExclusions
        return SearchExclusions(excludedSkus.toSet(), excludedTerms.toSet())
    }

    fun reset() {
        excludedSkus.clear()
        excludedTerms.clear()
        remember(emptyList())
    }
}
