package com.speeduino.manager.desktop

import com.speeduino.manager.desktop.firmware.SpeeduinoOnlineInfoParser
import io.ecucore.firmware.FirmwareBoard
import io.ecucore.firmware.FirmwareVariants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeeduinoOnlineInfoParserTest {

    @Test
    fun `releases do GitHub com assets e rascunho ignorado`() {
        val json = """
            [
              {"tag_name": "draft1", "draft": true, "assets": []},
              {"tag_name": "betatest", "name": "Beta Test", "prerelease": true, "body": "## Novidades\r\n- **VE** melhor\r\n- ver [docs](https://x)",
               "assets": [
                 {"name": "slowduino_main_atmega2560_speeduinoV04.hex", "browser_download_url": "https://github.com/a/b/releases/download/betatest/slowduino_main_atmega2560_speeduinoV04.hex"},
                 {"name": "slowduino_202402.ini", "browser_download_url": "https://github.com/a/b/releases/download/betatest/slowduino_202402.ini"},
                 {"name": "evil.hex", "browser_download_url": "http://inseguro/evil.hex"}
               ]}
            ]
        """.trimIndent()
        val releases = SpeeduinoOnlineInfoParser.parseGitHubReleases(json)
        assertEquals(listOf("betatest"), releases.map { it.tag })
        val r = releases.single()
        assertTrue(r.prerelease)
        assertEquals("Beta Test", r.notes.title)
        assertEquals("Novidades\n• VE melhor\n• ver docs", r.notes.body)
        assertNull(r.assets["evil.hex"])
        assertEquals(
            "slowduino_main_atmega2560_speeduinoV04.hex",
            FirmwareVariants.SLOWDUINO.firmwareAssetFor(FirmwareBoard.ATMEGA2560, r.assets.keys.toList()),
        )
    }

    @Test
    fun `base tunes aceitam array ou objeto e descartam entradas incompletas`() {
        val asArray = """[{"make":"VW","filename":"ap.msq","displayName":"AP 1.8","type":"Stock","provider":"X","board":"v0.4"},{"make":"","filename":"x.msq"}]"""
        val asObject = """{"b":{"make":"Mazda","filename":"mx5.msq"},"a":{"make":"Audi","filename":"a4.msq","displayName":"A4"}}"""
        assertEquals(listOf("AP 1.8"), SpeeduinoOnlineInfoParser.parseBaseTunes(asArray).map { it.displayName })
        assertEquals(listOf("A4", "mx5"), SpeeduinoOnlineInfoParser.parseBaseTunes(asObject).map { it.displayName })
    }

    @Test
    fun `versao a partir da assinatura`() {
        assertEquals("202501.4", SpeeduinoOnlineInfoParser.versionFromSignature("speeduino 202501.4"))
        assertEquals("202402", SpeeduinoOnlineInfoParser.versionFromSignature(" Speeduino 202402 "))
        assertNull(SpeeduinoOnlineInfoParser.versionFromSignature("MS2Extra comms342"))
        assertNull(SpeeduinoOnlineInfoParser.versionFromSignature(null))
    }
}
