package com.speeduino.manager.desktop

import com.speeduino.manager.desktop.feature.logs.listSavedCsvLogs
import com.speeduino.manager.desktop.feature.logs.loadRunTimes
import com.speeduino.manager.performance.RunTimesOutcome
import com.speeduino.manager.performance.SpeedSource
import io.ecucore.model.logging.LiveLogEntry
import io.ecucore.model.logging.LiveLogExportFormat
import io.ecucore.model.logging.LiveLogExporter
import io.ecucore.model.logging.LiveLogSnapshot
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class RunTimesLogTest {
    private val dir: File = Files.createTempDirectory("run-times").toFile()

    @AfterTest fun cleanUp() {
        dir.deleteRecursively()
    }

    /** 5 s parado e depois 2 m/s² constante, a 10 Hz. */
    private fun speedAt(i: Int): Double = (2.0 * (i * 0.1 - 5.0).coerceAtLeast(0.0) * 3.6).coerceAtMost(200.0)

    private fun entry(i: Int, blockSize: Int, data: ByteArray?, obdSpeed: Int?) = LiveLogEntry(
        timestampMs = 1_700_000_000_000L + i * 100, rpm = 3000, mapKpa = 100, tps = 100,
        coolantTempC = 90, intakeTempC = 30, batteryDeciVolt = 140, advanceDeg = 20, o2 = 100,
        candidateSpeedKph = obdSpeed, candidateAccelPedalPosPct = null, candidateGear = null,
        candidateThrottleAngleDeg = null, candidateIgnitionAdvanceDeg = null,
        candidateInjectionDurationMs = null, candidateInjectionDurationMirrorMs = null,
        gpsSpeedKph = null, gpsLatitude = null, gpsLongitude = null,
        outputChannelBlockSize = blockSize, outputChannelData = data,
    )

    private fun export(name: String, entries: List<LiveLogEntry>): File = File(dir, name).also { file ->
        file.bufferedWriter().use {
            LiveLogExporter.write(it, LiveLogExportFormat.CSV, LiveLogSnapshot("t", 0L, null, 100L, entries))
        }
    }

    @Test fun `le o CSV com canais brutos gravado pelo monitor`() {
        val entries = (0 until 400).map { i ->
            val data = ByteArray(130)
            val vss = speedAt(i).toInt()
            data[84] = (vss and 0xFF).toByte()
            data[85] = (vss shr 8).toByte()
            entry(i, 130, data, null)
        }
        val load = loadRunTimes(export("raw.csv", entries), SpeedSource.AUTO)
        val times = assertIs<RunTimesOutcome.Success>(load.outcome).times
        assertEquals(SpeedSource.ECU, times.source.source)
        assertEquals(13.9, times.zeroTo100S!!, 0.5)
        assertEquals("raw.csv", load.logLabel)
    }

    @Test fun `le o CSV decodificado de OBD2 gravado pelo monitor`() {
        val entries = (0 until 400).map { entry(it, 0, null, speedAt(it).toInt()) }
        val load = loadRunTimes(export("obd.csv", entries), SpeedSource.AUTO)
        val times = assertIs<RunTimesOutcome.Success>(load.outcome).times
        assertEquals(SpeedSource.OBD2, times.source.source)
        assertEquals(20.06, times.quarterMileS!!, 0.6)
    }

    @Test fun `aceita ponto e virgula com virgula decimal e BOM`() {
        val file = File(dir, "br.csv")
        file.writeText(
            "﻿timestamp_ms;vss\n" + (0 until 400).joinToString("\n") {
                "${1_700_000_000_000L + it * 100};${speedAt(it).toString().replace('.', ',')}"
            },
        )
        val load = loadRunTimes(file, SpeedSource.ECU)
        assertEquals(13.9, assertIs<RunTimesOutcome.Success>(load.outcome).times.zeroTo100S!!, 0.4)
    }

    @Test fun `arquivo ausente fica sem resultado`() {
        assertNull(loadRunTimes(null, SpeedSource.AUTO).logLabel)
        assertNull(loadRunTimes(File(dir, "sumiu.csv"), SpeedSource.AUTO).outcome)
    }

    @Test fun `lista so os CSV salvos, do mais recente para o mais antigo`() {
        File(dir, "velho.csv").apply { writeText("a"); setLastModified(1_000_000L) }
        File(dir, "novo.CSV").apply { writeText("a"); setLastModified(2_000_000L) }
        File(dir, "outro.msl").writeText("a")
        assertEquals(listOf("novo.CSV", "velho.csv"), listSavedCsvLogs(dir).map { it.name })
        assertEquals(emptyList(), listSavedCsvLogs(File(dir, "nao-existe")))
    }
}
