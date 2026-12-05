package com.speeduino.manager.desktop.feature.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speeduino.manager.desktop.LocalStrings
import com.speeduino.manager.desktop.RestorePoint
import com.speeduino.manager.desktop.compare.RestorePointDiff
import com.speeduino.manager.desktop.compare.RestorePointDiffResult
import com.speeduino.manager.desktop.compare.TableChange
import kotlin.math.abs

private const val COLUMN_WEIGHT = 0.6f
private const val CHANGE_EPSILON = 1e-9
private const val DELTA_NEG_ARGB = 0xFFE53935.toInt()
private const val DELTA_POS_ARGB = 0xFF43A047.toInt()

private sealed interface CompareState {
    data object Loading : CompareState
    data object Failed : CompareState
    data class Ready(val result: RestorePointDiffResult) : CompareState
}

/** Diff entre um ponto de restauração e as páginas lidas agora da ECU. Espelha `RestorePointCompareScreen` do Android. */
@Composable
internal fun RestorePointCompareScreenDesktop(
    point: RestorePoint,
    compare: suspend (RestorePoint) -> Result<RestorePointDiffResult>,
    canRestore: Boolean,
    readOnly: Boolean,
    onRestoreClick: () -> Unit,
    onBack: () -> Unit,
) {
    val strings = LocalStrings.current
    var state by remember(point.id) { mutableStateOf<CompareState>(CompareState.Loading) }

    LaunchedEffect(point.id) {
        state = compare(point).fold(
            onSuccess = { CompareState.Ready(it) },
            onFailure = { CompareState.Failed },
        )
    }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = onBack) { Text(strings["btn_back"]) }
        Text(strings["restore_points_compare_title"], style = MaterialTheme.typography.headlineSmall)
        val title = pointTitle(point, strings.format("restore_points_default_name", point.ecuFamily ?: "ECU"))
        Text(strings.format("restore_points_compare_description", title), style = MaterialTheme.typography.bodyMedium)
        when (val current = state) {
            CompareState.Loading -> Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                Text(strings["restore_points_compare_loading"], modifier = Modifier.padding(start = 12.dp))
            }
            CompareState.Failed -> Text(strings["restore_points_compare_failed"], color = MaterialTheme.colorScheme.error)
            is CompareState.Ready -> CompareContent(current.result, canRestore, readOnly, onRestoreClick)
        }
    }
}

@Composable
private fun CompareContent(
    result: RestorePointDiffResult,
    canRestore: Boolean,
    readOnly: Boolean,
    onRestoreClick: () -> Unit,
) {
    val strings = LocalStrings.current
    Text(
        text = if (result.isIdentical) {
            strings["restore_points_compare_identical"]
        } else {
            strings.format("restore_points_compare_summary", result.scalars.size, result.tables.size, result.rawPages.size)
        },
        style = MaterialTheme.typography.titleSmall,
    )

    val skipped = (result.sizeMismatchPages + result.missingPages).distinct().sorted()
    if (skipped.isNotEmpty()) {
        Text(
            text = strings.format("restore_points_compare_skipped", skipped.joinToString(", ")),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (!result.isIdentical) {
        if (readOnly) {
            Text(strings["save_disabled_read_only_mode"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = onRestoreClick, enabled = canRestore, modifier = Modifier.fillMaxWidth()) {
            Text(strings["restore_points_restore_action"])
        }
    }

    if (result.scalars.isNotEmpty()) {
        SectionTitle(strings["restore_points_compare_scalars"])
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.weight(1f))
                    HeaderText(strings["restore_points_compare_point_label"], Modifier.weight(COLUMN_WEIGHT))
                    HeaderText(strings["restore_points_compare_ecu_label"], Modifier.weight(COLUMN_WEIGHT))
                }
                result.scalars.forEach { change ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(change.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        val unit = change.units?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                        Text(change.pointValue + unit, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(COLUMN_WEIGHT))
                        Text(
                            text = change.ecuValue + unit,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(COLUMN_WEIGHT),
                        )
                    }
                }
            }
        }
    }

    if (result.tables.isNotEmpty()) {
        SectionTitle(strings["restore_points_compare_tables"])
        Text(
            text = strings["restore_points_compare_table_hint"],
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        result.tables.forEach { TableDiffCard(it) }
    }

    if (result.rawPages.isNotEmpty()) {
        SectionTitle(strings["restore_points_compare_raw"])
        result.rawPages.forEach { raw ->
            Text(
                text = strings.format("restore_points_compare_raw_item", raw.page, raw.changedBytes, raw.totalBytes),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun HeaderText(text: String, modifier: Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Heatmap do delta (ponto − ECU): vermelho onde a restauração diminuiria, verde onde aumentaria. */
@Composable
private fun TableDiffCard(table: TableChange) {
    val strings = LocalStrings.current
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.format("restore_points_compare_table_item", table.name, table.changedCells, table.pointValues.size),
                style = MaterialTheme.typography.titleSmall,
            )
            val maxDelta = table.pointValues.indices
                .maxOfOrNull { abs(table.pointValues[it] - table.ecuValues[it]) }
                ?.takeIf { it > 0.0 } ?: 1.0
            Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                for (row in 0 until table.rows) {
                    Row {
                        for (col in 0 until table.columns) {
                            val index = row * table.columns + col
                            DeltaCell(delta = table.pointValues[index] - table.ecuValues[index], maxDelta = maxDelta)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeltaCell(delta: Double, maxDelta: Double) {
    val changed = abs(delta) > CHANGE_EPSILON
    val intensity = (abs(delta) / maxDelta).toFloat().coerceIn(0f, 1f)
    val base = if (delta < 0) Color(DELTA_NEG_ARGB) else Color(DELTA_POS_ARGB)
    val background = if (changed) base.copy(alpha = 0.25f + 0.55f * intensity) else Color.Transparent
    Box(
        modifier = Modifier.size(width = 44.dp, height = 30.dp).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (changed) RestorePointDiff.fmt(delta) else "·",
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            color = if (changed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
