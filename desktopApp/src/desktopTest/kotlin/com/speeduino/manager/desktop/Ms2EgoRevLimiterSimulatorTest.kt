package com.speeduino.manager.desktop

import com.speeduino.manager.desktop.feature.configs.MS2_EGO_FIELDS
import com.speeduino.manager.desktop.feature.configs.MS2_REV_LIMITER_FIELDS
import com.speeduino.manager.desktop.feature.configs.writeFields
import io.ecucore.model.Ms2WritableFields
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Leitura e gravação dos campos das telas de EGO e de limitador da MS2 pelo mesmo backend que elas usam,
 * contra o simulador MS2 e com o `.ini` real do repositório Android.
 */
class Ms2EgoRevLimiterSimulatorTest {

    @Test
    fun `EGO e limitador da MS2 gravam e releem pelo backend das telas`() {
        val sim = TestSimulator("ms2_tcp_simulator.py")
        if (!sim.available) return
        val simulatorDir = System.getenv("ECU_SIMULATOR_DIR") ?: return
        val ini = File(simulatorDir).resolve("../website/ecu-definitions/mega/megasquirt2.ini")
        if (!ini.isFile) {
            println("AVISO: ${ini.path} indisponível; teste não executado.")
            return
        }
        val home = File(System.getProperty("user.home"))
        check("test-home" in home.path) { "rode pelo Gradle: o controller grava em user.home ($home)" }
        File(home, ".speeduino-manager-desktop").deleteRecursively()
        File(home, "SpeeduinoManagerDesktop").deleteRecursively()

        sim.use {
            assertTrue(sim.start(), "simulador não abriu a porta ${sim.port}")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val controller = DesktopSpeeduinoController(scope)
            try {
                runBlocking {
                    withTimeout(60_000) {
                        controller.importIniDefinition(ini)
                        controller.desktopSettings.first { it.iniDefinitionId != null }
                        // Aceita as confirmações de gravação que aparecerem.
                        scope.launch {
                            controller.writeSafetyGate.pending.collect { if (it != null) controller.writeSafetyGate.resolve(true) }
                        }
                        controller.connectTcp("127.0.0.1", sim.port)
                        controller.liveData.first { it != null }

                        roundTrip(
                            controller,
                            MS2_REV_LIMITER_FIELDS,
                            mapOf(
                                Ms2WritableFields.REV_LIM_RETARD to 1.0,
                                Ms2WritableFields.REV_LIM_SPARK_CUT to 1.0,
                                Ms2WritableFields.REV_LIM_FUEL_CUT to 0.0,
                                Ms2WritableFields.REV_LIM_FUEL_PROGRESSIVE to 1.0,
                                Ms2WritableFields.REV_LIM_CLT_BASED to 1.0,
                                Ms2WritableFields.OVERBOOST_OPTION to 3.0,
                                Ms2WritableFields.REV_LIM to 6800.0,
                                Ms2WritableFields.REV_LIM_HYST to 200.0,
                                Ms2WritableFields.REV_LIM_MAX_RETARD to 12.5,
                                Ms2WritableFields.REV_LIM_FIXED_ANGLE to -5.0,
                                Ms2WritableFields.REV_LIM_TPS_BYPASS to 85.0,
                                Ms2WritableFields.OVERBOOST_KPA to 220.0,
                                Ms2WritableFields.OVERBOOST_HYST to 10.0,
                            ),
                        )
                        roundTrip(
                            controller,
                            MS2_EGO_FIELDS,
                            mapOf(
                                Ms2WritableFields.EGO_TYPE to 3.0,
                                Ms2WritableFields.EGO_ALGORITHM to 2.0,
                                Ms2WritableFields.EGO_COUNT to 16.0,
                                Ms2WritableFields.EGO_DELTA to 1.5,
                                Ms2WritableFields.EGO_LIMIT to 15.0,
                                Ms2WritableFields.EGO_TEMP to 70.0,
                                Ms2WritableFields.EGO_RPM to 1300.0,
                                Ms2WritableFields.EGO_TPS_MAX to 70.0,
                                Ms2WritableFields.EGO_MAP_MAX to 100.0,
                                Ms2WritableFields.EGO_MAP_MIN to 30.0,
                                Ms2WritableFields.EGO_START_DELAY to 45.0,
                                Ms2WritableFields.EGO_KP to 100.0,
                                Ms2WritableFields.EGO_KI to 20.0,
                                Ms2WritableFields.EGO_KD to 5.0,
                            ),
                        )
                    }
                }
            } finally {
                controller.disconnect()
                scope.cancel()
            }
        }
    }

    private suspend fun roundTrip(controller: DesktopSpeeduinoController, names: List<String>, values: Map<String, Double>) {
        assertEquals(names.toSet(), values.keys, "o teste deve cobrir todos os campos da tela")
        val backend = controller.ms2CurveBackend
        backend.readFields(names).getOrThrow()
        backend.writeFields(values).getOrThrow()
        val read = backend.readFields(names).getOrThrow()
        values.forEach { (name, expected) -> assertEquals(expected, read.getValue(name), 0.06, name) }
    }
}
