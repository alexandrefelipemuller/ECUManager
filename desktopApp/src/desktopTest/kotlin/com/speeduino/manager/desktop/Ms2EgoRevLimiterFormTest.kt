package com.speeduino.manager.desktop

import com.speeduino.manager.desktop.feature.configs.MS2_EGO_FIELDS
import com.speeduino.manager.desktop.feature.configs.MS2_REV_LIMITER_FIELDS
import com.speeduino.manager.desktop.feature.configs.Ms2RevLimiterIssue
import com.speeduino.manager.desktop.feature.configs.ms2ChangedFields
import com.speeduino.manager.desktop.feature.configs.ms2EgoMapWindowInvalid
import com.speeduino.manager.desktop.feature.configs.ms2EgoVisibleFields
import com.speeduino.manager.desktop.feature.configs.ms2RevLimiterIssues
import com.speeduino.manager.desktop.feature.configs.ms2RevVisibleFields
import io.ecucore.model.Ms2WritableFields
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Ms2EgoRevLimiterFormTest {

    @Test
    fun `todos os campos das telas sao gravaveis na MS2`() {
        (MS2_EGO_FIELDS + MS2_REV_LIMITER_FIELDS).forEach { assertTrue(Ms2WritableFields.byName(it) != null, it) }
    }

    @Test
    fun `EGO mostra os campos conforme tipo e algoritmo`() {
        assertEquals(emptyList(), ms2EgoVisibleFields(type = 0, algorithm = 0))

        val simple = ms2EgoVisibleFields(type = 3, algorithm = 0)
        assertTrue(Ms2WritableFields.EGO_DELTA in simple)
        assertFalse(Ms2WritableFields.EGO_KP in simple)

        val pid = ms2EgoVisibleFields(type = 3, algorithm = 2)
        assertTrue(pid.containsAll(listOf(Ms2WritableFields.EGO_KP, Ms2WritableFields.EGO_KI, Ms2WritableFields.EGO_KD)))
        assertFalse(Ms2WritableFields.EGO_DELTA in pid)

        assertFalse(Ms2WritableFields.EGO_START_DELAY in ms2EgoVisibleFields(type = 1, algorithm = 3))
    }

    @Test
    fun `janela de MAP invertida e recusada`() {
        fun window(min: Double, max: Double) =
            mapOf<String, Double?>(Ms2WritableFields.EGO_MAP_MIN to min, Ms2WritableFields.EGO_MAP_MAX to max)
        assertTrue(ms2EgoMapWindowInvalid(window(min = 100.0, max = 100.0)))
        assertFalse(ms2EgoMapWindowInvalid(window(min = 30.0, max = 100.0)))
    }

    @Test
    fun `limitador mostra os campos conforme retardo, CLT e overboost`() {
        val progressive = ms2RevVisibleFields(retard = 1, cltBased = false, overboost = 0)
        assertTrue(Ms2WritableFields.REV_LIM_MAX_RETARD in progressive)
        assertFalse(Ms2WritableFields.REV_LIM_FIXED_ANGLE in progressive)
        assertFalse(Ms2WritableFields.OVERBOOST_KPA in progressive)
        assertFalse(Ms2WritableFields.REV_LIM_TPS_BYPASS in progressive)

        val fixed = ms2RevVisibleFields(retard = 2, cltBased = true, overboost = 3)
        assertTrue(
            fixed.containsAll(
                listOf(
                    Ms2WritableFields.REV_LIM_FIXED_ANGLE,
                    Ms2WritableFields.REV_LIM_TPS_BYPASS,
                    Ms2WritableFields.OVERBOOST_KPA,
                    Ms2WritableFields.OVERBOOST_HYST,
                ),
            ),
        )
        assertFalse(Ms2WritableFields.REV_LIM_MAX_RETARD in fixed)
    }

    @Test
    fun `histereses incoerentes sao apontadas`() {
        val parsed = mapOf<String, Double?>(
            Ms2WritableFields.REV_LIM to 1000.0,
            Ms2WritableFields.REV_LIM_HYST to 1000.0,
            Ms2WritableFields.OVERBOOST_KPA to 50.0,
            Ms2WritableFields.OVERBOOST_HYST to 60.0,
        )
        assertEquals(Ms2RevLimiterIssue.entries.toSet(), ms2RevLimiterIssues(parsed))
    }

    @Test
    fun `so o que mudou e gravado, com as opcoes antes dos numericos`() {
        val read = mapOf(
            Ms2WritableFields.REV_LIM to 6500.0,
            Ms2WritableFields.REV_LIM_MAX_RETARD to 12.54,
            Ms2WritableFields.REV_LIM_RETARD to 0.0,
            Ms2WritableFields.REV_LIM_SPARK_CUT to 1.0,
        )
        val changes = ms2ChangedFields(
            read,
            // 12.5 é o lido arredondado para a casa exibida: não conta como mudança.
            parsed = mapOf(Ms2WritableFields.REV_LIM to 7000.0, Ms2WritableFields.REV_LIM_MAX_RETARD to 12.5),
            edits = mapOf(Ms2WritableFields.REV_LIM_RETARD to 1.0, Ms2WritableFields.REV_LIM_SPARK_CUT to 1.0),
        )
        assertEquals(listOf(Ms2WritableFields.REV_LIM_RETARD, Ms2WritableFields.REV_LIM), changes.keys.toList())
    }
}
