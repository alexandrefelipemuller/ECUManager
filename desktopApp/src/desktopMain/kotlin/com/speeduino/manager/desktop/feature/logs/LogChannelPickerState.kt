package com.speeduino.manager.desktop.feature.logs

import io.ecucore.model.logging.LogChannelCatalog
import io.ecucore.model.logging.LogChannelCategory
import io.ecucore.model.logging.LogChannelPreset
import java.text.Normalizer

/** Um canal do log, já classificado, para o seletor de canais. */
internal data class LogChannelEntry(
    val name: String,
    val label: String,
    val category: LogChannelCategory,
    val priority: Int,
    val min: Float,
    val max: Float,
    val sparkline: List<Float>,
) {
    val isConstant: Boolean get() = min == max
    val hasFriendlyLabel: Boolean get() = label != name
}

/** Seção do seletor; [category] null é a seção dos canais constantes no log. */
internal data class LogChannelSection(
    val category: LogChannelCategory?,
    val entries: List<LogChannelEntry>,
)

private const val SPARKLINE_POINTS = 32
private val DEFAULT_LABEL_KEYS = listOf("rpm", "map", "afr")
private const val DEFAULT_SELECTION_SIZE = 3

/**
 * @param columns pares (nome da coluna, valores y) do log.
 * @param labelFor rótulo amigável para um labelKey do catálogo; null se não houver.
 */
internal fun buildChannelEntries(
    columns: List<Pair<String, List<Float>>>,
    labelFor: (String) -> String?,
): List<LogChannelEntry> = columns.map { (name, values) ->
    val info = LogChannelCatalog.classify(name)
    val unitSuffix = name.substringAfter(" [", "").takeIf { it.isNotEmpty() }?.let { " [$it" }.orEmpty()
    val friendly = info.labelKey?.let(labelFor)?.let { it + unitSuffix }
    LogChannelEntry(
        name = name,
        label = friendly ?: name,
        category = info.category,
        priority = info.priority,
        min = values.minOrNull() ?: 0f,
        max = values.maxOrNull() ?: 0f,
        sparkline = downsample(values, SPARKLINE_POINTS),
    )
}

/** Agrupa por categoria (na ordem do enum), filtra pela busca e põe os constantes no fim. */
internal fun groupChannels(entries: List<LogChannelEntry>, query: String): List<LogChannelSection> {
    val needle = normalizeForSearch(query)
    val filtered = if (needle.isBlank()) entries else entries.filter {
        normalizeForSearch(it.name).contains(needle) || normalizeForSearch(it.label).contains(needle)
    }
    val sorted = filtered.sortedWith(compareBy<LogChannelEntry> { it.priority }.thenBy { it.label.lowercase() })
    val (constants, varying) = sorted.partition { it.isConstant }
    val sections = LogChannelCategory.entries.mapNotNull { category ->
        varying.filter { it.category == category }.takeIf { it.isNotEmpty() }?.let { LogChannelSection(category, it) }
    }
    return if (constants.isEmpty()) sections else sections + LogChannelSection(null, constants)
}

/** RPM, MAP e AFR quando existirem; completa com os de maior prioridade que variam no log. */
internal fun defaultChannelSelection(entries: List<LogChannelEntry>): List<String> {
    val byKey = entries.associateBy { LogChannelCatalog.classify(it.name).labelKey }
    val preferred = DEFAULT_LABEL_KEYS.mapNotNull { byKey[it]?.name }
    val rest = entries
        .filterNot { it.name in preferred || it.isConstant }
        .sortedWith(compareBy<LogChannelEntry> { it.priority }.thenBy { it.category.ordinal })
        .map { it.name }
    return (preferred + rest).take(DEFAULT_SELECTION_SIZE)
}

/**
 * Atribui a cada canal selecionado o menor índice de cor livre, mantendo o índice
 * dos canais que continuam selecionados (remover um canal não muda a cor dos outros).
 */
internal fun assignColorSlots(previous: Map<String, Int>, selected: List<String>): Map<String, Int> {
    val kept = previous.filterKeys { it in selected }
    val used = kept.values.toMutableSet()
    val result = LinkedHashMap<String, Int>()
    selected.forEach { name ->
        val slot = kept[name] ?: generateSequence(0) { it + 1 }.first { it !in used }
        used += slot
        result[name] = slot
    }
    return result
}

internal fun normalizeForSearch(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace("\\p{Mn}+".toRegex(), "")
        .lowercase()
        .trim()

private fun downsample(values: List<Float>, target: Int): List<Float> {
    if (values.size <= target) return values
    val step = values.size.toFloat() / target
    return List(target) { values[(it * step).toInt().coerceAtMost(values.lastIndex)] }
}

private const val MIN_PRESET_CHANNELS = 2

/** Presets que encontram pelo menos dois canais no log, com as colunas resolvidas. */
internal fun availablePresets(columns: List<String>): List<Pair<LogChannelPreset, List<String>>> =
    LogChannelPreset.entries
        .map { it to it.resolve(columns) }
        .filter { (_, channels) -> channels.size >= MIN_PRESET_CHANNELS }

internal fun List<String>.toggled(name: String): List<String> = if (name in this) this - name else this + name
