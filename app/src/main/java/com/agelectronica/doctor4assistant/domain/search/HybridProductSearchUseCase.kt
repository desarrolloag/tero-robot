package com.agelectronica.doctor4assistant.domain.search

import com.agelectronica.doctor4assistant.data.local.db.CatalogDatabaseHelper
import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

internal fun interface CatalogQuery {
    fun read(sql: String, args: Array<String>): List<List<String>>
}

@Singleton
class HybridProductSearchUseCase internal constructor(private val queryDb: CatalogQuery) {
    @Inject constructor(helper: CatalogDatabaseHelper) : this(CatalogQuery { sql, args ->
        helper.getReadableDatabase().rawQuery(sql, args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it).orEmpty() })
            }
        }
    })

    private val stopWords = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del",
        "para", "por", "con", "sin", "en", "sobre", "que", "cual", "tienen",
        "tienes", "busco", "necesito", "quiero", "dame", "muestra", "precio",
        "costo", "cuanto", "cuesta", "hay", "disponible", "componente", "parte",
        "numero", "codigo", "modelo", "como", "estas", "esta", "gracias", "adios", "bien", "tal", "favor",
        "vendes", "venden", "vende", "productos", "producto", "equipos", "equipo", "manejan", "cuentan", "dispositivos", "articulos",
        "hola", "buenos", "dias", "tardes", "noches"
    )

    suspend fun search(query: String, limit: Int = 8): List<ProductRecord> = withContext(Dispatchers.IO) {
        val trimmed = expandQuery(query.trim())
        if (trimmed.isEmpty()) return@withContext emptyList()
        val words = trimmed.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.all { plain(it) in stopWords }) return@withContext emptyList()

        if (limit <= 0) return@withContext emptyList()
        val results = LinkedHashMap<Long, ProductRecord>()

        fun add(row: List<String>, source: String, score: Double) {
            val id = row[0].toLong()
            results.putIfAbsent(id, ProductRecord(id, row[1], row[2], row[3], source, score, row[4]))
        }

        val rawTokens = trimmed.split(Regex("\\s+"))
            .map { it.trim(',', '.', ';', ':', '?', '!', '"', '\'') }
            .filter { it.isNotEmpty() }

        val codeCandidates = rawTokens
            .filter { plain(it) !in stopWords }
            .filter { token -> token.any { it.isDigit() } || token.contains('-') || token.length >= 4 }
            .map { normalizeCode(it) }
            .filter { it.length >= 2 }
            .distinct()

        // Completar todos los exactos antes de aceptar prefijos de otro término.
        val columns = "id, num_parte, parte, ces, ruta"
        for (prefix in listOf(false, true)) {
            for (code in codeCandidates) {
                if (results.size >= limit) break
                if (prefix && code.length < 3) continue
                val op = if (prefix) "LIKE" else "="
                val arg = if (prefix) "$code%" else code
                queryDb.read(
                    "SELECT $columns FROM products WHERE code_norm $op ? OR parte_norm $op ? ORDER BY id LIMIT ?",
                    arrayOf(arg, arg, limit.toString())
                ).forEach { row ->
                    if (prefix) add(row, "PREFIX_CODE", 85.0) else add(row, "EXACT_CODE", 100.0)
                }
            }
        }

        val terms = rawTokens.filter { it.length >= 2 && plain(it) !in stopWords }
            .map { stem(sanitizeFtsToken(it.lowercase())) }.filter(String::isNotEmpty).distinct()
        fun fullText(operator: String, score: Double) {
            val match = terms.joinToString(" $operator ") { "\"$it\"*" }
            queryDb.read(
                """
                SELECT p.id, p.num_parte, p.parte, p.ces, p.ruta,
                       bm25(products_fts, 10.0, 8.0, 1.0, 2.0) - 3.0 * p.en_arbol +
                       CASE WHEN p.ces LIKE '%(FAMILIA)' THEN 6.0 ELSE 0.0 END AS relevance
                FROM products_fts f JOIN products p ON p.id = f.rowid
                WHERE products_fts MATCH ? ORDER BY relevance, p.id LIMIT ?
                """.trimIndent(), arrayOf(match, limit.toString())
            ).forEach { add(it, "FTS5_$operator", score - it[5].toDouble()) }
        }
        if (results.size < limit && terms.isNotEmpty()) fullText("AND", 70.0)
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
        results.values.take(limit)
    }

    // Nombres equivalentes y formas habladas -> como aparecen en el catálogo
    private fun expandQuery(q: String): String = q
        .replace(Regex("(?i)bamb[uú]\\s*-?\\s*lab"), "bambulab")
        .replace(Regex("(?i)\\b(raspi|rpi|rasberry|raspbery|frambuesa)\\b"), "raspberry")
        .replace(Regex("(?i)(inteligencia artificial en el borde|ia en el borde|edge ?ai|ia en borde)"), "inteligencia artificial")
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

    private fun sanitizeFtsToken(token: String): String {
        return token.replace(Regex("[^\\p{L}\\p{N}]"), "")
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
