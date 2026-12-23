package com.agelectronica.doctor4assistant.domain.search

import com.agelectronica.doctor4assistant.data.local.db.CatalogDatabaseHelper
import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.agelectronica.doctor4assistant.domain.orchestrator.*
import com.agelectronica.doctor4assistant.domain.plainText
import com.agelectronica.doctor4assistant.voice.TechnicalSpeechFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

internal fun interface CatalogQuery {
    fun read(sql: String, args: Array<String>): List<List<String>>
}

@Singleton
class HybridProductSearchUseCase internal constructor(
    private val queryDb: CatalogQuery,
    private val synonyms: SynonymExpander = SynonymExpander("{}")
) {
    @Inject constructor(helper: CatalogDatabaseHelper, @ApplicationContext context: Context) : this(CatalogQuery { sql, args ->
        helper.getReadableDatabase().rawQuery(sql, args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it).orEmpty() })
            }
        }
    }, SynonymExpander(context.assets.open("config/synonyms.json").bufferedReader().use { it.readText() }))

    private val stopWords = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del",
        "para", "por", "con", "sin", "en", "sobre", "que", "cual", "tienen",
        "tienes", "busco", "necesito", "quiero", "dame", "muestra", "precio",
        "costo", "cuanto", "cuesta", "hay", "disponible", "componente", "parte",
        "numero", "codigo", "modelo", "como", "estas", "esta", "gracias", "adios", "bien", "tal", "favor",
        "vendes", "venden", "vende", "productos", "producto", "equipos", "equipo", "manejan", "cuentan", "dispositivos", "articulos",
        "manejas", "ofrecen", "distribuyen", "muestrame", "recomiendame", "dime", "conoces",
        "marca", "marcas", "linea", "lineas", "categoria", "categorias", "cosas", "articulo",
        "no", "me", "te", "pedi", "interesa", "entendiste", "eso", "otros", "otras", "otro", "otra", "mas", "pero", "sino", "mejor",
        "hola", "buenos", "dias", "tardes", "noches",
        "qr", "qrs", "sku", "skus", "codigos", "escanear", "ensename", "pasame"
    )

    private fun tokens(text: String) = expandQuery(text).split(Regex("""\s+"""))
        .map { plain(it.trim(',', '.', ';', ':', '?', '!', '"', '\'')) }
        .filter { (it.length >= 2 || it.toIntOrNull() != null) && it !in stopWords }.take(16)

    internal fun adjustment(part: String): Double {
        val words = categoryWords(plainText(part).substringBefore(" para ").substringBefore(" compatible "))
        val principal = words.any { it in setOf("kit", "placa", "modulo") }
        val accessory = words.any { it in accessories }
        val penalty = if (accessory && !principal) 3.0 else 0.0
        val bonus = principal || words.any { it in setOf("computadora", "impresora", "robot", "sensor") } ||
            ("camara" in words && !accessory)
        return (if (bonus) 2.0 else 0.0) - penalty
    }

    suspend fun search(
        query: String, limit: Int = 8, history: List<String> = emptyList(),
        excluded: SearchExclusions = SearchExclusions()
    ): List<ProductRecord> = withContext(Dispatchers.IO) {
        if (limit <= 0 || query.isBlank()) return@withContext emptyList()
        val available = { word: String -> excluded.terms.isEmpty() || categoryWords(word).none { it in excluded.terms } }
        val current = tokens(query).filter(available)
        val previous = if (current.size < 2) history.asReversed().take(3).map { tokens(it).filter(available) }
            .firstOrNull { it.isNotEmpty() }.orEmpty() else emptyList()
        val rawTokens = current.ifEmpty { previous }
        if (rawTokens.isEmpty()) return@withContext emptyList()
        val results = LinkedHashMap<Long, ProductRecord>()
        val pool = maxOf(limit, 60) + excluded.skus.size

        val wanted = plainText(expandQuery(query))
        val brand = requestedBrand(wanted)
        val printerQuery = Regex("""\b(impresoras?|printer|fdm)\b""").containsMatchIn(wanted) &&
            !Regex("""\b(filamentos?|secador|boquillas?|refaccion|repuesto|cama|hotend|resina)\b""").containsMatchIn(wanted)

        fun add(row: List<String>, source: String, score: Double) {
            val id = row[0].toLong()
            if (id in results || row[1] in excluded.skus || !available(row[2] + " " + row[3])) return
            val text = plainText(row[1] + " " + row[2] + " " + row[3])
            // Marca pedida: no mezclar marcas rivales (Bambu Lab ≠ Creality).
            if (brand != null && rivals[brand].orEmpty().any { Regex("""\b$it""").containsMatchIn(text) }) return
            // "Impresora": solo equipos cuyo tipo principal es impresora, no consumibles ni piezas "para impresora".
            if (printerQuery && !plainText(row[3]).startsWith("impresora") && !plainText(row[2]).startsWith("impresora")) return
            val part = if (row[2].isBlank() || row[2] == row[1]) row[3] else row[2]
            results[id] = ProductRecord(id, row[1], row[2], row[3], source, score + adjustment(part), row[4])
        }

        val codeCandidates = rawTokens
            .filter { plain(it) !in stopWords }
            .filter { token -> token.any { it.isDigit() } || token.contains('-') || (token.length >= 4 && rawTokens.size == 1) }
            .map { normalizeCode(it) }
            .filter { it.length >= 2 }
            .distinct()

        // Completar todos los exactos antes de aceptar prefijos de otro término.
        val columns = "id, num_parte, parte, ces, ruta"
        for (prefix in listOf(false, true)) {
            for (code in codeCandidates) {
                if (results.size >= limit) break
                if (prefix && (code.length < 3 || code.none(Char::isDigit))) continue
                val op = if (prefix) "LIKE" else "="
                val arg = if (prefix) "$code%" else code
                queryDb.read(
                    "SELECT $columns FROM products WHERE code_norm $op ? OR parte_norm $op ? ORDER BY id LIMIT ?",
                    arrayOf(arg, arg, pool.toString())
                ).forEach { row ->
                    if (prefix) add(row, "PREFIX_CODE", 85.0) else add(row, "EXACT_CODE", 100.0)
                }
            }
        }

        // Frase literal ("arduino uno q", "impresora 3d bambulab"): conserva letras sueltas que FTS5 descarta,
        // así UNO Q no se confunde con VENTUNO Q.
        val phrase = wanted.split(' ').filter { it.isNotBlank() && it !in stopWords }.joinToString(" ")
        if (results.size < limit && phrase.count { it == ' ' } >= 1 && phrase.length >= 6) {
            queryDb.read(
                "SELECT $columns FROM products WHERE (' ' || lower(ces) || ' ') LIKE ? ORDER BY CASE WHEN lower(ces) LIKE ? THEN 0 ELSE 1 END, id LIMIT ?",
                arrayOf("% $phrase %", "$phrase%", pool.toString())
            ).forEach { row ->
                if (plainText(row[3]).contains("para $phrase")) return@forEach
                add(row, "PHRASE", if (plainText(row[3]).startsWith(phrase)) 95.0 else 90.0)
            }
        }

        val (rest, groups) = synonyms.expand(rawTokens.joinToString(" "))
        fun clauses(text: String) = plainText(text).split(' ').filter { (it.length >= 2 || it.toIntOrNull() != null) && it !in stopWords }
            .map { "\"${stem(it)}\"*" }.distinct()
        val primary = clauses(rest)
        val extra = if (current.isNotEmpty()) clauses(previous.joinToString(" ")) else emptyList()
        val terms = (primary + groups).distinct()
        fun fullText(operator: String, score: Double, parts: List<String> = terms) {
            val match = parts.joinToString(" $operator ")
            queryDb.read(
                """
                SELECT p.id, p.num_parte, p.parte, p.ces, p.ruta,
                       bm25(products_fts, 10.0, 8.0, 1.0, 2.0) - 3.0 * p.en_arbol +
                       CASE WHEN p.ces LIKE '%(FAMILIA)' THEN 6.0 ELSE 0.0 END AS relevance
                FROM products_fts f JOIN products p ON p.id = f.rowid
                WHERE products_fts MATCH ? ORDER BY relevance, p.id LIMIT ?
                """.trimIndent(), arrayOf(match, pool.toString())
            ).forEach { add(it, "FTS5_$operator", score - it[5].toDouble()) }
        }
        if (results.size < limit && terms.isNotEmpty() && extra.isNotEmpty())
            fullText("AND", 75.0, (terms + extra).distinct())
        if (results.size < limit && terms.isNotEmpty()) fullText("AND", 70.0)
        if (results.size < min(limit, 3) && groups.isNotEmpty() && primary.isNotEmpty())
            fullText("AND", 65.0, primary)
        if (results.size < min(limit, 3) && terms.size > 1) fullText("OR", 40.0)

        if (results.size < min(limit, 3)) {
            for (code in codeCandidates.filter { it.length in 4..80 }) {
                if (results.size >= limit) break
                queryDb.read(
                    "SELECT $columns, code_norm FROM products WHERE code_norm LIKE ? ORDER BY id LIMIT 250",
                    arrayOf("${code.take(2)}%")
                ).map { it to levenshtein(code, it[5]) }
                    .filter { it.second <= (if (code.length <= 5) 1 else 2) }
                    .sortedBy { it.second }
                    .forEach { (row, distance) -> add(row, "FUZZY_CODE", 30.0 - distance) }
            }
        }
        // Respaldo para "impresora": si el filtro dejó pocas, traer equipos cuyo tipo principal es impresora.
        if (printerQuery && results.size < min(limit, 3)) {
            val brandArg = if (brand != null) "%$brand%" else "%"
            queryDb.read(
                "SELECT $columns FROM products WHERE lower(ces) LIKE 'impresora%' AND lower(replace(ces, ' ', '')) LIKE ? ORDER BY id LIMIT ?",
                arrayOf(brandArg, pool.toString())
            ).forEach { add(it, "FTS5_OR", 35.0) }
        }
        val priority = listOf("EXACT_CODE", "PHRASE", "PREFIX_CODE", "FTS5_AND", "FTS5_OR", "FUZZY_CODE")
        results.values.sortedWith(compareBy<ProductRecord> { priority.indexOf(it.matchSource) }
            .thenByDescending { it.score }).take(limit)
    }

    // Nombres equivalentes y formas habladas -> como aparecen en el catálogo
    private val rivals = mapOf(
        "bambulab" to listOf("creality", "cr-", "elegoo", "anycubic"),
        "creality" to listOf("bambulab", "bambu", "elegoo", "anycubic"),
        "elegoo" to listOf("creality", "bambulab", "anycubic"),
        "raspberry" to listOf("orange pi", "orangepi"),
        "orangepi" to listOf("raspberry")
    )

    private fun requestedBrand(q: String): String? = when {
        "bambulab" in q -> "bambulab"
        "creality" in q -> "creality"
        "elegoo" in q -> "elegoo"
        "raspberry" in q -> "raspberry"
        Regex("""\borange ?pi\b""").containsMatchIn(q) -> "orangepi"
        else -> null
    }

    private fun expandQuery(q: String): String = TechnicalSpeechFormatter.fixDictation(q)
        .replace(Regex("(?i)bamb[uú]\\s*-?\\s*lab"), "bambulab")
        .replace(Regex("(?i)\\b(raspi|rpi|rasberry|raspbery|frambuesa)\\b"), "raspberry")
        .replace(Regex("(?i)\\b(\\d+)\\s*(gigas?|gigabytes?|gb)\\b"), "$1gb")
        .replace(Regex("(?i)\\b(\\d+)\\s*(megas?|megabytes?|mb)\\b"), "$1mb")

    // Singular aproximado para que "tarjetas" encuentre "tarjeta"
    private fun stem(t: String): String = when {
        t.length > 6 && t.endsWith("es") -> t.dropLast(2)
        t.length > 4 && t.endsWith("s") -> t.dropLast(1)
        else -> t
    }

    // minúsculas y sin acentos
    private fun plain(word: String): String =
        java.text.Normalizer.normalize(word.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .trim('¿', '¡', '?', '!', ',', '.')

    private fun normalizeCode(raw: String): String {
        return raw.uppercase().replace(Regex("[^A-Z0-9]"), "")
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }
}
