package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.domain.search.CatalogQuery
import com.agelectronica.doctor4assistant.domain.search.HybridProductSearchUseCase
import com.agelectronica.doctor4assistant.domain.search.SynonymExpander
import com.agelectronica.doctor4assistant.domain.orchestrator.SessionContext
import com.agelectronica.doctor4assistant.domain.orchestrator.SearchExclusions
import java.io.File
import java.sql.DriverManager
import java.sql.Connection
import com.agelectronica.doctor4assistant.domain.orchestrator.TurnPlan
import com.agelectronica.doctor4assistant.ui.QrCodeGenerator
import com.google.zxing.qrcode.detector.Detector
import com.google.zxing.qrcode.decoder.Decoder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class HybridProductSearchTest {
    private val db = DriverManager.getConnection("jdbc:sqlite::memory:").apply {
        createStatement().use { stmt ->
            stmt.execute("CREATE TABLE products(id INTEGER PRIMARY KEY, num_parte, parte, ces, ruta, code_norm, parte_norm, en_arbol)")
            stmt.execute("INSERT INTO products VALUES(1,'AB-1234','','sensor rojo','A','AB1234','',1),(2,'CD99','','sensor azul','B','CD99','',0),(3,'EF99','','raspberry 8gb','C','EF99','',0)")
            stmt.execute("CREATE VIRTUAL TABLE products_fts USING fts5(num_parte,parte,ces,ruta,content='products',content_rowid='id')")
            stmt.execute("INSERT INTO products_fts(products_fts) VALUES('rebuild')")
        }
    }
    private fun searchOn(db: Connection) = HybridProductSearchUseCase(CatalogQuery { sql, args ->
        db.prepareStatement(sql).use { stmt ->
            args.forEachIndexed { i, s -> stmt.setString(i + 1, s) }
            stmt.executeQuery().use { rows ->
                buildList { while (rows.next()) add(List(rows.metaData.columnCount) { rows.getString(it + 1) }) }
            }
        }
    }, SynonymExpander(File("src/main/assets/config/synonyms.json").readText()))
    @After fun close() = db.close()
    private fun results(text: String, limit: Int = 5) = runBlocking { searchOn(db).search(text, limit) }
    @Test fun exact() = assertEquals("EXACT_CODE", results("AB-1234").first().matchSource)
    @Test fun prefix() = assertEquals("PREFIX_CODE", results("AB12").first().matchSource)
    @Test fun exactBeforePrefix() = assertEquals("CD99", results("AB12 CD99", 1).single().numParte)
    @Test fun ftsAndOr() = assertEquals(listOf("PHRASE", "FTS5_OR"), results("sensor rojo").map { it.matchSource })
    @Test fun levenshtein() = assertEquals("FUZZY_CODE", results("AB1235").single().matchSource)
    @Test fun stopwords() = assertTrue(results("¿Tienen un producto?").isEmpty())
    @Test fun expansion() = assertEquals("EF99", results("raspi 8 gigas").single().numParte)
    @Test fun boundaries() {
        assertTrue(results("").isEmpty())
        assertTrue(results("sensor", 0).isEmpty())
        assertEquals(1, results("sensor rojo", 1).size)
    }

    @Test fun catalogToQr() {
        DriverManager.getConnection("jdbc:sqlite:file:src/main/assets/knowledge/catalog_prebuilt.db?mode=ro").use { real ->
            val engine = searchOn(real)
            val candidates = runBlocking { engine.search("NVIDIA Jetson", 5) }
            assertEquals(5, candidates.size)
            val plan = TurnPlan.resolve("[3] [1]\nMOSTRAR: 2", candidates)
            assertEquals(listOf(candidates[2], candidates[0]), plan.products)
            val exact = runBlocking { engine.search("16SD", 1) }.single()
            assertEquals("16 S-D", exact.numParte)
            for (product in plan.products + exact) {
                val matrix = QrCodeGenerator.matrix(product.catalogUrl, 170)
                val url = Decoder().decode(Detector(matrix).detect().bits).text
                assertEquals(product.catalogUrl, url)
                assertEquals(product.numParte, java.net.URLDecoder.decode(url.substringAfter("busca="), "UTF-8"))
            }
        }
    }

    @Test fun ranking() {
        val engine = searchOn(db)
        assertEquals(-3.0, engine.adjustment("Lente para cámara"), 0.0)
        assertEquals(2.0, engine.adjustment("Módulo de cámara con cable"), 0.0)
        assertEquals(2.0, engine.adjustment("Computadora"), 0.0)
    }
    @Test fun sessionFilterAndHistory() = runBlocking {
        val engine = searchOn(db)
        val filtered = engine.search("muéstrame productos sensor", excluded = SearchExclusions(setOf("CD99")))
        assertEquals("AB-1234", filtered.single().numParte)
        assertEquals("CD99", engine.search("azul", history = listOf("sensor")).first().numParte)
        assertTrue(engine.search("sensor", excluded = SearchExclusions(terms = setOf("sensor"))).isEmpty())
    }
    @Test fun realSbc() {
        DriverManager.getConnection("jdbc:sqlite:file:src/main/assets/knowledge/catalog_prebuilt.db?mode=ro").use { real ->
            val engine = searchOn(real)
            val session = SessionContext()
            val q = "quiero mini computadoras de Raspberry Pi"
            val found = runBlocking { engine.search(q, 5, excluded = session.prepare(q)) }
            assertTrue(found.isNotEmpty())
            assertTrue(found.first().ces.contains("raspberry", true) || found.first().numParte.contains("raspberry", true))
            assertFalse(found.any { Regex("(?i)lente|carcasa|montura|cable|fuente|adaptador").containsMatchIn(it.ces) })
            session.remember(found)
            val next = runBlocking { engine.search("SBC", 5, excluded = session.prepare("eso no, busco SBC")) }
            assertTrue(next.isNotEmpty())
            assertTrue(next.none { it.numParte in session.lastShownSkus })
        }
    }

    // TERO 1.5.0: casos reales de la grabación del cliente
    private fun real(q: String, history: List<String> = emptyList(), ex: com.agelectronica.doctor4assistant.domain.orchestrator.SearchExclusions = com.agelectronica.doctor4assistant.domain.orchestrator.SearchExclusions()) =
        DriverManager.getConnection("jdbc:sqlite:file:src/main/assets/knowledge/catalog_prebuilt.db?mode=ro").use { c ->
            runBlocking { searchOn(c).search(com.agelectronica.doctor4assistant.voice.TechnicalSpeechFormatter.fixDictation(q), 5, history, ex) }
        }
    @Test fun unoQNoVentuno() {
        val r = real("arduino 1 q").take(2).map { it.numParte }
        assertEquals(setOf("ABX00162", "ABX00173"), r.toSet())
    }
    @Test fun impresoraSinConsumibles() {
        val r = real("impresora 3D")
        assertTrue(r.isNotEmpty())
        r.forEach { assertTrue(it.ces, it.ces.uppercase().startsWith("IMPRESORA") || it.parte.uppercase().startsWith("IMPRESORA")) }
    }
    @Test fun bambolaEsBambuLab() {
        val r = real("impresora bambola")
        assertTrue(r.isNotEmpty())
        r.forEach { assertTrue(it.ces, "BAMBU" in it.ces.uppercase().replace(" ", "")); assertFalse("CREALITY" in it.ces.uppercase()) }
    }
    @Test fun axeleraEncontrada() = assertEquals("AXE-BME20M1AR01B02", real("dame el QR de axelera").first().numParte)
}
