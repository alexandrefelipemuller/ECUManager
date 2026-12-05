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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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

/** Seletor de canais do visualizador de logs: busca, presets, categorias e Mín/Méd/Máx. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LogChannelPicker(
    entries: List<LogChannelEntry>,
    averages: Map<String, Float>,
    selected: List<String>,
    colors: Map<String, Color>,
    onSelectedChange: (List<String>) -> Unit,
) {
    val strings = LocalStrings.current
    var query by remember { mutableStateOf("") }
    val sections = remember(entries, query) { groupChannels(entries, query) }
    val presets = remember(entries) { availablePresets(entries.map { it.name }) }
    val byName = remember(entries) { entries.associateBy { it.name } }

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
        selected.mapNotNull { byName[it] }.forEach { entry ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                ColorMark(colors[entry.name])
                Text(entry.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(220.dp))
                Text(
                    strings.format(
                        "log_channel_stats",
                        number(entry.min),
                        number(averages[entry.name] ?: 0f),
                        number(entry.max),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
