package com.speeduino.manager.performance

import java.util.Locale

private const val MS_PER_SECOND_D = 1000.0

/** De onde vem a velocidade usada nos tempos de performance. */
enum class SpeedSource {
    /** Escolhe sozinho: ECU, depois OBD2, depois GPS — a primeira que mostra o carro andando. */
    AUTO,

    /** Sinal de velocidade da ECU (VSS) ou coluna de velocidade genérica de um log externo. */
    ECU,

    /** Velocidade lida por OBD2/PSA (`candidate_speed_kph`). */
    OBD2,

    /** GPS (`gps_speed_kmh`), gravado no log pelo app do celular. */
    GPS,
}

/** O que um log tem de uma fonte de velocidade. [effectiveHz] conta só mudanças de valor, com o carro em movimento. */
data class SpeedSourceInfo(
    val source: SpeedSource,
    val column: String,
    val samples: Int,
    val maxKmh: Double,
    val effectiveHz: Double?,
) {
    val hasMotion: Boolean get() = maxKmh >= PerformanceSpeedSource.MOVING_KMH
}

/** Fonte escolhida para um log, com o resultado de [PerformanceSpeedSource.resolve]. */
data class SpeedResolution(val requested: SpeedSource, val used: SpeedSourceInfo)

/**
 * Descobre quais velocidades um log tem e prepara as linhas para o relatório de tempos.
 * Não mistura fontes: uma corrida usa uma fonte só (misturar relógios diferentes estraga a cronometragem).
 */
object PerformanceSpeedSource {
    const val MOVING_KMH = 5.0

    // Ordem importa: a primeira coluna presente vence (mantém a ordem que o dinamômetro já usava).
    private val ECU_ALIASES = listOf("speed_kmh", "speed", "vehicle_speed", "vss", "vss1", "vehiclespeedkph", "kph",
            "kmh")
    private val OBD2_ALIASES = listOf("candidate_speed_kph", "candidate_speed_kmh")
    private val GPS_ALIASES = listOf("gps_speed_kmh")

    private val CONCRETE = listOf(SpeedSource.ECU, SpeedSource.OBD2, SpeedSource.GPS)

    private fun aliases(source: SpeedSource): List<String> = when (source) {
        SpeedSource.ECU -> ECU_ALIASES
        SpeedSource.OBD2 -> OBD2_ALIASES
        SpeedSource.GPS -> GPS_ALIASES
        SpeedSource.AUTO -> emptyList()
    }

    internal fun normalizeKey(key: String): String = key.trim().lowercase(Locale.US)
        .replace("[", "").replace("]", "")
        .replace("%", "pct").replace("/", "_").replace(" ", "_")

    /** Nome original da coluna do log que corresponde ao primeiro alias presente, ou `null`. */
    private fun findColumn(rows: List<Map<String, String>>, source: SpeedSource): String? {
        val keys = rows.firstOrNull()?.keys ?: return null
        val byNormalized = keys.associateBy { normalizeKey(it) }
        return aliases(source).firstNotNullOfOrNull { byNormalized[it] }
    }

    /** Tempo da linha em ms desde o início: `time_ms`, ou `timestamp_ms` relativo à primeira linha. */
    internal fun timesMs(rows: List<Map<String, String>>): List<Double?> {
        fun column(name: String): List<Double?>? {
            val key = rows.firstOrNull()?.keys?.firstOrNull { normalizeKey(it) == name } ?: return null
            return rows.map { it[key]?.toNumber() }
        }
        // Prefere tempo relativo; senão rebaseia o timestamp absoluto no primeiro ponto válido.
        return column("time_ms") ?: column("timestamp_ms")?.let { abs ->
            abs.firstOrNull { it != null }?.let { first -> abs.map { it?.minus(first) } }
        } ?: rows.map { null }
    }

    /** Taxa (Hz) em que o valor realmente muda, medida só entre o primeiro e o último ponto com o carro andando. */
    internal fun effectiveHz(timesMs: List<Double?>, speeds: List<Double?>): Double? {
        val idx = speeds.indices.filter { (speeds[it] ?: 0.0) >= MOVING_KMH && timesMs[it] != null }
        if (idx.size < 2) return null
        val from = idx.first()
        val to = idx.last()
        val seconds = (timesMs[to]!! - timesMs[from]!!) / MS_PER_SECOND_D
        var changes = 0
        var prev: Double? = null
        for (i in from..to) {
            val v = speeds[i] ?: continue
            if (prev != null && v != prev) changes++
            prev = v
        }
        return if (seconds <= 0.0) null else changes / seconds
    }

    fun info(rows: List<Map<String, String>>, source: SpeedSource): SpeedSourceInfo? {
        val column = findColumn(rows, source) ?: return null
        val speeds = rows.map { it[column]?.toNumber() }
        val valid = speeds.filterNotNull()
        return if (valid.isEmpty()) null else SpeedSourceInfo(
            source = source,
            column = column,
            samples = valid.size,
            maxKmh = valid.max(),
            effectiveHz = effectiveHz(timesMs(rows), speeds),
        )
    }

    /** As fontes concretas presentes no log (com pelo menos um valor numérico), na ordem ECU, OBD2, GPS. */
    fun available(rows: List<Map<String, String>>): List<SpeedSourceInfo> = CONCRETE.mapNotNull { info(rows, it) }

    /** Fonte efetiva para [requested] entre as [available]; `null` se não houver. */
    fun choose(available: List<SpeedSourceInfo>, requested: SpeedSource): SpeedSourceInfo? = when (requested) {
        SpeedSource.AUTO -> available.firstOrNull { it.hasMotion } ?: available.firstOrNull()
        else -> available.firstOrNull { it.source == requested }
    }

    fun resolve(rows: List<Map<String, String>>, requested: SpeedSource): SpeedResolution? =
        choose(available(rows), requested)?.let { SpeedResolution(requested, it) }

    /**
     * Linhas para o relatório de tempos: acrescenta `time_ms` (se faltar) e grava a velocidade da fonte
     * escolhida em `speed_kmh`. Não altera as linhas originais nem o que alimenta a estimativa de potência.
     */
    fun performanceRows(rows: List<Map<String, String>>, resolution: SpeedResolution?): List<Map<String, String>> {
        val times = timesMs(rows)
        return rows.mapIndexed { i, row ->
            val out = row.toMutableMap()
            if (out.keys.none { normalizeKey(it) == "time_ms" }) {
                times[i]?.let { out["time_ms"] = it.toString() }
            }
            if (resolution != null) {
                row[resolution.used.column]?.takeIf { it.toNumber() != null }?.let { out["speed_kmh"] = it }
            }
            out
        }
    }
}

private fun String.toNumber(): Double? = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
