package com.speeduino.manager.desktop.compare

import io.ecucore.model.EcuFamily
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class RestorePointCompareReaderTest {

    @Test
    fun skipsStatusPageOnlyOnSpeeduino() {
        assertEquals(setOf(0), restoreCompareSkips(EcuFamily.SPEEDUINO))
        assertEquals(emptySet(), restoreCompareSkips(EcuFamily.MS2))
    }

    @Test
    fun retriesAndLeavesUnreadablePagesOutSoTheDiffReportsThem() = runBlocking {
        val point = mapOf(1 to ByteArray(4), 2 to ByteArray(4))
        val attempts = mutableMapOf<Int, Int>()
        val ecu = readPagesForCompare(point) { page, size ->
            val attempt = (attempts[page] ?: 0) + 1
            attempts[page] = attempt
            if (page == 2 || attempt == 1) error("timeout")
            ByteArray(size)
        }
        assertEquals(mapOf(1 to 2, 2 to 3), attempts.toMap())
        assertEquals(setOf(1), ecu.keys)
        assertEquals(listOf(2), RestorePointDiff.compare(null, point, ecu).missingPages)
    }
}
