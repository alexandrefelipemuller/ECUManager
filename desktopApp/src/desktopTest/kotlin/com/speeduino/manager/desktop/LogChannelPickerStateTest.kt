package com.speeduino.manager.desktop

import com.speeduino.manager.desktop.feature.logs.*

import io.ecucore.model.logging.LogChannelCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LogChannelPickerStateTest {

    private val labels = mapOf("rpm" to "RPM", "coolant" to "Temp. do motor", "afr" to "AFR", "map" to "MAP")
    private val entries = buildChannelEntries(
        listOf(
            "idleEntryRpm" to listOf(0f, 0f, 0f),
            "coolant [°F]" to listOf(170f, 180f),
            "afr" to listOf(12f, 14.7f),
            "rpm" to listOf(800f, 3000f),
            "map" to listOf(30f, 100f),
            "xyzzy" to listOf(1f, 2f),
        ),
        labels::get,
    )

    @Test
    fun rotuloAmigavelMantemUnidadeDecorada() {
        assertEquals("Temp. do motor [°F]", entries.first { it.name == "coolant [°F]" }.label)
        assertEquals("xyzzy", entries.first { it.name == "xyzzy" }.label)
    }

    @Test
    fun constantesFicamNaUltimaSecao() {
        val sections = groupChannels(entries, "")
        assertNull(sections.last().category)
        assertEquals(listOf("idleEntryRpm"), sections.last().entries.map { it.name })
        assertEquals(LogChannelCategory.ENGINE, sections.first().category)
    }

    @Test
    fun buscaIgnoraAcentoECaixaEProcuraNoRotulo() {
        val names = groupChannels(entries, "TEMP. DÓ").flatMap { s -> s.entries.map { it.name } }
        assertEquals(listOf("coolant [°F]"), names)
        assertTrue(groupChannels(entries, "nada-disso").isEmpty())
    }

    @Test
    fun selecaoPadraoEhRpmMapAfr() {
        assertEquals(listOf("rpm", "map", "afr"), defaultChannelSelection(entries))
    }

    @Test
    fun presetsComMenosDeDoisCanaisSaoOmitidos() {
        val presets = availablePresets(listOf("rpm", "map", "afr", "coolant")).toMap()
        assertEquals(listOf("rpm", "map", "afr"), presets[io.ecucore.model.logging.LogChannelPreset.MIXTURE])
        assertTrue(io.ecucore.model.logging.LogChannelPreset.IDLE in presets)
        assertTrue(io.ecucore.model.logging.LogChannelPreset.IGNITION in presets)
        assertTrue(availablePresets(listOf("rpm")).isEmpty())
    }

    @Test
    fun corDosCanaisRestantesNaoMudaAoRemover() {
        val first = assignColorSlots(emptyMap(), listOf("a", "b", "c"))
        val afterRemove = assignColorSlots(first, listOf("a", "c"))
        assertEquals(first["c"], afterRemove["c"])
        val afterAdd = assignColorSlots(afterRemove, listOf("a", "c", "d"))
        assertEquals(first["b"], afterAdd["d"])
    }
}
