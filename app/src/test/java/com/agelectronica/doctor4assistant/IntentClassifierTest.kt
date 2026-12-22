package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.domain.Intent
import com.agelectronica.doctor4assistant.domain.IntentClassifier
import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import com.agelectronica.doctor4assistant.domain.orchestrator.SessionContext
import com.agelectronica.doctor4assistant.domain.search.SynonymExpander
import com.agelectronica.doctor4assistant.data.local.config.SucursalConfig
import com.agelectronica.doctor4assistant.data.local.knowledge.InstitutionalContextLoader
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class IntentClassifierTest {
    @Test fun institutional() {
        listOf("qué marcas vendes", "qué líneas manejas", "horario", "¿qué tienen de impresión 3D?",
            "¿qué marcas venden? Por ejemplo Raspberry Pi y NVIDIA", "¿Cómo pago?", "¿dónde están?", "Hola")
            .forEach { assertEquals(it, Intent.INSTITUTIONAL, IntentClassifier.classify(it, emptyList())) }
    }
    @Test fun product() {
        listOf("busco el 16SD", "quiero una Raspberry Pi 5", "quiero mini computadoras de Raspberry Pi",
            "servomotor", "Jetson Orin", "quiero un capacitor", "placa de 5 V", "motor de pasos", "SBC")
            .forEach { assertEquals(it, Intent.PRODUCT, IntentClassifier.classify(it, emptyList())) }
        assertEquals(Intent.PRODUCT, IntentClassifier.classify("eso no", listOf("SBC")))
    }
    @Test fun rejectAndReset() {
        val session = SessionContext()
        session.remember((1L..4L).map { ProductRecord(it, "X$it", "Lente", "", "FTS5_AND") })
        assertEquals(listOf("X1", "X2", "X3"), session.lastShownSkus)
        val exclusions = session.prepare("no te pedí lentes, quiero una mini computadora")
        assertEquals(3, exclusions.skus.size)
        assertTrue(exclusions.terms.containsAll(listOf("lente", "carcasa", "montura", "cable", "fuente", "adaptador")))
        session.reset()
        assertTrue(session.excludedTerms.isEmpty() && session.excludedSkus.isEmpty() && session.lastShownSkus.isEmpty())
    }
    @Test fun synonyms() {
        val expander = SynonymExpander(File("src/main/assets/config/synonyms.json").readText())
        mapOf("mini computadoras" to "raspberry pi", "IA en el borde" to "hailo", "impresión 3D" to "creality",
            "termómetro electrónico" to "ds18b20", "paso a paso" to "nema", "micro controlador" to "esp32")
            .forEach { (q, expected) -> assertTrue(q, expander.expand(q).second.single().contains(expected)) }
    }
    @Test fun fullContext() {
        val files = File("src/main/assets/knowledge")
        val loader = InstitutionalContextLoader { File(files, it).readText() }
        val prompt = loader.buildSystemPrompt("horario", SucursalConfig(), "", true)
        for (file in listOf("contexto_institucional.txt", "mapa_productos.txt"))
            assertTrue(prompt.contains(File(files, file).readText()))
        assertFalse(prompt.contains("MOSTRAR:"))
    }
}
