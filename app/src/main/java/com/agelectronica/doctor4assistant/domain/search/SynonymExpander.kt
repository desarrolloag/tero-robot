package com.agelectronica.doctor4assistant.domain.search

import com.agelectronica.doctor4assistant.domain.plainText
import kotlinx.serialization.json.Json

class SynonymExpander(json: String) {
    private val rules = Json.decodeFromString<Map<String, String>>(json).map { (aliases, values) ->
        val names = aliases.split('|').map(::plainText).joinToString("|") { Regex.escape(it) }
        val pattern = Regex("""\b(?:$names)s?\b""")
        val alternatives = values.split(" OR ").map(::plainText)
        pattern to alternatives
    }

    // Las expresiones se construyen solo con palabras normalizadas y entrecomilladas.
    fun expand(query: String): Pair<String, List<String>> {
        var rest = plainText(query).replace("sensor de temperatura", "sensor temperatura")
            .replace("motor de pasos", "motor pasos")
            .replace("placa desarrollo", "placa de desarrollo")
            .replace("ia borde", "ia en el borde")
        val groups = mutableListOf<String>()
        for ((pattern, alternatives) in rules) {
            val hit = pattern.find(rest) ?: continue
            rest = pattern.replace(rest, " ")
            val options = (alternatives + hit.value).distinct().filter { it.isNotBlank() }
            groups += options.joinToString(" OR ", "(", ")") { "\"$it\"*" }
        }
        return rest to groups
    }
}
