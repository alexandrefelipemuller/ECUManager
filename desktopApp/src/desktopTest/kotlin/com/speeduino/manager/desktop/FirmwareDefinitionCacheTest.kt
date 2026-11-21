package com.speeduino.manager.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** INIs baixados junto com um firmware gravado: busca por assinatura exata e isolamento dos "importados". */
class FirmwareDefinitionCacheTest {
    private val baseDir: File = Files.createTempDirectory("fw-ini-test").toFile()

    @AfterTest
    fun cleanup() {
        baseDir.deleteRecursively()
    }

    private fun ini(signature: String) = """
        [MegaTune]
        signature = "$signature"

        [Constants]
        nPages = 1
        pageSize = 128
        ochBlockSize = 130
    """.trimIndent()

    @Test
    fun `acha o INI do firmware pela assinatura exata`() {
        val repo = DesktopDefinitionRepository(baseDir = baseDir)
        baseDir.resolve("firmware/202402.ini").writeText(ini("speeduino 202402"))
        baseDir.resolve("firmware/202501.4.ini").writeText(ini("speeduino 202501.4"))

        assertEquals("speeduino 202501.4", repo.findFirmwareDefinition("speeduino 202501.4")?.signature)
        assertEquals("speeduino 202402", repo.findFirmwareDefinition("speeduino 202402")?.signature)
        assertNull(repo.findFirmwareDefinition("speeduino 202305"))
    }

    @Test
    fun `INI de firmware nao aparece como importado e arquivo invalido e ignorado`() {
        val repo = DesktopDefinitionRepository(baseDir = baseDir)
        baseDir.resolve("firmware/lixo.ini").writeText("não é um ini")
        baseDir.resolve("firmware/202501.4.ini").writeText(ini("speeduino 202501.4"))

        assertTrue(repo.listImportedDefinitions().isEmpty())
        assertEquals("speeduino 202501.4", repo.findFirmwareDefinition("speeduino 202501.4")?.signature)
    }
}
