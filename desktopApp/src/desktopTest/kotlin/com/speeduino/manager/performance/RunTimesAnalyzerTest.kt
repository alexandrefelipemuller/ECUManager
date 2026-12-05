package com.speeduino.manager.performance

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test
import java.util.Locale

/** Tempos de corrida: só tempo e velocidade — sem peso do carro, sem ML, sem dinamômetro. */
class RunTimesAnalyzerTest {
    /** 2 m/s² constante; velocidade limitada a 200 km/h. 10 Hz, `standingS` s parado antes de largar. */
    private fun log(
        column: String = "vss",
        standingS: Double = 0.0,
        startKmh: Double = 0.0,
        samples: Int = 500,
        speedAt: ((Double) -> Double)? = null,
    ): List<Map<String, String>> = (0 until samples).map { i ->
        val t = i * 0.1
        val v = speedAt?.invoke(t) ?: if (t < standingS) startKmh else (startKmh +
                2.0 * (t - standingS) * 3.6).coerceAtMost(200.0)
        mapOf(
            "timestamp_ms" to (1_700_000_000_000L + i * 100).toString(),
            "rpm" to "3000",
            "tps" to (if (t < standingS) "3" else "100"),
            column to String.format(Locale.US, "%.2f", v),
        )
    }

    private fun success(rows: List<Map<String, String>>, source: SpeedSource = SpeedSource.AUTO): RunTimes =
        (RunTimesAnalyzer.analyze(rows, source) as RunTimesOutcome.Success).times

    @Test fun standingStartGivesAllTimes_withoutAnyVehicleData() {
        val t = success(log(standingS = 0.0))
        assertTrue(t.standingStart)
        assertEquals(8.33, t.zeroTo60S!!, 0.3)      // v = 2t -> 16,7 m/s em 8,3 s
        assertEquals(13.9, t.zeroTo100S!!, 0.4)
        assertEquals(4.28, t.sixtyFtS!!, 0.3)       // d = t²
        assertEquals(14.2, t.eighthMileS!!, 0.4)
        assertEquals(20.06, t.quarterMileS!!, 0.5)
        assertEquals(200.0, t.maxSpeedKmh, 0.5)
        assertNotNull(t.hundredTo200S)
        assertEquals(13.9, t.hundredTo200S!!, 0.5)
    }

    @Test fun timeSpentWaitingBeforeTheLaunchIsNotCounted() {
        val noWait = success(log(standingS = 0.0))
        val waited = success(log(standingS = 9.0))
        assertEquals(noWait.zeroTo100S!!, waited.zeroTo100S!!, 0.3)
        assertEquals(noWait.quarterMileS!!, waited.quarterMileS!!, 0.3)
        assertEquals(noWait.sixtyFtS!!, waited.sixtyFtS!!, 0.3)
    }

    @Test fun trapSpeedIsTheSpeedAtTheDistanceMark() {
        val t = success(log(standingS = 0.0))
        assertEquals(2.0 * 14.2 * 3.6, t.eighthMileTrapKmh!!, 4.0)
        assertEquals(2.0 * 20.06 * 3.6, t.quarterMileTrapKmh!!, 5.0)
    }

    @Test fun rollingStart_hasNoTimesFromStandstill_butKeepsSpeedIntervals() {
        val t = success(log(startKmh = 60.0))
        assertFalse(t.standingStart)
        assertNull(t.zeroTo60S); assertNull(t.zeroTo100S); assertNull(t.sixtyFtS)
        assertNull(t.eighthMileS); assertNull(t.quarterMileS)
        assertEquals(13.9, t.hundredTo200S!!, 0.5)
    }

    @Test fun worksWithGpsAndObd2Columns_andReportsTheSourceUsed() {
        assertEquals(SpeedSource.GPS, success(log(column = "gps_speed_kmh")).source.source)
        assertEquals(SpeedSource.OBD2, success(log(column = "candidate_speed_kph")).source.source)
        assertEquals(SpeedSource.ECU, success(log(column = "vss")).source.source)
    }

    @Test fun noRows_noSpeedColumn_andMissingSourceAreExplained() {
        assertEquals(RunTimesOutcome.EmptyLog, RunTimesAnalyzer.analyze(emptyList(), SpeedSource.AUTO))
        val noSpeed = log().map { it - "vss" }
        assertEquals(RunTimesOutcome.NoSpeedSignal, RunTimesAnalyzer.analyze(noSpeed, SpeedSource.AUTO))
        val missing = RunTimesAnalyzer.analyze(log(column = "gps_speed_kmh"), SpeedSource.ECU)
        assertTrue(missing is RunTimesOutcome.SourceMissing)
        assertEquals(SpeedSource.ECU, (missing as RunTimesOutcome.SourceMissing).requested)
    }

    @Test fun carThatBarelyMoves_isNotARun() {
        val rows = log(speedAt = { t -> if (t < 5) 0.0 else 8.0 })
        val out = RunTimesAnalyzer.analyze(rows, SpeedSource.AUTO)
        assertTrue(out is RunTimesOutcome.NoRunDetected)
        assertEquals(8.0, (out as RunTimesOutcome.NoRunDetected).maxSpeedKmh, 0.01)
    }

    @Test fun lowUpdateRateIsFlagged() {
        // GPS que só atualiza 1x/s (valor repetido 10 amostras) num log a 10 Hz.
        val rows = log(column = "gps_speed_kmh", speedAt = { t -> (t.toInt() * 7.2).coerceAtMost(200.0) })
        assertTrue(success(rows).lowUpdateRate)
        assertFalse(success(log(column = "vss")).lowUpdateRate)
    }
}
