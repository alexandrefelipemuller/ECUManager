package com.speeduino.manager.desktop.feature.configs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.speeduino.manager.desktop.LocalStrings
import com.speeduino.manager.desktop.ReportUnsavedChanges
import io.ecucore.model.Ms2WritableFields
import kotlinx.coroutines.launch

private const val SENSOR_TYPE_WB = 3
private const val SENSOR_TYPE_DUAL_WB = 4
private const val ALG_SIMPLE = 0
private const val ALG_INVALID = 1
private const val ALG_PID = 2
private const val ALG_NONE = 3
private const val SENSOR_TYPES_PER_ROW = 3

/** Tipo de sonda: valor do .ini -> rótulo. 5..7 são INVALID no .ini e não aparecem. */
private val SENSOR_TYPES = listOf(
    0 to "ms2_ego_type_off",
    1 to "ms2_ego_type_nb",
    2 to "ms2_ego_type_dual_nb",
    SENSOR_TYPE_WB to "ms2_ego_type_wb",
    SENSOR_TYPE_DUAL_WB to "ms2_ego_type_dual_wb",
)

/** Algoritmo: 1 é INVALID no .ini. */
private val ALGORITHMS = listOf(
    ALG_SIMPLE to "ms2_ego_alg_simple",
    ALG_PID to "ms2_ego_alg_pid",
    ALG_NONE to "ms2_ego_alg_none",
)

private val NUMERIC_FIELDS = listOf(
    Ms2WritableFields.EGO_COUNT to "ms2_ego_f_count",
    Ms2WritableFields.EGO_DELTA to "ms2_ego_f_delta",
    Ms2WritableFields.EGO_LIMIT to "ms2_ego_f_limit",
    Ms2WritableFields.EGO_TEMP to "ms2_ego_f_temp",
    Ms2WritableFields.EGO_RPM to "ms2_ego_f_rpm",
    Ms2WritableFields.EGO_TPS_MAX to "ms2_ego_f_tps_max",
    Ms2WritableFields.EGO_MAP_MAX to "ms2_ego_f_map_max",
    Ms2WritableFields.EGO_MAP_MIN to "ms2_ego_f_map_min",
    Ms2WritableFields.EGO_START_DELAY to "ms2_ego_f_start_delay",
    Ms2WritableFields.EGO_KP to "ms2_ego_f_kp",
    Ms2WritableFields.EGO_KI to "ms2_ego_f_ki",
    Ms2WritableFields.EGO_KD to "ms2_ego_f_kd",
)

internal val MS2_EGO_FIELDS =
    NUMERIC_FIELDS.map { it.first } + Ms2WritableFields.EGO_TYPE + Ms2WritableFields.EGO_ALGORITHM

/** Campos numéricos mostrados: mesmas condições do diálogo "EGO Control" do .ini. */
internal fun ms2EgoVisibleFields(type: Int, algorithm: Int): List<String> =
    if (type <= 0) emptyList() else NUMERIC_FIELDS.map { it.first }.filter { n ->
        when (n) {
            Ms2WritableFields.EGO_DELTA -> algorithm == ALG_SIMPLE
            Ms2WritableFields.EGO_START_DELAY -> algorithm < ALG_NONE
            Ms2WritableFields.EGO_KP, Ms2WritableFields.EGO_KI, Ms2WritableFields.EGO_KD -> algorithm == ALG_PID
            else -> true
        }
    }

/** A janela de MAP só faz sentido com o limite inferior abaixo do superior. */
internal fun ms2EgoMapWindowInvalid(parsed: Map<String, Double?>): Boolean {
    val max = parsed[Ms2WritableFields.EGO_MAP_MAX]
    val min = parsed[Ms2WritableFields.EGO_MAP_MIN]
    return max != null && min != null && min >= max
}

/**
 * Correção por sonda (EGO / AFR-O2) da MS2: tipo de sonda, algoritmo (simples ou PID) e janela de atuação.
 * Equivale ao diálogo "EGO Control" do TunerStudio, sem as portas da sonda (egoport/ego2port) nem o alvo de
 * banda estreita (`AFRTarget` tem escala diferente conforme `#if LAMBDA`, que o parser do .ini não avalia).
 */
@Composable
internal fun Ms2EgoScreen(
    isConnected: Boolean,
    readOnly: Boolean,
    backend: Ms2CurveBackend,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val strings = LocalStrings.current
    var fields by remember { mutableStateOf<Map<String, Double>?>(null) }
    var texts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    var pendingType by remember { mutableStateOf<Int?>(null) }
    val loadError = strings["ms2_ego_load_error"]
    val savedMsg = strings["ms2_ego_saved"]
    val saveError = strings["ms2_ego_save_error"]

    LaunchedEffect(isConnected, reloadKey) {
        if (!isConnected) return@LaunchedEffect
        loading = true
        backend.readFields(MS2_EGO_FIELDS)
            .onSuccess { f ->
                fields = f
                texts = ms2FieldTexts(NUMERIC_FIELDS.map { it.first }, f)
            }
            .onFailure { message = loadError + " " + (it.message ?: "") }
        loading = false
    }

    fun save(changes: Map<String, Double>) {
        scope.launch {
            val r = backend.writeFields(changes)
            message = r.fold({ savedMsg }, { saveError + " " + (it.message ?: "") })
            if (r.isSuccess) reloadKey++
        }
    }

    pendingType?.let { novo ->
        AlertDialog(
            onDismissRequest = { pendingType = null },
            title = { Text(strings["ms2_ego_confirm_title"]) },
            text = { Text(strings.format("ms2_ego_confirm_text", strings[SENSOR_TYPES.first { it.first == novo }.second])) },
            confirmButton = {
                TextButton(onClick = {
                    pendingType = null
                    save(mapOf(Ms2WritableFields.EGO_TYPE to novo.toDouble()))
                }) { Text(strings["ms2_idle_confirm_ok"]) }
            },
            dismissButton = { TextButton(onClick = { pendingType = null }) { Text(strings["ms2_idle_cancel"]) } },
        )
    }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings["ms2_ego_title"], style = MaterialTheme.typography.headlineSmall)
        Text(strings["ms2_ego_desc"], style = MaterialTheme.typography.bodyMedium)
        // Os chips gravam na hora, então ficam bloqueados em modo somente leitura.
        if (readOnly) Text(strings["label.readOnlySafeModeActive"], color = MaterialTheme.colorScheme.error)
        val f = fields
        when {
            !isConnected -> Text(strings["ms2_idle_connect_first"])
            loading -> CircularProgressIndicator()
            f != null -> {
                val type = f.getValue(Ms2WritableFields.EGO_TYPE).toInt()
                val algorithm = f.getValue(Ms2WritableFields.EGO_ALGORITHM).toInt()

                Text(strings["ms2_ego_sec_sensor"], style = MaterialTheme.typography.titleMedium)
                // Trocar o tipo muda como a ECU interpreta a sonda: só grava depois de confirmar.
                SENSOR_TYPES.chunked(SENSOR_TYPES_PER_ROW).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (value, key) ->
                            FilterChip(
                                selected = type == value,
                                enabled = !readOnly,
                                onClick = { if (type != value) pendingType = value },
                                label = { Text(strings[key]) },
                            )
                        }
                    }
                }

                if (type > 0) {
                    Text(strings["ms2_ego_sec_algorithm"], style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ALGORITHMS.forEach { (value, key) ->
                            FilterChip(
                                selected = algorithm == value,
                                enabled = !readOnly,
                                onClick = {
                                    if (algorithm != value) save(mapOf(Ms2WritableFields.EGO_ALGORITHM to value.toDouble()))
                                },
                                label = { Text(strings[key]) },
                            )
                        }
                    }
                    if (algorithm == ALG_INVALID) {
                        Text(strings["ms2_ego_alg_invalid"], color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }

                val visible = ms2EgoVisibleFields(type, algorithm)
                val parsed = ms2ParseFields(visible, texts)
                NUMERIC_FIELDS.filter { it.first in visible }.forEach { (n, key) ->
                    Ms2NumberField(n, key, texts[n] ?: "") { v -> texts = texts + (n to v) }
                }

                val errors = ms2RangeErrors(NUMERIC_FIELDS, parsed) +
                    listOfNotNull(if (ms2EgoMapWindowInvalid(parsed)) strings["ms2_ego_err_map_window"] else null)
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                val changes = ms2ChangedFields(f, parsed)
                ReportUnsavedChanges(changes.isNotEmpty(), changes.size)
                Button(
                    enabled = !readOnly && errors.isEmpty() && changes.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { save(changes) },
                ) { Text(strings["btn_save"]) }
                OutlinedButton(onClick = { reloadKey++ }) { Text(strings["ms2_wue_reload"]) }
            }
            else -> OutlinedButton(onClick = { reloadKey++ }) { Text(strings["ms2_wue_reload"]) }
        }
        message?.let { Text(it) }
        OutlinedButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Text(strings["ms2_wue_back"]) }
    }
}
