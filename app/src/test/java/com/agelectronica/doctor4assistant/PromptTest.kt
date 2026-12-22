package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.data.local.config.SucursalConfig
import com.agelectronica.doctor4assistant.data.local.knowledge.InstitutionalContextLoader
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PromptTest {
    private val loader = InstitutionalContextLoader { File("src/main/assets/knowledge/$it").readText() }
    @Test fun coreAndMap() {
        for (query in listOf("Capacitor 0.1uF 250V", "Adaptador SOP a DIP 16", "¿Tienen NVIDIA Jetson?", "¿Dónde compro o cotizo?", "Drones DJI", "Impresión 3D")) {
            val prompt = loader.buildSystemPrompt(query, SucursalConfig(), "")
            val lines = prompt.lineSequence().filter { "números de parte):" in it }.toList()
            println("$query | ${prompt.length} | ${lines.joinToString("\n").length}")
            assertTrue(prompt.contains("7. ÁREA ESTRATÉGICA"))
            assertTrue(lines.size <= 2)
            if (query == "Drones DJI") assertTrue(lines.any { it.startsWith("- Drones") })
            if (query.contains("cotizo")) assertTrue(lines.isEmpty())
        }
    }
}
