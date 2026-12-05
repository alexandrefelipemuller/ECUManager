package com.speeduino.manager.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TableEditingTest {

    private fun steps(percent: Boolean = true) =
        buildQuickAdjustSteps(listOf(-5, -1, 1, 5), { it.toString() }, percent)

    private fun apply(text: String, label: String) =
        applyQuickAdjust(text, steps().first { it.label == label }, { it.toIntOrNull() }, { it.toString() }, 0..255)

    @Test
    fun `rotulos seguem os passos e o percentual`() {
        assertEquals(listOf("-5", "-1", "+1", "+5", "-5%", "+5%"), steps().map { it.label })
        assertEquals(listOf("-5", "-1", "+1", "+5"), steps(percent = false).map { it.label })
    }

    @Test
    fun `passo fixo soma no campo e respeita a faixa`() {
        assertEquals("85", apply("80", "+5"))
        assertEquals("79", apply("80", "-1"))
        assertEquals("255", apply("253", "+5"))
        assertEquals("0", apply("3", "-5"))
    }

    @Test
    fun `percentual escala e sempre anda ao menos 1`() {
        assertEquals("105", apply("100", "+5%"))
        assertEquals("95", apply("100", "-5%"))
        assertEquals("11", apply("10", "+5%"))
        assertEquals("7", apply("8", "-5%"))
        assertEquals("6", apply("5", "+5%"))
    }

    @Test
    fun `texto invalido deixa o campo como esta`() {
        assertNull(apply("abc", "+1"))
        assertNull(apply("", "+5"))
    }

    @Test
    fun `numeros em decimos vao e voltam inclusive negativos`() {
        assertEquals("-0.5", ScaledNumbers.format(-5, 0.1))
        assertEquals("14.7", ScaledNumbers.format(147, 0.1))
        assertEquals(-5, ScaledNumbers.parse("-0,5", 0.1))
        assertNull(ScaledNumbers.parse("NaN", 0.1))
        assertNull(ScaledNumbers.parse("1.5", 1.0))
        (-400..700).forEach { assertEquals(it, ScaledNumbers.parse(ScaledNumbers.format(it, 0.1), 0.1)) }
    }

    @Test
    fun `avanco em decimos de grau anda em graus`() {
        val deltas = listOf(-1.0, 1.0).map { ScaledNumbers.toRaw(it, 0.1) }
        val format: (Int) -> String = { ScaledNumbers.format(it, 0.1) }
        val steps = buildQuickAdjustSteps(deltas, format, includePercent = false)
        assertEquals(listOf("-1.0", "+1.0"), steps.map { it.label })
        assertEquals("26.0", applyQuickAdjust("25.0", steps[1], { ScaledNumbers.parse(it, 0.1) }, format, -400..700))
    }

    @Test
    fun `texto de AFR usado no ajuste rapido volta ao mesmo valor`() {
        (-100..200).forEach { assertEquals(it, parseAfrValue(ScaledNumbers.format(it, 0.1))) }
    }

    @Test
    fun `historico desfaz uma edicao por vez`() {
        val history = TableEditHistory<List<Int>>()
        assertFalse(history.canUndo)
        history.record(listOf(1), listOf(2))
        history.record(listOf(2), listOf(2))
        history.record(listOf(2), listOf(3))
        assertEquals(listOf(2), history.undo())
        assertEquals(listOf(1), history.undo())
        assertNull(history.undo())
        assertFalse(history.canUndo)

        history.record(listOf(1), listOf(2))
        history.clear()
        assertNull(history.undo())
    }

    @Test
    fun `atalho so atende a tela registrada`() {
        val shortcut = UndoShortcut()
        assertFalse(shortcut.trigger())
        val unregisterFirst = shortcut.register { true }
        assertTrue(shortcut.trigger())
        val unregisterSecond = shortcut.register { true }
        // A tela anterior saindo depois não pode desligar a nova.
        unregisterFirst()
        assertTrue(shortcut.trigger())
        unregisterSecond()
        assertFalse(shortcut.trigger())
    }
}
