package com.speeduino.manager.desktop.compare

import io.ecucore.definition.IniDefinition
import io.ecucore.definition.IniFieldDefinition
import io.ecucore.definition.IniFieldKind
import io.ecucore.definition.IniShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RestorePointDiffTest {

    private val definition = IniDefinition(
        sourceName = "test.ini",
        signature = "speeduino test",
        family = "SPEEDUINO",
        fields = listOf(
            IniFieldDefinition(
                name = "reqFuel", kind = IniFieldKind.SCALAR, dataType = "U08", offset = 0,
                units = "ms", scale = 0.1, translate = 0.0, section = "Constants", page = 1, rawDefinition = "",
            ),
            IniFieldDefinition(
                name = "veTable", kind = IniFieldKind.ARRAY, dataType = "U08", offset = 2,
                shape = IniShape(2,
                        2), scale = 1.0, translate = 0.0, section = "Constants", page = 2, rawDefinition = "",
            ),
        ),
    )

    private fun pages(reqFuel: Int = 80, ve: List<Int> = listOf(50, 60, 70, 80)) = mapOf(
        1 to byteArrayOf(reqFuel.toByte(), 0, 0, 0),
        2 to ByteArray(2) + ve.map { it.toByte() }.toByteArray(),
    )

    @Test
    fun identicalPagesProduceNoDiff() {
        val result = RestorePointDiff.compare(definition, pages(), pages())
        assertTrue(result.isIdentical)
        assertEquals(0, result.totalChanges)
    }

    @Test
    fun scalarChangeIsNamedAndScaled() {
        val result = RestorePointDiff.compare(definition, pages(reqFuel = 80), pages(reqFuel = 92))
        val change = result.scalars.single()
        assertEquals("reqFuel", change.name)
        assertEquals("8", change.pointValue)
        assertEquals("9.2", change.ecuValue)
        assertTrue(result.tables.isEmpty())
        assertTrue(result.rawPages.isEmpty())
    }

    @Test
    fun tableChangeCountsOnlyDifferentCells() {
        val result = RestorePointDiff.compare(definition, pages(), pages(ve = listOf(50, 61, 70, 85)))
        val table = result.tables.single()
        assertEquals("veTable", table.name)
        assertEquals(2, table.changedCells)
        assertEquals(2, table.rows)
        assertEquals(2, table.columns)
    }

    @Test
    fun withoutDefinitionFallsBackToRawBytes() {
        val result = RestorePointDiff.compare(null, pages(), pages(reqFuel = 92))
        assertTrue(result.scalars.isEmpty())
        assertEquals(listOf(RawPageChange(page = 1, changedBytes = 1, totalBytes = 4)), result.rawPages)
    }

    @Test
    fun differentSizesAndMissingPagesAreReportedNotCompared() {
        val point = pages() + (3 to ByteArray(4))
        val ecu = mapOf(1 to ByteArray(8), 2 to pages().getValue(2))
        val result = RestorePointDiff.compare(definition, point, ecu)
        assertEquals(listOf(1), result.sizeMismatchPages)
        assertEquals(listOf(3), result.missingPages)
        assertTrue(result.isIdentical)
    }

    @Test
    fun scalarAndTableChangesOnDifferentPagesAreBothReportedSorted() {
        val result = RestorePointDiff.compare(
            definition,
            pages(),
            pages(reqFuel = 92, ve = listOf(50, 60, 70, 81)),
        )
        assertEquals(listOf(1), result.scalars.map { it.page })
        assertEquals(listOf(2), result.tables.map { it.page })
        assertEquals(2, result.totalChanges)
        assertTrue(result.rawPages.isEmpty())
    }

    @Test
    fun unmappedByteChangeStillShowsUpAsRawPage() {
        // byte 3 da página 1 não pertence a nenhum campo do INI de teste
        val ecu = pages().toMutableMap().also { it[1] = it.getValue(1).copyOf().also { b -> b[3] = 9 } }
        val result = RestorePointDiff.compare(definition, pages(), ecu)
        assertTrue(result.scalars.isEmpty())
        assertEquals(listOf(RawPageChange(1, 1, 4)), result.rawPages)
    }

    @Test
    fun emptyInputsAreIdentical() {
        assertTrue(RestorePointDiff.compare(definition, emptyMap(), emptyMap()).isIdentical)
        assertTrue(RestorePointDiff.compare(null, emptyMap(), emptyMap()).isIdentical)
    }

    @Test
    fun formatTrimsTrailingZerosAndRoundsToThreeDecimals() {
        assertEquals("8", RestorePointDiff.fmt(8.0))
        assertEquals("9.2", RestorePointDiff.fmt(9.2))
        assertEquals("0.333", RestorePointDiff.fmt(1.0 / 3.0))
        assertEquals("-5", RestorePointDiff.fmt(-5.0))
    }
}
