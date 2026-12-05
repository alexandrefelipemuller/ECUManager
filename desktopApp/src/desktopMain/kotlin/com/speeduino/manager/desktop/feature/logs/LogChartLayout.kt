package com.speeduino.manager.desktop.feature.logs

/** Geometria e estatísticas do gráfico do visualizador de logs (lógica pura, sem Compose). */

internal data class LogPoint(
    val x: Float,
    val y: Float
)

internal const val CHART_HEIGHT_DP = 320f
internal const val LANE_HEIGHT_DP = 110f

/** Teto do gráfico: alturas muito grandes estouram o limite de Constraints do Compose. */
internal const val MAX_CHART_HEIGHT_DP = 4_000f

/** No modo empilhado a altura cresce com o número de canais. */
internal fun chartHeightDp(stacked: Boolean, laneCount: Int): Float =
    if (stacked) (LANE_HEIGHT_DP * laneCount).coerceIn(CHART_HEIGHT_DP, MAX_CHART_HEIGHT_DP) else CHART_HEIGHT_DP

/**
 * Faixas verticais do gráfico, em px. Empilhado: cada canal numa faixa própria, com espaço
 * para o rótulo no topo; sobreposto: todos usam a mesma área.
 */
internal data class LaneLayout(
    val stacked: Boolean,
    val laneCount: Int,
    val top: Float,
    val height: Float,
    val gap: Float,
    val labelSpace: Float,
) {
    private val laneHeight: Float = if (stacked) height / laneCount.coerceAtLeast(1) else height

    fun laneTop(index: Int): Float = top + if (stacked) laneHeight * index else 0f

    /** Posição vertical de um valor normalizado (0 = mínimo, 1 = máximo) do canal [index]. */
    fun yFor(index: Int, normalized: Float): Float {
        val innerGap = if (stacked) gap else 0f
        val innerLabel = if (stacked) labelSpace else 0f
        val bottom = laneTop(index) + laneHeight - innerGap / 2f
        return bottom - normalized * (laneHeight - innerGap - innerLabel).coerceAtLeast(0f)
    }
}

/** O que o gráfico mostra: cursor e janela de tempo visível. */
internal data class ChartView(val cursorX: Float?, val fromX: Float, val toX: Float)

/**
 * Janela de tempo visível na rolagem horizontal. O gráfico ocupa [contentWidthPx] com [paddingPx]
 * de cada lado; sem viewport medido ainda, vale o log inteiro.
 */
internal fun visibleTimeRange(
    scrollPx: Int,
    viewportPx: Int,
    contentWidthPx: Float,
    paddingPx: Float,
    xMax: Float,
): Pair<Float, Float> {
    val plotWidth = contentWidthPx - paddingPx * 2f
    if (viewportPx <= 0 || plotWidth <= 0f) return 0f to xMax
    fun timeAt(px: Float): Float = ((px - paddingPx) / plotWidth).coerceIn(0f, 1f) * xMax
    return timeAt(scrollPx.toFloat()) to timeAt(scrollPx.toFloat() + viewportPx)
}

/** Mín/Méd/Máx de um sinal dentro de uma janela de tempo. */
internal data class SeriesStats(val min: Float, val avg: Float, val max: Float, val count: Int)

/** Estatísticas dos pontos com x em [fromX, toX]; `null` se a janela não contém nenhum ponto. */
internal fun computeWindowStats(points: List<LogPoint>, fromX: Float, toX: Float): SeriesStats? {
    var count = 0
    var sum = 0.0
    var lo = Float.POSITIVE_INFINITY
    var hi = Float.NEGATIVE_INFINITY
    for (p in points) {
        if (p.x < fromX || p.x > toX || p.y.isNaN()) continue
        count++
        sum += p.y
        if (p.y < lo) lo = p.y
        if (p.y > hi) hi = p.y
    }
    return if (count == 0) null else SeriesStats(lo, (sum / count).toFloat(), hi, count)
}

/** Leitura de um canal no gráfico: valor no cursor e estatísticas da janela visível. */
internal data class ChannelReading(val cursor: Float?, val stats: SeriesStats?)
