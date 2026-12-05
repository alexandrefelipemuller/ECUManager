package com.speeduino.manager.desktop.feature.logs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.speeduino.manager.desktop.DesktopSettingsStore
import com.speeduino.manager.desktop.LocalStrings
import com.speeduino.manager.desktop.Strings
import com.speeduino.manager.desktop.savedLogsDir
import com.speeduino.manager.desktop.ui.chooseOpenFile
import com.speeduino.manager.performance.PerformanceSpeedSource
import com.speeduino.manager.performance.RunTimes
import com.speeduino.manager.performance.RunTimesAnalyzer
import com.speeduino.manager.performance.RunTimesOutcome
import com.speeduino.manager.performance.SpeedSource
import com.speeduino.manager.performance.SpeedSourceInfo
import com.speeduino.manager.performance.parseCsv
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Logs CSV salvos pelo monitor, do mais recente para o mais antigo. Só CSV: é o que a análise lê. */
internal fun listSavedCsvLogs(dir: File): List<File> =
    dir.listFiles { f -> f.isFile && f.extension.equals("csv", ignoreCase = true) }
        .orEmpty()
        .sortedByDescending { it.lastModified() }

internal data class RunTimesLoad(
    val loading: Boolean = true,
    val logLabel: String? = null,
    val available: List<SpeedSourceInfo>? = null,
    val outcome: RunTimesOutcome? = null,
)

/** Lê e analisa o log; arquivo ausente ou ilegível fica sem resultado. */
internal fun loadRunTimes(file: File?, speedSource: SpeedSource): RunTimesLoad {
    val result = runCatching {
        file?.takeIf { it.exists() }?.readText()?.let { text ->
            val rows = parseCsv(text.removePrefix("﻿"))
            PerformanceSpeedSource.available(rows) to RunTimesAnalyzer.analyze(rows, speedSource)
        }
    }.getOrNull()
    return RunTimesLoad(
        loading = false,
        logLabel = file?.name,
        available = result?.first,
        outcome = result?.second,
    )
}

/**
 * Tempos da corrida (0-60, 0-100, 100-200, 60 ft, 1/8 e 1/4 de milha) do log salvo mais recente,
 * de um log escolhido entre os salvos ou de um CSV qualquer.
 * Só usa tempo e velocidade: não precisa de peso do carro e não depende do dinamômetro virtual.
 * Espelha o `RunTimesScreen` do app Android (sem histórico de corridas).
 */
@Composable
internal fun RunTimesScreenDesktop(logsDir: File = savedLogsDir()) {
    val strings = LocalStrings.current
    var speedSource by remember { mutableStateOf(DesktopSettingsStore.loadSpeedSource()) }
    var reload by remember { mutableIntStateOf(0) }
    // Log escolhido pelo usuário; `null` = o salvo mais recente.
    var picked by remember { mutableStateOf<File?>(null) }
    var picking by remember { mutableStateOf(false) }
    var load by remember { mutableStateOf(RunTimesLoad()) }

    LaunchedEffect(speedSource, reload, picked) {
        load = load.copy(loading = true)
        load = withContext(Dispatchers.IO) {
            // Se o log escolhido foi apagado ou renomeado, volta para o mais recente.
            val file = picked?.takeIf { it.exists() } ?: listSavedCsvLogs(logsDir).firstOrNull()
            loadRunTimes(file, speedSource)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            strings.format("virtual_dyno_log_label", load.logLabel ?: strings["virtual_dyno_log_none"]),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picked = null; reload++ }) { Text(strings["virtual_dyno_use_latest_log"]) }
            OutlinedButton(onClick = { picking = true }) { Text(strings["run_times_pick_log"]) }
            OutlinedButton(onClick = {
                chooseOpenFile(strings["label.logViewerOpenCsvTitle"])?.let { picked = it; reload++ }
            }) { Text(strings["label.logViewerOpenCsvAction"]) }
        }
        if (picking) {
            RunTimesLogPickerDialog(
                logsDir = logsDir,
                onPick = { picked = it; picking = false },
                onDismiss = { picking = false },
            )
        }

        SpeedSourceSelector(
            selected = speedSource,
            available = load.available,
            onSelect = {
                speedSource = it
                runCatching { DesktopSettingsStore.saveSpeedSource(it) }
            },
        )

        val outcome = load.outcome
        when {
            load.loading -> CircularProgressIndicator()
            load.logLabel == null || outcome == null ->
                MessageCard(strings["run_times_no_log_title"], strings["label.runTimesNoLogBody"])
            else -> RunTimesOutcomeContent(outcome)
        }
    }
}

@Composable
private fun RunTimesLogPickerDialog(logsDir: File, onPick: (File) -> Unit, onDismiss: () -> Unit) {
    val strings = LocalStrings.current
    val logs = remember(logsDir) { listSavedCsvLogs(logsDir) }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings["run_times_pick_log"]) },
        text = {
            if (logs.isEmpty()) {
                Text(strings["saved_logs_empty"])
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(logs, key = { it.path }) { log ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(log) }.padding(vertical = 8.dp)) {
                            Text(log.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                dateFormat.format(Date(log.lastModified())),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings["btn_cancel"]) } },
    )
}

private fun speedSourceLabel(strings: Strings, source: SpeedSource): String = strings[
    when (source) {
        SpeedSource.AUTO -> "speed_source_auto"
        SpeedSource.ECU -> "speed_source_ecu"
        SpeedSource.OBD2 -> "speed_source_obd2"
        SpeedSource.GPS -> "speed_source_gps"
    }
]

/** Escolha da fonte de velocidade; com o log lido, mostra qual fonte será usada e a taxa efetiva. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeedSourceSelector(
    selected: SpeedSource,
    available: List<SpeedSourceInfo>?,
    onSelect: (SpeedSource) -> Unit,
) {
    val strings = LocalStrings.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings["speed_source_title"], style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpeedSource.entries.forEach { source ->
                FilterChip(
                    selected = selected == source,
                    onClick = { onSelect(source) },
                    enabled = source == SpeedSource.AUTO || available == null || available.any { it.source == source },
                    label = { Text(speedSourceLabel(strings, source)) },
                )
            }
        }
        if (available == null) return@Column
        val used = PerformanceSpeedSource.choose(available, selected)
        val hz = used?.effectiveHz
        Text(
            when {
                available.isEmpty() -> strings["speed_source_none_in_log"]
                used == null -> strings.format("speed_source_missing_in_log", speedSourceLabel(strings, selected))
                hz != null -> strings.format(
                    "speed_source_using_rate",
                    speedSourceLabel(strings, used.source),
                    String.format(Locale.getDefault(), "%.1f", hz),
                )
                else -> strings.format("speed_source_using", speedSourceLabel(strings, used.source))
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (hz != null && hz < RunTimesAnalyzer.LOW_RATE_HZ) LowRateWarning()
    }
}

@Composable
private fun LowRateWarning() {
    Text(
        LocalStrings.current["speed_source_low_rate_warning"],
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun MessageCard(title: String, body: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RunTimesOutcomeContent(outcome: RunTimesOutcome) {
    val strings = LocalStrings.current
    when (outcome) {
        is RunTimesOutcome.Success -> RunTimesCard(outcome.times)
        RunTimesOutcome.EmptyLog -> MessageCard(strings["run_times_empty_title"], strings["run_times_empty_body"])
        RunTimesOutcome.NoSpeedSignal ->
            MessageCard(strings["run_times_no_speed_title"], strings["run_times_no_speed_body"])
        is RunTimesOutcome.SourceMissing -> MessageCard(
            strings["run_times_source_missing_title"],
            strings.format("run_times_source_missing_body", speedSourceLabel(strings, outcome.requested)),
        )
        is RunTimesOutcome.NoRunDetected -> MessageCard(
            strings["run_times_no_run_title"],
            strings.format("run_times_no_run_body", String.format(Locale.getDefault(), "%.0f", outcome.maxSpeedKmh)),
        )
    }
}

@Composable
private fun RunTimesCard(t: RunTimes) {
    val strings = LocalStrings.current
    fun sec(v: Double?) = v?.let { String.format(Locale.getDefault(), "%.2f s", it) } ?: "—"
    fun kmh(v: Double) = String.format(Locale.getDefault(), "%.0f km/h", v)
    fun trap(v: Double?) = v?.let { " · ${kmh(it)}" }.orEmpty()

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings["run_times_result_title"], style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                strings.format(
                    "run_times_result_subtitle",
                    speedSourceLabel(strings, t.source.source),
                    String.format(Locale.getDefault(), "%.1f", t.durationS),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TimeRow("run_times_0_60", sec(t.zeroTo60S))
            TimeRow("run_times_0_100", sec(t.zeroTo100S))
            TimeRow("run_times_100_200", sec(t.hundredTo200S))
            TimeRow("run_times_60ft", sec(t.sixtyFtS))
            TimeRow("run_times_eighth", sec(t.eighthMileS) + trap(t.eighthMileTrapKmh))
            TimeRow("run_times_quarter", sec(t.quarterMileS) + trap(t.quarterMileTrapKmh))
            TimeRow("run_times_max_speed", kmh(t.maxSpeedKmh))
        }
    }
    if (!t.standingStart) {
        Text(
            strings["run_times_rolling_start_note"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (t.lowUpdateRate) LowRateWarning()
}

@Composable
private fun TimeRow(labelKey: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(LocalStrings.current[labelKey], style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
