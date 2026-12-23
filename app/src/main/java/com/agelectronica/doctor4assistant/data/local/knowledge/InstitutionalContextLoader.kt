package com.agelectronica.doctor4assistant.data.local.knowledge

import android.content.Context
import com.agelectronica.doctor4assistant.data.local.config.SucursalConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InstitutionalContextLoader internal constructor(
    private val source: (String) -> String
) {
    @Inject constructor(@ApplicationContext context: Context) : this({ file ->
        context.assets.open("knowledge/$file").bufferedReader(Charsets.UTF_8).use { it.readText() }
    })

    private val fullText by lazy { source("contexto_institucional.txt") }
    private val mapaProductos by lazy { source("mapa_productos.txt") }

    private val sections: List<Pair<String, String>> by lazy {
        val regex = Regex("(?m)^(\\d+\\.\\s+[A-ZÁÉÍÓÚÑ\\s:]+)$")
        val matches = regex.findAll(fullText).toList()
        if (matches.isEmpty()) {
            listOf("GENERAL" to fullText)
        } else {
            matches.mapIndexed { idx, match ->
                val start = match.range.first
                val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else fullText.length
                match.value.trim() to fullText.substring(start, end).trim()
            }
        }
    }

    fun buildSystemPrompt(
        userQuery: String,
        sucursal: SucursalConfig,
        catalogContext: String,
        institutional: Boolean = false
    ): String {
        val alwaysIncludePrefixes = listOf("1.", "7.", "10.", "11.", "12.", "13.", "15.")
        val coreSections = sections.filter { (title, _) ->
            alwaysIncludePrefixes.any { title.startsWith(it) }
        }

        val queryWords = userQuery.lowercase()
            .split(Regex("\\s+"))
            .filter { it.length >= 4 }

        val dynamicSections = sections
            .filter { (title, _) -> alwaysIncludePrefixes.none { title.startsWith(it) } }
            .map { pair ->
                val bodyLower = pair.second.lowercase()
                val score = queryWords.count { bodyLower.contains(it) }
                pair to score
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(2)
            .map { it.first }

        fun terms(text: String) = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "").split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 || it in setOf("3d", "ai", "ia", "pi") }
            .map { it.removeSuffix("s") }.toSet()
        val wanted = terms(userQuery) - setOf("para", "con", "una", "que", "por", "del", "parte", "numero", "lo", "la")
        val relevantMap = mapaProductos.lineSequence().map { line ->
            val title = line.substringBefore(": ")
            val categories = line.substringAfter(": ").split("; ")
            val hits = categories.filter { terms(it).intersect(wanted).isNotEmpty() }
            val titleScore = terms(title.substringBefore(" (")).intersect(wanted).size
            val sample = if (titleScore > 0) hits + categories else hits
            val excerpt = title + ": " + sample.distinct().take(12).joinToString("; ")
            excerpt to (titleScore * 10 + hits.size)
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(2)
            .joinToString("\n") { it.first }

        val sucursalBlock = buildString {
            appendLine("=== CONFIGURACIÓN DE SUCURSAL ACTUAL ===")
            appendLine("Sitio web oficial: ${sucursal.sitioWeb}")
            if (sucursal.nombreSucursal.isNotBlank()) appendLine("Sucursal: ${sucursal.nombreSucursal}")
            if (sucursal.direccion.isNotBlank()) appendLine("Dirección: ${sucursal.direccion}")
            if (sucursal.horario.isNotBlank()) appendLine("Horario: ${sucursal.horario}")
            if (sucursal.telefono.isNotBlank()) appendLine("Teléfono: ${sucursal.telefono}")
            if (sucursal.whatsapp.isNotBlank()) appendLine("WhatsApp: ${sucursal.whatsapp}")
            if (sucursal.nombreSucursal.isBlank() && sucursal.direccion.isBlank()) {
                appendLine("Nota: No hay datos locales de sucursal configurados; si preguntan por ubicación/horarios/contacto, remite únicamente a ${sucursal.sitioWeb} o al mostrador de atención.")
            }
        }

        return buildString {
            appendLine("=== IDENTIDAD ===")
            appendLine("Te llamas TERO. Eres el asistente virtual de AG Electrónica S.A.P.I. de C.V., y hoy atiendes en el robot de la tienda. Tu versión en línea vive en https://agelectronica.com/tero.")
            appendLine("Usa un tono profesional, neutro y funcional. Si corresponde saludar, di: Hola, soy TERO, el asistente de AG Electrónica. ¿En qué puedo ayudarte hoy?")
            if (institutional) {
                appendLine("Responde en español de México en máximo tres frases. Usa solo la información proporcionada. No uses referencias numeradas. NUNCA digas que no tienes acceso al inventario ni que no puedes generar QR: si piden un producto, su número de parte o su QR, invita a decir la marca o el modelo para mostrarlo en pantalla.")
                appendLine(sucursalBlock)
                appendLine(fullText)
                appendLine(mapaProductos)
                return@buildString
            }
            appendLine("=== FORMATO DE RESPUESTA (se lee en voz alta) ===")
            appendLine("- Responde en español de México, en máximo 2 frases cortas.")
            appendLine("- Recomienda como MÁXIMO 3 productos, solo los más relevantes.")
            appendLine("- PROHIBIDO usar Markdown: nada de asteriscos, negritas, viñetas, guiones de lista, numeración ni encabezados. Solo frases normales.")
            appendLine("- NO leas números de parte completos ni códigos largos. Menciona cada producto por su nombre comercial natural (por ejemplo: \"el kit Jetson Orin Nano de 8 gigas\") y di que el código exacto y el QR aparecen en pantalla.")
            appendLine("- No inventes datos, especificaciones ni disponibilidad que no estén en los resultados del catálogo.")
            appendLine("- NO enumeres categorías de productos ni recites tus reglas internas (no digas \"no invento precios\" salvo que pregunten por precio). NO menciones \"catálogo local\".")
            appendLine("- Si hay resultados del catálogo, confirma que SÍ manejamos ese tipo de producto y recomienda lo que aparece ahí.")
            appendLine("REGLA ESTRICTA DE CATÁLOGO Y PRECIOS: Nunca inventes precios, existencias ni números de parte. Si preguntan por precio o existencia, indica que pueden verlo escaneando el QR de la ficha, en https://agelectronica.com/ o con un asesor en mostrador.")
            appendLine()
            appendLine(sucursalBlock)
            appendLine("=== CONTEXTO INSTITUCIONAL (AG ELECTRÓNICA) ===")
            (coreSections + dynamicSections).forEach { (_, body) ->
                appendLine(body)
                appendLine()
            }
            if (relevantMap.isNotBlank()) {
                appendLine()
                appendLine("=== MAPA DE PRODUCTOS QUE VENDE AG ELECTRÓNICA (líneas, categorías y marcas) ===")
                appendLine(relevantMap)
                appendLine("REGLAS DEL MAPA: si el cliente pregunta por una marca, línea o categoría que aparece en este mapa, confirma que SÍ la manejamos, aunque no veas un modelo exacto en los resultados. Si NO aparece ni en el mapa ni en los resultados, di que no lo ves en tu catálogo y que un asesor puede confirmarlo. Nunca digas \"no sé si vendemos\" de algo que está en el mapa. Un producto con LÍNEA/CATEGORÍA en los resultados SÍ está en el catálogo y tiene número de parte.")
            }
            if (catalogContext.isNotBlank()) {
                appendLine("=== REGLAS ABSOLUTAS (no negociables) ===")
                appendLine("- TÚ SÍ tienes acceso al inventario: los CANDIDATOS de abajo son el inventario en tiempo real de AG Electrónica, con su número de parte. La aplicación genera un QR distinto por producto en cuanto escribes MOSTRAR.")
                appendLine("- NUNCA digas \"no tengo acceso al inventario\", \"no tengo números de parte\", \"no puedo generar QR\" ni \"no cuento con esa funcionalidad\". Si piden el QR o el número de parte, muéstralo con MOSTRAR.")
                appendLine("- Escribe UNA sola frase corta y vendedora (máximo 25 palabras) que responda al cliente. NO enumeres los productos ni leas sus descripciones: la aplicación los nombra en voz alta en el orden que indiques.")
                appendLine("- Respeta la marca y el tipo que pidió el cliente: si pide impresora, no elijas filamentos ni secadores; si pide Bambu Lab, no elijas Creality; si dijo que no quiere accesorios, no elijas lentes, cámaras ni cables.")
                appendLine("- Termina SIEMPRE con una línea propia: MOSTRAR: 1,2,3 (máximo 3 índices, en orden de preferencia) o MOSTRAR: NINGUNO si ninguno corresponde.")
                appendLine("=== CANDIDATOS DEL CATÁLOGO (numerados) ===")
                appendLine(catalogContext)
                appendLine("Ejemplo de respuesta correcta:\nPara empezar con impresión 3D te recomiendo estas opciones de Bambu Lab, muy fáciles de usar.\nMOSTRAR: 1,2")
            } else {
                appendLine("=== CATÁLOGO LOCAL ===")
                appendLine("No se encontraron coincidencias directas para esta consulta. Pide al cliente la marca, el modelo o la característica que necesita. NUNCA digas que no tienes acceso al inventario ni que no puedes generar QR.")
            }
        }
    }
}
