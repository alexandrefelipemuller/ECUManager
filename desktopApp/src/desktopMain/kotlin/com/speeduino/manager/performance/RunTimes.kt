package com.speeduino.manager.performance

private const val RUN_MIN_SAMPLES = 3
private const val SPEED_60_KMH = 60.0
private const val SPEED_100_KMH = 100.0
private const val SPEED_200_KMH = 200.0
private const val MS_PER_SECOND_D = 1000.0

/** Tempos de uma corrida, a partir só de tempo e velocidade (sem peso, sem potência, sem ML). */
data class RunTimes(
    val source: SpeedSourceInfo,
    /** Largou parado; sem isso, os tempos "de 0" (0-60, 0-100, 60 ft, 1/8 e 1/4 de milha) não existem. */
    val standingStart: Boolean,
    val zeroTo60S: Double?,
    val zeroTo100S: Double?,
    val hundredTo200S: Double?,
    val sixtyFtS: Double?,
    val eighthMileS: Double?,
    val quarterMileS: Double?,
    val eighthMileTrapKmh: Double?,
    val quarterMileTrapKmh: Double?,
    val maxSpeedKmh: Double,
    val distanceM: Double,
    val durationS: Double,
    val lowUpdateRate: Boolean,
)

sealed interface RunTimesOutcome {
    data class Success(val times: RunTimes) : RunTimesOutcome

    /** Log sem linhas de dados. */
    data object EmptyLog : RunTimesOutcome

    /** O log não tem nenhuma coluna de velocidade (ECU, OBD2 ou GPS) com valores. */
    data object NoSpeedSignal : RunTimesOutcome

    /** A fonte escolhida não existe neste log (outras sim). */
    data class SourceMissing(val requested: SpeedSource, val available: List<SpeedSourceInfo>) : RunTimesOutcome

    /** Há velocidade, mas o carro quase não se mexeu: não há corrida para cronometrar. */
    data class NoRunDetected(val source: SpeedSourceInfo, val maxSpeedKmh: Double) : RunTimesOutcome
}

object RunTimesAnalyzer {
    private const val EIGHTH_MILE_M = 201.168
    private const val QUARTER_MILE_M = 402.336
    private const val SIXTY_FT_M = 18.288
    /** Abaixo disso o carro só se mexeu, não houve corrida. */
    private const val MIN_RUN_SPEED_KMH = 20.0

    fun analyze(rows: List<Map<String, String>>, requested: SpeedSource): RunTimesOutcome {
        if (rows.isEmpty()) return RunTimesOutcome.EmptyLog
        val available = PerformanceSpeedSource.available(rows)
        val used = if (available.isEmpty()) null else PerformanceSpeedSource.choose(available, requested)
        return when {
            available.isEmpty() -> RunTimesOutcome.NoSpeedSignal
            used == null -> RunTimesOutcome.SourceMissing(requested, available)
            else -> analyzeWithSource(rows, requested, used)
        }
    }

    private fun analyzeWithSource(
        rows: List<Map<String, String>>,
        requested: SpeedSource,
        used: SpeedSourceInfo,
    ): RunTimesOutcome {
        val prepared = PerformanceSpeedSource.performanceRows(rows, SpeedResolution(requested, used))
        val samples = buildSamples(prepared)
        val maxSpeed = samples.maxOfOrNull { it.speedKmh } ?: 0.0
        val segment = trimStandingStart(selectRunSegment(samples))
        if (samples.size < RUN_MIN_SAMPLES || maxSpeed < MIN_RUN_SPEED_KMH || segment.size < RUN_MIN_SAMPLES) {
            return RunTimesOutcome.NoRunDetected(used, maxSpeed)
        }
        return RunTimesOutcome.Success(buildRunTimes(segment, used))
    }

    @Suppress("CyclomaticComplexMethod")
    private fun buildRunTimes(segment: List<RunSample>, used: SpeedSourceInfo): RunTimes {
        val states = cumulativeRunStates(segment)
        val start = states.first()
        val standing = start.speedKmh <= STANDSTILL_KMH

        fun timeAtSpeed(kmh: Double) = interpolateStateBySpeed(states, kmh)?.let { it.timeS - start.timeS }
        fun atDistance(m: Double) = interpolateStateByDistance(states, m)

        val t100 = interpolateStateBySpeed(states, SPEED_100_KMH)
        val t200 = interpolateStateBySpeed(states, SPEED_200_KMH)
        val sixtyFt = if (standing) atDistance(SIXTY_FT_M) else null
        val eighth = if (standing) atDistance(EIGHTH_MILE_M) else null
        val quarter = if (standing) atDistance(QUARTER_MILE_M) else null

        return RunTimes(
            source = used,
            standingStart = standing,
            zeroTo60S = if (standing) timeAtSpeed(SPEED_60_KMH) else null,
            zeroTo100S = if (standing) t100?.let { it.timeS - start.timeS } else null,
            hundredTo200S = if (t100 != null && t200 != null) t200.timeS - t100.timeS else null,
            sixtyFtS = sixtyFt?.let { it.timeS - start.timeS },
            eighthMileS = eighth?.let { it.timeS - start.timeS },
            quarterMileS = quarter?.let { it.timeS - start.timeS },
            eighthMileTrapKmh = eighth?.speedKmh,
            quarterMileTrapKmh = quarter?.speedKmh,
            maxSpeedKmh = segment.maxOf { it.speedKmh },
            distanceM = states.last().distanceM,
            durationS = states.last().timeS - start.timeS,
            lowUpdateRate = (used.effectiveHz ?: Double.MAX_VALUE) < LOW_RATE_HZ,
        )
    }

    /** Abaixo disso (atualizações/s) os tempos podem errar por décimos de segundo. */
    const val LOW_RATE_HZ = 5.0

    private fun buildSamples(rows: List<Map<String, String>>): List<RunSample> {
        fun text(row: Map<String, String>, vararg aliases: String): String? {
            for (alias in aliases) {
                val v =
                        row.entries.firstOrNull { PerformanceSpeedSource.normalizeKey(
                                it.key) == PerformanceSpeedSource.normalizeKey(alias) }?.value
                if (!v.isNullOrBlank()) return v
            }
            return null
        }
        fun number(v: String?) = v?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() }
        return rows.mapNotNull { row ->
            val timeMs = number(text(row, "time_ms")) ?: return@mapNotNull null
            val speed = number(text(row, "speed_kmh")) ?: return@mapNotNull null
            val tps = number(text(row, "tps_pct", "TPS", "throttle_pct", "TPS (%)")) ?: 0.0
            RunSample(timeMs / MS_PER_SECOND_D, speed, tps)
        }.sortedBy { it.timeS }
    }
}
