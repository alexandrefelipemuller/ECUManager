package com.speeduino.manager.desktop

import io.ecucore.EcuClient
import io.ecucore.connection.EcuTcpConnection
import io.ecucore.model.VeTable
import io.ecucore.safety.WriteSafetyRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Fluxos básicos pelo [DesktopSpeeduinoController] (o que as telas chamam) contra os simuladores.
 * Depende do `user.home` descartável configurado na task `desktopTest`.
 */
class DesktopControllerSimulatorTest {

    private fun withController(script: String, block: suspend (DesktopSpeeduinoController, port: Int) -> Unit) {
        val sim = TestSimulator(script)
        if (!sim.available) return
        val home = File(System.getProperty("user.home"))
        check("test-home" in home.path) { "rode pelo Gradle: o controller grava em user.home ($home)" }
        File(home, ".speeduino-manager-desktop").deleteRecursively()
        File(home, "SpeeduinoManagerDesktop").deleteRecursively()
        sim.use {
            assertTrue(sim.start(), "simulador $script não abriu a porta ${sim.port}")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val controller = DesktopSpeeduinoController(scope)
            try {
                runBlocking {
                    withTimeout(60_000) {
                        controller.connectTcp("127.0.0.1", sim.port)
                        // Conectado e com o download inicial concluído: dados ao vivo chegando.
                        controller.liveData.first { it != null }
                        block(controller, sim.port)
                    }
                }
            } finally {
                controller.disconnect()
                scope.cancel()
            }
        }
    }

    private fun VeTable.bumpFirstCell(): VeTable = copy(
        values = values.mapIndexed { r, line ->
            line.mapIndexed { c, v -> if (r == 0 && c == 0) (if (v < 250) v + 1 else v - 1) else v }
        }
    )

    private suspend fun DesktopSpeeduinoController.loadedVe(): VeTable {
        loadVeTable()
        return veTable.first { it != null }!!
    }

    @Test
    fun `gravacao de VE pede confirmacao sem pausar os dados ao vivo`() = withController("speeduino_tcp_simulator.py") { controller, port ->
        val original = controller.loadedVe()
        val edited = original.bumpFirstCell()

        controller.saveVeTable(edited)
        val request = controller.writeSafetyGate.pending.first { it != null }
        assertEquals(WriteSafetyRequest.FirstUseNotice, request)

        // Com o diálogo aberto o stream continua: a linha muda derrubava pontes Wi-Fi/serial.
        val before = controller.liveData.value
        withTimeout(5_000) { controller.liveData.first { it !== before && it != before } }

        controller.writeSafetyGate.resolve(true)
        controller.veTable.first { it?.values == edited.values }
        assertEquals(edited.values, controller.disconnectAndReadVe(port).values)
    }

    @Test
    fun `gravacao recusada nao altera a ECU`() = withController("speeduino_tcp_simulator.py") { controller, port ->
        val original = controller.loadedVe()

        controller.saveVeTable(original.bumpFirstCell())
        controller.writeSafetyGate.pending.first { it != null }
        controller.writeSafetyGate.resolve(false)

        assertNotNull(controller.lastError.first { it != null })
        assertEquals(original.values, controller.disconnectAndReadVe(port).values)
    }

    @Test
    fun `comparacao antes e depois usa a escala de carga da MS2`() = withController("ms2_tcp_simulator.py") { controller, port ->
        val ve = controller.loadedVe()
        assertTrue(ve.loadScale < 1.0, "o eixo de carga da MS2 vem em décimos de kPa")

        // Duas cargas bem diferentes precisam cair em linhas diferentes da VE.
        val loads = listOf(ve.loadBins.first() * ve.loadScale, ve.loadBins.last() * ve.loadScale)
        val csv = File(System.getProperty("user.home"), "compare.csv")
        csv.writeText(
            buildString {
                appendLine("timestamp_ms,rpm,map,tps,afr,afr_target")
                repeat(40) { appendLine("${it * 100},${ve.rpmBins.first()},${loads[it % 2].toInt()},10,14.0,14.7") }
            }
        )
        controller.setBeforeAfterBeforeLogPath(csv.absolutePath)
        controller.setBeforeAfterAfterLogPath(csv.absolutePath)
        controller.compareBeforeAfterLogs()

        val result = withTimeout(10_000) { controller.beforeAfterResult.first { it != null }!! }
        assertEquals(2, result.beforeSummary.coverageCells)
    }

    private suspend fun DesktopSpeeduinoController.captureSomeSamples() {
        startLogCapture(100)
        logState.first { it.samplesCaptured >= 3 }
    }

    @Test
    fun `parar a captura salva o log automaticamente`() = withController("speeduino_tcp_simulator.py") { controller, _ ->
        controller.captureSomeSamples()
        controller.stopLogCapture()

        val file = File(controller.lastSavedLogPath.first { it != null }!!)
        controller.logSaveStatus.first { it?.contains(file.absolutePath) == true }
        assertTrue(file.name.matches(Regex("""speeduino_log_\d{8}_\d{6}\.csv""")), file.name)
        assertEquals(controller.logSnapshot.value!!.entries.size + 1, file.readLines().size)
        assertEquals(file.absolutePath, controller.analyzerLogFile.value)
        assertEquals(false, controller.logSaveFailed.value)
    }

    @Test
    fun `captura interrompida por desconexao e salva ao parar`() = withController("speeduino_tcp_simulator.py") { controller, _ ->
        controller.captureSomeSamples()
        controller.disconnect()
        // Como no app Android, a desconexão não encerra a captura.
        assertTrue(controller.logState.value.isRecording)
        assertEquals(null, controller.lastSavedLogPath.value)

        controller.stopLogCapture()
        val file = File(controller.lastSavedLogPath.first { it != null }!!)
        controller.logSaveStatus.first { it != null }
        assertTrue(file.readLines().size > 3)
    }

    @Test
    fun `falha no salvamento automatico e avisada`() = withController("speeduino_tcp_simulator.py") { controller, _ ->
        // Um arquivo no lugar da pasta de logs impede a gravação.
        val logs = File(System.getProperty("user.home"), "SpeeduinoManagerDesktop/logs")
        logs.parentFile.mkdirs()
        logs.writeText("")

        controller.captureSomeSamples()
        controller.stopLogCapture()

        val status = controller.logSaveStatus.first { it != null }
        assertEquals(LocalizationManager.currentStrings()["error_log_autosave_failed"], status)
        assertTrue(controller.logSaveFailed.value)
        assertEquals(null, controller.lastSavedLogPath.value)
    }

    /** Lê a VE por um client independente, para não confundir o estado em memória com o gravado. */
    private suspend fun DesktopSpeeduinoController.disconnectAndReadVe(port: Int): VeTable {
        disconnect()
        val client = EcuClient(EcuTcpConnection("127.0.0.1", port), onDataReceived = {}, onConnectionStateChanged = {}, onError = {})
        return try {
            client.connect()
            client.readVeTable(1)
        } finally {
            client.disconnect()
        }
    }
}
