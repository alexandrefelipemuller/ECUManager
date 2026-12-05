package com.speeduino.manager.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalizationParityTest {

    private fun keysByLanguage(): Map<String, Set<String>> {
        val source = File("src/desktopMain/kotlin/com/speeduino/manager/desktop/Localization.kt").readText()
        return Regex("""private fun build(\w\w)\(\): Map<String, String> = mapOf\(\n(.*?)\n    \)""", RegexOption.DOT_MATCHES_ALL)
            .findAll(source)
            .associate { m ->
                m.groupValues[1] to Regex("""^\s*"([^"]+)" to """, RegexOption.MULTILINE)
                    .findAll(m.groupValues[2]).map { it.groupValues[1] }.toSet()
            }
    }

    @Test
    fun `toda chave literal usada no codigo existe no ingles, que e o fallback`() {
        val maps = keysByLanguage()
        assertEquals(6, maps.size)
        val usage = Regex("""\b(?:strings|t)(?:\[|\.format\()"([^"$]+)"""")
        val used = File("src/desktopMain/kotlin").walkTopDown()
            .filter { it.extension == "kt" }
            .flatMap { file -> usage.findAll(file.readText()).map { it.groupValues[1] } }
            .toSet()
        assertEquals(emptySet(), used - maps.getValue("EN"))
    }

    @Test
    fun `chave ausente no idioma mostra o ingles`() {
        assertEquals("%d/%d channels selected", Strings(emptyMap())["label.channelsSelected"])
        assertEquals("chave.inexistente", Strings(emptyMap())["chave.inexistente"])
    }
}
