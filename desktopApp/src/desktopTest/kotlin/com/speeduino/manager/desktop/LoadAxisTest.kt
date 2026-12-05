package com.speeduino.manager.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LoadAxisTest {

    @Test
    fun `eixo em decimos de kPa e mostrado e editado em kPa`() {
        assertEquals("100", formatLoadBin(1000, 0.1))
        assertEquals("37.5", formatLoadBin(375, 0.1))
        assertEquals(375, parseLoadBin("37,5", 0.1))
        assertEquals(1000, parseLoadBin(" 100 ", 0.1))
        assertEquals(1000, liveLoadToRaw(100, 0.1))
    }

    @Test
    fun `escala 1 mantem o inteiro`() {
        assertEquals("100", formatLoadBin(100, 1.0))
        assertEquals(100, parseLoadBin("100", 1.0))
        assertNull(parseLoadBin("10.5", 1.0))
        assertNull(parseLoadBin("NaN", 0.1))
    }
}
