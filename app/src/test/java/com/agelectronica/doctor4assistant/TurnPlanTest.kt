package com.agelectronica.doctor4assistant

import com.agelectronica.doctor4assistant.domain.model.ProductRecord
import com.agelectronica.doctor4assistant.domain.orchestrator.TurnPlan
import org.junit.Assert.*
import org.junit.Test

class TurnPlanTest {
    private val options = listOf("Sensor", "Placa", "Motor", "Diodo").mapIndexed { i, name ->
        ProductRecord(i.toLong(), "P$i", "", name, "FTS5_OR")
    }
    private fun checkPlan(raw: String, vararg indices: Int, failed: Boolean = false) {
        val plan = TurnPlan.resolve(raw, options, failed)
        assertEquals(indices.map { options[it - 1] }, plan.products)
        assertEquals(plan.products.map { it.ces }, options.filter { it.ces in plan.text }.sortedBy { plan.text.indexOf(it.ces) }.map { it.ces })
        assertFalse(plan.text.contains("mostrar", true))
        assertFalse(plan.text.contains('['))
    }
    @Test fun orderedMarker() = checkPlan("Texto\nMOSTRAR: 3,1,3", 3, 1)
    @Test fun missing() = checkPlan("Texto sin control", 1, 2, 3)
    @Test fun lowercase() = checkPlan("mostrar : 2,1", 2, 1)
    @Test fun withoutColon() = checkPlan("Mostrar 2,4", 2, 4)
    @Test fun invalid() = checkPlan("MOSTRAR: 0,5,-1,9999999999999")
    @Test fun mixed() = checkPlan("MOSTRAR: 88,2,0", 2)
    @Test fun none() = checkPlan("No hay coincidencias.\nMOSTRAR: NINGUNO")
    @Test fun truncated() = checkPlan("[4] [2] [1\nMos", 4, 2)
    @Test fun contradictory() = checkPlan("[4] [1]\nMOSTRAR: 3", 4, 1)
    @Test fun fifthSentence() = checkPlan("Uno. Dos. Tres. [2]. [1].\nMOSTRAR: 1,2", 2)
    @Test fun networkFailure() = checkPlan("", 1, 2, 3, failed = true)
    @Test fun partialFailure() = checkPlan("[2]", 2, failed = true)
    @Test fun noCatalog() = assertTrue(TurnPlan.resolve("", emptyList()).products.isEmpty())

    @Test fun sinNegacionesNiPlantilla() {
        val plan = TurnPlan.resolve("No tengo acceso al inventario ni puedo generar QR.\nMOSTRAR: 2", options)
        assertFalse(plan.text.contains("acceso", true))
        assertFalse(plan.text.contains("Opción", true))
        assertEquals(listOf(options[1]), plan.products)
    }
    @Test fun usaFraseDelModelo() {
        val plan = TurnPlan.resolve("Te recomiendo estas opciones para tu proyecto.\nMOSTRAR: 1,2", options)
        assertTrue(plan.text.startsWith("Te recomiendo estas opciones para tu proyecto."))
    }
}
