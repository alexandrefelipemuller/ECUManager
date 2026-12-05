package com.speeduino.manager.desktop.feature.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.speeduino.manager.desktop.LocalStrings
import io.ecucore.model.logging.LogChannelCategory
import io.ecucore.model.logging.LogChannelPreset
import java.util.Locale

internal fun categoryLabelKey(category: LogChannelCategory?): String = when (category) {
    null -> "log_channel_cat_constant"
    LogChannelCategory.ENGINE -> "log_channel_cat_engine"
    LogChannelCategory.FUEL_MIXTURE -> "log_channel_cat_fuel"
    LogChannelCategory.IGNITION -> "log_channel_cat_ignition"
    LogChannelCategory.TEMPERATURES -> "log_channel_cat_temperatures"
    LogChannelCategory.IDLE -> "log_channel_cat_idle"
    LogChannelCategory.ACCEL_ENRICH -> "log_channel_cat_accel"
    LogChannelCategory.BOOST_VVT -> "log_channel_cat_boost_vvt"
    LogChannelCategory.ELECTRICAL -> "log_channel_cat_electrical"
    LogChannelCategory.SENSORS -> "log_channel_cat_sensors"
    LogChannelCategory.GPS_SPEED -> "log_channel_cat_speed"
    LogChannelCategory.STATUS -> "log_channel_cat_status"
    LogChannelCategory.OTHER -> "log_channel_cat_other"
}

internal fun presetLabelKey(preset: LogChannelPreset): String = when (preset) {
    LogChannelPreset.MIXTURE -> "log_channel_preset_mixture"
    LogChannelPreset.IGNITION -> "log_channel_preset_ignition"
    LogChannelPreset.IDLE -> "log_channel_preset_idle"
    LogChannelPreset.WARMUP -> "log_channel_preset_warmup"
    LogChannelPreset.ACCELERATION -> "log_channel_preset_accel"
}

private fun number(value: Float): String =
    if (value == value.toLong().toFloat()) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

private const val NO_VALUE = "—"

/**
 * Canais ativos como chips junto do gráfico: cor da linha, valor no cursor, Mín/Méd/Máx da
 * janela visível e o botão de remover.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActiveChannelChips(
    entries: List<LogChannelEntry>,
    selected: List<String>,
    colors: Map<String, Color>,
    readings: Map<String, ChannelReading>,
    onRemove: (String) -> Unit,
) {
    val strings = LocalStrings.current
    val byName = remember(entries) { entries.associateBy { it.name } }
    fun reading(value: Float?): String = value?.let(::number) ?: NO_VALUE

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        selected.mapNotNull { byName[it] }.forEach { entry ->
            val color = colors[entry.name]
            val values = readings[entry.name]
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ColorMark(color)
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(entry.label, style = MaterialTheme.typography.labelLarge)
                            values?.cursor?.let {
                                Text(
                                    number(it),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = color ?: Color.Unspecified,
                                )
                            }
                        }
                        Text(
                            strings.format(
                                "log_channel_stats",
                                reading(values?.stats?.min),
                                reading(values?.stats?.avg),
                                reading(values?.stats?.max),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onRemove(entry.name) }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = strings["log_channel_remove"],
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Seletor de canais do visualizador de logs: busca, presets e categorias. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogChannelPicker(
    entries: List<LogChannelEntry>,
    selected: List<String>,
    colors: Map<String, Color>,
    onSelectedChange: (List<String>) -> Unit,
) {
    val strings = LocalStrings.current
    var query by remember { mutableStateOf("") }
    val sections = remember(entries, query) { groupChannels(entries, query) }
    val presets = remember(entries) { availablePresets(entries.map { it.name }) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                strings.format("log_channel_picker_title", selected.size, entries.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onSelectedChange(emptyList()) }, enabled = selected.isNotEmpty()) {
                Text(strings["log_channel_clear"])
            }
        }
        if (presets.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { (preset, channels) ->
                    AssistChip(onClick = { onSelectedChange(channels) }, label = { Text(strings[presetLabelKey(preset)]) })
                }
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(strings["log_channel_search_hint"]) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (sections.isEmpty()) {
            Text(strings["log_channel_no_results"], style = MaterialTheme.typography.bodySmall)
        }
        // Altura limitada: logs rusEFI passam de 400 colunas e o gráfico fica logo abaixo.
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
            sections.forEach { section ->
                item(key = "section:${section.category}") {
                    Text(strings[categoryLabelKey(section.category)], style = MaterialTheme.typography.labelLarge)
                }
                items(section.entries, key = { it.name }) { entry ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = entry.name in selected,
                            onCheckedChange = { onSelectedChange(selected.toggled(entry.name)) },
                        )
                        ColorMark(colors[entry.name])
                        Text(entry.label, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorMark(color: Color?) {
    Box(
        Modifier.size(width = 22.dp, height = 4.dp)
            .background(color ?: Color.Transparent, RoundedCornerShape(4.dp))
    )
    Spacer(Modifier.width(6.dp))
}
