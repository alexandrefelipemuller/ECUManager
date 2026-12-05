package com.speeduino.manager.desktop

import com.speeduino.manager.desktop.feature.logs.*

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LogChartLayoutTest {

    private fun lanes(stacked: Boolean) =
        LaneLayout(stacked = stacked, laneCount = 3, top = 10f, height = 300f, gap = 6f, labelSpace = 16f)

    @Test
    fun alturaCresceComOsCanaisSoNoModoEmpilhado() {
        assertEquals(CHART_HEIGHT_DP, chartHeightDp(stacked = true, laneCount = 1))
        assertEquals(LANE_HEIGHT_DP * 6, chartHeightDp(stacked = true, laneCount = 6))
        assertEquals(MAX_CHART_HEIGHT_DP, chartHeightDp(stacked = true, laneCount = 400))
        assertEquals(CHART_HEIGHT_DP, chartHeightDp(stacked = false, laneCount = 6))
    }

    @Test
    fun cadaCanalEmpilhadoFicaDentroDaSuaFaixa() {
        val layout = lanes(stacked = true)
        repeat(3) { index ->
            val top = 10f + 100f * index
            assertEquals(top, layout.laneTop(index))
            assertEquals(top + 97f, layout.yFor(index, 0f)) // meio espaçamento abaixo
            assertEquals(top + 19f, layout.yFor(index, 1f)) // sobra o rótulo no topo
            assertTrue(layout.yFor(index, 1f) < layout.yFor(index, 0f))
        }
    }

    @Test
    fun sobrepostoUsaAAreaInteiraParaTodosOsCanais() {
        val layout = lanes(stacked = false)
        repeat(3) { index ->
            assertEquals(310f, layout.yFor(index, 0f))
            assertEquals(10f, layout.yFor(index, 1f))
        }
    }

    @Test
    fun janelaVisivelAcompanhaARolagem() {
        // 1000 px de desenho + 24 px de cada lado para 100 s de log.
        fun range(scroll: Int, viewport: Int) = visibleTimeRange(scroll, viewport, 1048f, 24f, 100f)
        assertEquals(0f to 100f, range(0, 1048))
        assertEquals(0f to 100f, range(0, 2000))
        assertEquals(25f to 50f, range(274, 250))
        assertEquals(75f to 100f, range(774, 274))
        assertEquals(0f to 100f, range(0, 0)) // ainda sem medida
    }

    @Test
    fun estatisticasConsideramSoAJanela() {
        val points = listOf(LogPoint(0f, 100f), LogPoint(1f, 10f), LogPoint(2f, Float.NaN), LogPoint(3f, 30f), LogPoint(4f, 500f))
        assertEquals(SeriesStats(min = 10f, avg = 20f, max = 30f, count = 2), computeWindowStats(points, 1f, 3f))
        assertNull(computeWindowStats(points, 5f, 6f))
        assertNull(computeWindowStats(points, 1.5f, 2.5f))
    }
}
