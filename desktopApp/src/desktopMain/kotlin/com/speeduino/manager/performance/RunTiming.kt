package com.speeduino.manager.performance

import kotlin.math.max

// Parâmetros da detecção de trecho e do cálculo de distância (ver comentários das funções).
private const val PEAK_WINDOW_S = 40.0
private const val PEAK_FALL_SAMPLES = 6
private const val PEAK_FALL_RATIO = 0.90
private const val START_MAX_KMH = 5.0
private const val START_MIN_TPS_PCT = 50.0
private const val MIN_SEGMENT_S = 1.0
private const val MIN_SPEED_GAIN_KMH = 5.0
private const val MIN_SEGMENT_SAMPLES = 3
private const val SCORE_PEAK_WEIGHT = 2.0
private const val SCORE_GAIN_WEIGHT = 3.0
private const val SCORE_DURATION_WEIGHT = 0.25
private const val SCORE_TPS_WEIGHT = 0.05
private const val KMH_TO_MS = 3.6
private const val TRAPEZOID_HALF = 0.5


/** Amostra de uma corrida: tempo (s), velocidade (km/h) e posição do acelerador (%). */
internal data class RunSample(val timeS: Double, val speedKmh: Double, val tpsPct: Double)

private data class PeakSearchResult(val peakSpeed: Double, val peakIndex: Int)

private fun findPeakFrom(samples: List<RunSample>, start: Int): PeakSearchResult {
    val base = samples[start]
    var peakSpeed = base.speedKmh
    var peakIndex = start
    var fell = 0
    var end = start + 1
    while (end < samples.size && samples[end].timeS - base.timeS <= PEAK_WINDOW_S) {
        val point = samples[end]
        if (point.speedKmh > peakSpeed) {
            peakSpeed = point.speedKmh
            peakIndex = end
            fell = 0
        } else {
            fell += 1
        }
        if (peakIndex > start && fell >= PEAK_FALL_SAMPLES && point.speedKmh < peakSpeed * PEAK_FALL_RATIO) break
        end++
    }
    return PeakSearchResult(peakSpeed, peakIndex)
}

private data class CandidateSegment(val start: Int, val end: Int, val score: Double)

private fun evaluateSegmentCandidate(samples: List<RunSample>, start: Int): CandidateSegment? {
    val base = samples[start]
    val isStart = base.speedKmh <= START_MAX_KMH || base.tpsPct >= START_MIN_TPS_PCT
    val (peakSpeed, peakIndex) = findPeakFrom(samples, start)
    val end = minOf(samples.lastIndex, maxOf(start + 1, peakIndex))
    val duration = samples[end].timeS - base.timeS
    val speedGain = samples[end].speedKmh - base.speedKmh
    if (!isStart || duration < MIN_SEGMENT_S || speedGain < MIN_SPEED_GAIN_KMH) return null

    val score = peakSpeed * SCORE_PEAK_WEIGHT + speedGain * SCORE_GAIN_WEIGHT + duration * SCORE_DURATION_WEIGHT +
        (samples.subList(start, end + 1).maxOfOrNull { it.tpsPct } ?: 0.0) * SCORE_TPS_WEIGHT
    return CandidateSegment(start, end, score)
}

internal fun selectRunSegment(samples: List<RunSample>): List<RunSample> {
    if (samples.isEmpty()) return emptyList()
    var bestStart = 0
    var bestEnd = samples.lastIndex
    var bestScore = Double.NEGATIVE_INFINITY
    for (start in samples.indices) {
        val candidate = evaluateSegmentCandidate(samples, start) ?: continue
        if (candidate.score > bestScore) {
            bestScore = candidate.score
            bestStart = candidate.start
            bestEnd = candidate.end
        }
    }
    return samples.subList(bestStart, minOf(samples.lastIndex, bestEnd) + 1)
}

/** Velocidade (km/h) abaixo da qual o carro é considerado parado, já contando o ruído do sinal. */
internal const val STANDSTILL_KMH = 2.0

/**
 * O seletor de trecho favorece o candidato mais longo e por isso começa no primeiro instante parado:
 * o tempo que o carro ficou esperando antes da largada entraria em todos os tempos (0-100, 60 ft, 400 m...).
 * Aqui o trecho passa a começar no último ponto parado antes de o carro andar de verdade.
 */
internal fun trimStandingStart(segment: List<RunSample>): List<RunSample> {
    val firstMoving = segment.indexOfFirst { it.speedKmh > STANDSTILL_KMH }
    val trim = segment.size >= MIN_SEGMENT_SAMPLES && segment.first().speedKmh <= STANDSTILL_KMH && firstMoving > 0
    return if (trim) segment.subList(firstMoving - 1, segment.size) else segment
}

internal data class RunState(val timeS: Double, val distanceM: Double, val speedKmh: Double)

internal fun cumulativeRunStates(segment: List<RunSample>): List<RunState> {
    val out = mutableListOf<RunState>()
    var distance = 0.0
    out += RunState(segment.first().timeS, 0.0, segment.first().speedKmh)
    for (i in 1 until segment.size) {
        val prev = segment[i - 1]
        val cur = segment[i]
        val dt = max(0.0, cur.timeS - prev.timeS)
        distance += ((prev.speedKmh / KMH_TO_MS) + (cur.speedKmh / KMH_TO_MS)) * TRAPEZOID_HALF * dt
        out += RunState(cur.timeS, distance, cur.speedKmh)
    }
    return out
}

internal fun interpolateStateByDistance(states: List<RunState>, targetM: Double): RunState? =
    states.zipWithNext().firstNotNullOfOrNull { (p, state) ->
        when {
            p.distanceM > targetM || targetM > state.distanceM -> null
            state.distanceM == p.distanceM -> RunState(state.timeS, targetM, state.speedKmh)
            else -> {
                val frac = (targetM - p.distanceM) / (state.distanceM - p.distanceM)
                RunState(
                    timeS = p.timeS + frac * (state.timeS - p.timeS),
                    distanceM = targetM,
                    speedKmh = p.speedKmh + frac * (state.speedKmh - p.speedKmh),
                )
            }
        }
    }

internal fun interpolateStateBySpeed(states: List<RunState>, targetKmh: Double): RunState? =
    states.zipWithNext().firstNotNullOfOrNull { (p, state) ->
        when {
            p.speedKmh > targetKmh || targetKmh > state.speedKmh -> null
            state.speedKmh == p.speedKmh -> RunState(state.timeS, state.distanceM, targetKmh)
            else -> {
                val frac = (targetKmh - p.speedKmh) / (state.speedKmh - p.speedKmh)
                RunState(
                    timeS = p.timeS + frac * (state.timeS - p.timeS),
                    distanceM = p.distanceM + frac * (state.distanceM - p.distanceM),
                    speedKmh = targetKmh,
                )
            }
        }
    }

