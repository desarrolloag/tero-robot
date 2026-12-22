package com.agelectronica.doctor4assistant.domain.orchestrator

import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import com.agelectronica.doctor4assistant.voice.TechnicalSpeechFormatter

/** Se valida el turno completo antes de publicar o encolar voz: nunca se narra un borrador. */
data class TurnPlan(val text: String, val products: List<ProductRecord>) {
    companion object {
        private val reference = Regex("""\[(\d+)]""")
        private val boundary = Regex("""(?<=[.!?])\s+|\n+""")
        private const val RETRY = "No recibí una respuesta completa. ¿Puedes repetir la pregunta?"

        private fun String.substringBeforeLastUnclosedReference() = replace(Regex("""\[\d*$"""), "").trim()

        fun resolve(raw: String, candidates: List<ProductRecord>, failed: Boolean = false): TurnPlan {
            val body = TechnicalSpeechFormatter.cleanForDisplay(
                TechnicalSpeechFormatter.sanitizeIdentity(TechnicalSpeechFormatter.stripMarker(raw))
            )
            val sentences = body.split(boundary).filter(String::isNotBlank).take(4)
            val control = TechnicalSpeechFormatter.marker.find(raw)?.groupValues?.get(1)?.trim()
            if (control.equals("NINGUNO", ignoreCase = true) || candidates.isEmpty()) {
                val answer = if (failed) "" else sentences.filterNot(reference::containsMatchIn)
                    .joinToString(" ").substringBeforeLastUnclosedReference()
                return TurnPlan(answer.ifBlank {
                    if (failed) "No pude conectarme. Inténtalo de nuevo en un momento."
                    else if (control != null) "No encontré una opción adecuada. ¿Qué características necesitas?"
                    else RETRY
                }, emptyList())
            }

            // Las referencias inline sobreviven al corte del último token y tienen prioridad.
            // Si hay referencias solo después del límite, no rescatar el marcador de esa quinta frase.
            val inline = reference.containsMatchIn(body)
            val selected = when {
                inline -> sentences.flatMap { sentence ->
                    reference.findAll(sentence).map { it.groupValues[1] }.toList()
                }
                control != null -> control.split(',').map(String::trim)
                else -> candidates.indices.map { (it + 1).toString() }
            }.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 1..candidates.size } }
                .distinct().take(3)
            if (selected.isEmpty()) return TurnPlan(RETRY, emptyList())

            // No mezclar nombres libres del modelo con fichas deducidas. La misma posición
            // identifica la descripción pronunciada, la tarjeta y el enlace del QR.
            val products = selected.map { candidates[it - 1] }
            val names = products.mapIndexed { index, product ->
                val description = product.ces.substringBefore(". ").substringBefore(";")
                    .replace(Regex("""\s+"""), " ").trim().trimEnd('.', '!', '?')
                    .ifBlank { product.numParte }
                val short = if (description.length <= 110) description else
                    description.take(110).substringBeforeLast(' ')
                "Opción ${index + 1}: $short."
            }
            val closing = if (failed) "Sin conexión, te muestro coincidencias para revisar en pantalla."
                else "Escanea el QR de cada opción para consultar precio y existencia."
            return TurnPlan((names + closing).joinToString(" "), products)
        }
    }
}
