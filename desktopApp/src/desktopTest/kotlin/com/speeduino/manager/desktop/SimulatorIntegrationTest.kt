package com.speeduino.manager.desktop

import io.ecucore.safety.WriteSafetyGate
import io.ecucore.safety.WriteSafetyRequest
import io.ecucore.ConfigManager
import io.ecucore.EcuClient
import io.ecucore.TableChangeRejectedException
import io.ecucore.WriteNotPermittedException
import io.ecucore.connection.EcuTcpConnection
import io.ecucore.model.EcuFamily
import io.ecucore.model.VeTable
import io.ecucore.sync.BackupCorruptedException
import io.ecucore.sync.ConfigSyncService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Integração ponta a ponta contra os simuladores TCP do app Android (`EcuManager/simulator`).
 * Exercita o `EcuClient` real + os fluxos portados para o Desktop (WriteSafetyGate, confirmação de
 * mudança grande, download/restauração com CRC32 e backup de segurança, pontos de restauração).
 *
 * Os testes são ignorados (retornam sem falhar) se `python3` ou os simuladores não existirem.
 * Aponte outro diretório com a variável de ambiente `ECU_SIMULATOR_DIR`.
 */
class SimulatorIntegrationTest {

    private fun connected(sim: TestSimulator): EcuClient = EcuClient(
        connection = EcuTcpConnection("127.0.0.1", sim.port),
        onDataReceived = {},
        onConnectionStateChanged = {},
        onError = {},
    ).also { runBlocking { it.connect() } }

    private fun VeTable.withCell(row: Int, col: Int, delta: Int): VeTable = copy(
        values = values.mapIndexed { r, line -> line.mapIndexed { c, v -> if (r == row && c == col) v + delta else v } }
    )

    private fun runScenario(script: String, family: EcuFamily, speeduinoGuards: Boolean) {
        val sim = TestSimulator(script)
        if (!sim.available) return
        sim.use {
            assertTrue(sim.start(), "simulador $script não abriu a porta ${sim.port}")
            val client = connected(sim)
            val tmp = Files.createTempDirectory("sim-it").toFile()
            try {
                assertEquals(family, client.getEcuFamily())

                // 0. Velocidade do RealDash (ids 64/81 = "vss") deve vir dos dados ao vivo, não ficar em "--".
                // Nenhum sinal do RealDash pode lançar exceção com dados ao vivo reais (derrubaria a tela ao conectar).
                run {
                    val live0 = runBlocking { client.readLiveData() }
                    println("LIVE family=$family block=${live0.outputChannelBlockSize} data=${live0.outputChannelData?.size}")
                    listOf("rpm","map","coolantRaw","iatRaw","tps","batteryVoltage","advance","afr","afrTarget","targetLambda","lambda","vss","candidateGear")
                        .forEach { sig -> com.speeduino.manager.desktop.realdash.resolveRealDashSignal(live0, sig) }
                }
                // Exportação de log (CSV/MSL) com dados ao vivo reais: colunas alinhadas e canais da ECU pelo nome.
                run {
                    val entries = (0 until 3).map { i ->
                        io.ecucore.model.logging.LiveLogEntry.fromLiveData(runBlocking { client.readLiveData() }, i * 100L)
                    }
                    val snap = io.ecucore.model.logging.LiveLogSnapshot(
                        id = "it", startedAtMs = 0, stoppedAtMs = 200, sampleIntervalMs = 100, entries = entries,
                    )
                    val csv = java.io.StringWriter().also {
                        io.ecucore.model.logging.LiveLogExporter.write(it, io.ecucore.model.logging.LiveLogExportFormat.CSV, snap)
                    }.toString().trim().lines()
                    assertEquals(1 + entries.size, csv.size)
                    val header = csv.first().split(",")
                    assertTrue("rpm" in header, "CSV sem a coluna rpm: $header")
                    csv.drop(1).forEach { assertEquals(header.size, it.split(",").size) }
                    val msl = java.io.StringWriter().also {
                        io.ecucore.model.logging.LiveLogExporter.write(it, io.ecucore.model.logging.LiveLogExportFormat.MSL, snap)
                    }.toString().lines()
                    assertTrue(msl[2].startsWith("Time\t"))
                }

                if (speeduinoGuards) { // o simulador MS2 não injeta velocidade
                    val live = runBlocking { client.readLiveData() }
                    kotlin.test.assertNotNull(
                        com.speeduino.manager.desktop.realdash.resolveRealDashSignal(live, "vss"),
                        "vss deveria resolver a partir do canal de saída da ECU",
                    )
                }

                // 1. Escrita e releitura de uma célula da VE.
                val original = runBlocking { client.readVeTable(1) }
                val delta = if (original.values[0][0] < 250) 1 else -1
                runBlocking { client.writeVeTable(original.withCell(0, 0, delta), 1) }
                val updated = runBlocking { client.readVeTable(1) }
                assertEquals(original.values[0][0] + delta, updated.values[0][0])

                // 2. writeGuard negado (WriteSafetyGate): nada é gravado.
                val gate = WriteSafetyGate(
                    isNoticeAccepted = { true },
                    markNoticeAccepted = {},
                    currentSpeedKmh = { 80.0 },     // veículo em movimento
                )
                client.writeGuard = { gate.authorize() }
                runBlocking {
                    val denier = launch {
                        while (gate.pending.value == null) delay(10)
                        assertEquals(WriteSafetyRequest.VehicleMoving(80.0), gate.pending.value)
                        gate.resolve(false)
                    }
                    assertFailsWith<WriteNotPermittedException> { client.writeVeTable(updated.withCell(0, 0, delta), 1) }
                    denier.join()
                }
                assertEquals(updated.values[0][0], runBlocking { client.readVeTable(1) }.values[0][0])
                client.writeGuard = null

                // 3. Mudança grande de tabela exige confirmação (Speeduino).
                if (speeduinoGuards) {
                    var assessed = false
                    client.tableChangeGuard = { assessment -> assessed = true; assessment.requiresConfirmation && false }
                    val huge = updated.copy(values = updated.values.map { row -> row.map { if (it > 100) 10 else 200 } })
                    assertFailsWith<TableChangeRejectedException> { runBlocking { client.writeVeTable(huge, 1) } }
                    assertTrue(assessed)
                    assertEquals(updated.values, runBlocking { client.readVeTable(1) }.values)
                    client.tableChangeGuard = null
                }

                // 4. Download completo + ponto de restauração + restauração com CRC32 e backup de segurança.
                val configManager = ConfigManager(tmp)
                val sync = ConfigSyncService(configManager)
                val download = runBlocking { configManager.downloadAllConfigs(client) { _, _, _ -> } }
                assertTrue(download.success, "download falhou: ${download.error}")
                val store = RestorePointStore(File(tmp, "points"))
                val point = store.create(download.sessionDir!!, "integração", family.name, null)
                assertTrue(point.pageCount > 0)

                Thread.sleep(1100)   // sessões são nomeadas por segundo: evita que o backup de segurança reaproveite a pasta
                val outcome = runBlocking { sync.restoreConfigToEcu(client, point.dir, stopOnRangeErr = true, safetyBackup = true) }
                assertTrue(outcome.completed, "restauração incompleta: ${outcome.warnings}")
                assertTrue(configManager.listSavedConfigs().size >= 2, "backup de segurança não foi criado")

                // 5. Página adulterada é recusada antes de gravar.
                val page = point.dir.listFiles { f -> f.name.matches(Regex("""page_-?\d+\.bin""")) }!!.first()
                page.writeBytes(page.readBytes().also { it[0] = (it[0] + 1).toByte() })
                assertFailsWith<BackupCorruptedException> {
                    runBlocking { sync.restoreConfigToEcu(client, point.dir, stopOnRangeErr = true, safetyBackup = false) }
                }
                assertNotEquals(0, store.list().size)
            } finally {
                client.disconnect()
                tmp.deleteRecursively()
            }
        }
    }

    @Test fun speeduinoEndToEnd() = runScenario("speeduino_tcp_simulator.py", EcuFamily.SPEEDUINO, speeduinoGuards = true)

    @Test fun ms2EndToEnd() = runScenario("ms2_tcp_simulator.py", EcuFamily.MS2, speeduinoGuards = false)

    /** Mínimo por família: conecta, lê dados ao vivo em escala plausível e lê as três tabelas principais. */
    private fun smoke(script: String, family: EcuFamily) {
        val sim = TestSimulator(script)
        if (!sim.available) return
        sim.use {
            assertTrue(sim.start(), "simulador $script não abriu a porta ${sim.port}")
            // Após o disconnect de outro teste, o core abre o socket e só então espera até 3 s; o
            // simulador MS3 derruba cliente ocioso em 2 s. Deixa a janela passar antes de conectar.
            Thread.sleep(3_100)
            val client = connected(sim)
            try {
                runBlocking {
                    assertEquals(family, client.getEcuFamily())
                    val live = client.readLiveData()
                    assertTrue(live.rpm in 0..20_000, "rpm fora de faixa: ${live.rpm}")
                    // o2 é AFR×10 em todos os parsers (147 = 14,7); a UI divide por 10.
                    assertTrue(live.o2 in 70..250, "AFR×10 fora de faixa: ${live.o2}")
                    for (table in listOf(client.readVeTable(1).values, client.readIgnitionTable(1).values, client.readAfrTable().values)) {
                        assertTrue(table.isNotEmpty() && table.all { it.size == table.first().size && it.isNotEmpty() })
                    }
                }
            } finally {
                client.disconnect()
            }
        }
    }

    @Test fun speeduinoSmoke() = smoke("speeduino_tcp_simulator.py", EcuFamily.SPEEDUINO)

    @Test fun ms2Smoke() = smoke("ms2_tcp_simulator.py", EcuFamily.MS2)

    @Test fun ms3Smoke() = smoke("ms3_tcp_simulator.py", EcuFamily.MS3)

    @Test fun megaSpeedSmoke() = smoke("megaspeed_tcp_simulator.py", EcuFamily.MEGASPEED)

    @Test fun rusefiSmoke() = smoke("rusefi_tcp_simulator.py", EcuFamily.RUSEFI)
}
