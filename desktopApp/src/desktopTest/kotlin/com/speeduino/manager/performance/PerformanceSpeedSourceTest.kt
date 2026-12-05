package com.speeduino.manager.performance

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class PerformanceSpeedSourceTest {
    private fun row(vararg pairs: Pair<String, Any?>): Map<String, String> =
        pairs.filter { it.second != null }.associate { it.first to it.second.toString() }

    /** 5 s a 10 Hz: o carro acelera de 0 a ~45 km/h. */
    private fun log(gps: (Int) -> Double?, ecu: ((Int) -> Double?)? = null, obd: ((Int) -> Double?)? = null) =
        (0 until 50).map { i ->
            row(
                "timestamp_ms" to 1_700_000_000_000L + i * 100,
                "rpm" to 3000,
                "gps_speed_kmh" to gps(i),
                "vss" to ecu?.invoke(i),
                "candidate_speed_kph" to obd?.invoke(i),
            )
        }

    @Test fun findsEachSourceByItsColumn() {
        val rows = log(gps = { it * 0.9 }, ecu = { it * 0.9 }, obd = { it * 0.9 })
        assertEquals(listOf(SpeedSource.ECU, SpeedSource.OBD2, SpeedSource.GPS),
                PerformanceSpeedSource.available(rows).map { it.source })
        assertEquals("vss", PerformanceSpeedSource.info(rows, SpeedSource.ECU)!!.column)
        assertEquals("candidate_speed_kph", PerformanceSpeedSource.info(rows, SpeedSource.OBD2)!!.column)
        assertEquals("gps_speed_kmh", PerformanceSpeedSource.info(rows, SpeedSource.GPS)!!.column)
    }

    @Test fun aliasesAreCaseAndFormatInsensitive() {
        val rows = listOf(row("Vehicle Speed" to 10.0), row("Vehicle Speed" to 20.0))
        assertEquals("Vehicle Speed", PerformanceSpeedSource.info(rows, SpeedSource.ECU)!!.column)
    }

    @Test fun missingOrEmptyColumnsAreNotAvailable() {
        val rows = log(gps = { null })
        assertTrue(PerformanceSpeedSource.available(rows).isEmpty())
        assertNull(PerformanceSpeedSource.resolve(rows, SpeedSource.AUTO))
        assertNull(PerformanceSpeedSource.resolve(log(gps = { it * 1.0 }), SpeedSource.ECU))
    }

    @Test fun autoPrefersEcuThenObd2ThenGps_whenTheyShowMotion() {
        val all = log(gps = { it * 0.9 }, ecu = { it * 0.9 }, obd = { it * 0.9 })
        assertEquals(SpeedSource.ECU, PerformanceSpeedSource.resolve(all, SpeedSource.AUTO)!!.used.source)
        val noEcu = log(gps = { it * 0.9 }, obd = { it * 0.9 })
        assertEquals(SpeedSource.OBD2, PerformanceSpeedSource.resolve(noEcu, SpeedSource.AUTO)!!.used.source)
        assertEquals(SpeedSource.GPS, PerformanceSpeedSource.resolve(log(gps = { it * 0.9 }),
                SpeedSource.AUTO)!!.used.source)
    }

    @Test fun autoSkipsASignalThatNeverMoves() {
        // VSS presente mas parado em 0 (sensor não ligado): o GPS é que mostra o carro andando.
        val rows = log(gps = { it * 0.9 }, ecu = { 0.0 })
        assertEquals(SpeedSource.GPS, PerformanceSpeedSource.resolve(rows, SpeedSource.AUTO)!!.used.source)
    }

    @Test fun explicitChoiceIsRespectedEvenIfAnotherLooksBetter() {
        val rows = log(gps = { it * 0.9 }, ecu = { it * 0.5 })
        assertEquals(SpeedSource.GPS, PerformanceSpeedSource.resolve(rows, SpeedSource.GPS)!!.used.source)
    }

    @Test fun effectiveRateCountsRealChangesNotRepeatedSamples() {
        // Log a 10 Hz, mas o GPS só atualiza 1x/s (valor repetido 10 amostras).
        val gps1Hz = log(gps = { (it / 10 + 1) * 10.0 })
        val hz = PerformanceSpeedSource.info(gps1Hz, SpeedSource.GPS)!!.effectiveHz!!
        assertEquals(1.0, hz, 0.3)
        val ecu10Hz = log(gps = { null }, ecu = { 10.0 + it })
        assertEquals(10.0, PerformanceSpeedSource.info(ecu10Hz, SpeedSource.ECU)!!.effectiveHz!!, 0.6)
    }

    @Test fun effectiveRateIsNullWhenTheCarNeverMoves() {
        assertNull(PerformanceSpeedSource.info(log(gps = { 0.0 }), SpeedSource.GPS)!!.effectiveHz)
    }

    @Test fun performanceRowsAddRelativeTimeAndChosenSpeed_withoutTouchingOriginals() {
        val rows = log(gps = { it * 0.9 }, ecu = { it * 0.5 })
        val resolution = PerformanceSpeedSource.resolve(rows, SpeedSource.GPS)
        val out = PerformanceSpeedSource.performanceRows(rows, resolution)
        assertEquals("0.0", out[0]["time_ms"])
        assertEquals("100.0", out[1]["time_ms"])
        assertEquals("9.0", out[10]["speed_kmh"])
        assertNull(rows[0]["time_ms"]) // linhas originais intactas
        assertNull(rows[10]["speed_kmh"])
    }

    @Test fun existingTimeMsColumnIsKept_andNoResolutionLeavesSpeedAlone() {
        val rows = listOf(row("time_ms" to 0, "speed_kmh" to 5.0), row("time_ms" to 100, "speed_kmh" to 6.0))
        val out = PerformanceSpeedSource.performanceRows(rows, null)
        assertEquals("100", out[1]["time_ms"])
        assertEquals("6.0", out[1]["speed_kmh"])
        assertNotNull(PerformanceSpeedSource.resolve(rows, SpeedSource.AUTO))
    }
}
