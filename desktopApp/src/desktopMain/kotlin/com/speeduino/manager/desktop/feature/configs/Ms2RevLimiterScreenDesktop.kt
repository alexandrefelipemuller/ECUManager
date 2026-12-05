package com.speeduino.manager.desktop.feature.configs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.speeduino.manager.desktop.LocalStrings
import com.speeduino.manager.desktop.ReportUnsavedChanges
import io.ecucore.model.Ms2WritableFields
import kotlinx.coroutines.launch
import java.util.Locale

private const val RETARD_OFF = 0
private const val RETARD_PROGRESSIVE = 1
private const val RETARD_FIXED = 2

private val NUMERIC_FIELDS = listOf(
    Ms2WritableFields.REV_LIM to "ms2_rev_f_limit",
    Ms2WritableFields.REV_LIM_HYST to "ms2_rev_f_hyst",
    Ms2WritableFields.REV_LIM_MAX_RETARD to "ms2_rev_f_max_retard",
    Ms2WritableFields.REV_LIM_FIXED_ANGLE to "ms2_rev_f_fixed_angle",
    Ms2WritableFields.REV_LIM_TPS_BYPASS to "ms2_rev_f_tps_bypass",
    Ms2WritableFields.OVERBOOST_KPA to "ms2_rev_f_overboost_kpa",
    Ms2WritableFields.OVERBOOST_HYST to "ms2_rev_f_overboost_hyst",
)

private val RETARD_MODES = listOf("ms2_rev_retard_off", "ms2_rev_retard_progressive", "ms2_rev_retard_fixed")

/** OverBoostOption: 0=nenhum, 1=corta combustível, 2=corta ignição, 3=ambos. */
private val OVERBOOST_MODES = listOf(
    "ms2_rev_overboost_off",
    "ms2_rev_overboost_fuel",
    "ms2_rev_overboost_spark",
    "ms2_rev_overboost_both",
)

private val SWITCH_FIELDS = listOf(
    Ms2WritableFields.REV_LIM_SPARK_CUT to "ms2_rev_f_spark_cut",
    Ms2WritableFields.REV_LIM_FUEL_CUT to "ms2_rev_f_fuel_cut",
    Ms2WritableFields.REV_LIM_FUEL_PROGRESSIVE to "ms2_rev_f_fuel_progressive",
)

/** RevLimCLTbased no .ini: 0="Normal", 1="CLT based" - chips com os mesmos nomes do TunerStudio. */
private val CLT_MODES = listOf("ms2_rev_clt_mode_normal", "ms2_rev_clt_mode_clt")

internal val MS2_REV_LIMITER_FIELDS = NUMERIC_FIELDS.map { it.first } + SWITCH_FIELDS.map { it.first } +
    Ms2WritableFields.REV_LIM_RETARD + Ms2WritableFields.OVERBOOST_OPTION + Ms2WritableFields.REV_LIM_CLT_BASED

/** Campos numéricos mostrados conforme o modo de retardo, o limite por temperatura e o overboost. */
internal fun ms2RevVisibleFields(retard: Int, cltBased: Boolean, overboost: Int): List<String> =
    NUMERIC_FIELDS.map { it.first }.filter { n ->
        when (n) {
            Ms2WritableFields.OVERBOOST_KPA, Ms2WritableFields.OVERBOOST_HYST -> overboost > 0
            Ms2WritableFields.REV_LIM_MAX_RETARD -> retard == RETARD_PROGRESSIVE
            Ms2WritableFields.REV_LIM_FIXED_ANGLE -> retard == RETARD_FIXED
            Ms2WritableFields.REV_LIM_TPS_BYPASS -> cltBased
            else -> true
        }
    }

internal enum class Ms2RevLimiterIssue { HYSTERESIS_NOT_BELOW_LIMIT, OVERBOOST_HYSTERESIS_ABOVE_MAX }

/** Regras entre campos; a faixa de cada um é validada por [ms2FieldInRange]. */
internal fun ms2RevLimiterIssues(parsed: Map<String, Double?>): Set<Ms2RevLimiterIssue> = buildSet {
    val limit = parsed[Ms2WritableFields.REV_LIM]
    val hyst = parsed[Ms2WritableFields.REV_LIM_HYST]
    if (limit != null && hyst != null && hyst >= limit) add(Ms2RevLimiterIssue.HYSTERESIS_NOT_BELOW_LIMIT)
    val obKpa = parsed[Ms2WritableFields.OVERBOOST_KPA]
    val obHyst = parsed[Ms2WritableFields.OVERBOOST_HYST]
    if (obKpa != null && obHyst != null && obHyst > obKpa) add(Ms2RevLimiterIssue.OVERBOOST_HYSTERESIS_ABOVE_MAX)
}

/**
 * Limitador de giros da MS2: corte de ignição/combustível, retardo e proteção de overboost. Os campos são os
 * mesmos do .ini (`RevLimNormal2`, `RevLimOption_*`...), validados pela whitelist [Ms2WritableFields].
 * É diferente de [RevLimiterScreenDesktop], que é o limitador duro/suave do Speeduino.
 */
@Composable
internal fun Ms2RevLimiterScreen(
    isConnected: Boolean,
    readOnly: Boolean,
    backend: Ms2CurveBackend,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val strings = LocalStrings.current
    var fields by remember { mutableStateOf<Map<String, Double>?>(null) }
    var texts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var edits by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val loadError = strings["ms2_rev_load_error"]
    val savedMsg = strings["ms2_rev_saved"]
    val saveError = strings["ms2_rev_save_error"]

    LaunchedEffect(isConnected, reloadKey) {
        if (!isConnected) return@LaunchedEffect
        loading = true
        backend.readFields(MS2_REV_LIMITER_FIELDS)
            .onSuccess { f ->
                fields = f
                edits = emptyMap()
                texts = ms2FieldTexts(NUMERIC_FIELDS.map { it.first }, f)
            }
            .onFailure { message = loadError + " " + (it.message ?: "") }
        loading = false
    }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings["ms2_rev_title"], style = MaterialTheme.typography.headlineSmall)
        Text(strings["ms2_rev_desc"], style = MaterialTheme.typography.bodyMedium)
        if (readOnly) Text(strings["label.readOnlySafeModeActive"], color = MaterialTheme.colorScheme.error)
        val f = fields
        when {
            !isConnected -> Text(strings["ms2_idle_connect_first"])
            loading -> CircularProgressIndicator()
            f != null -> {
                // Valor efetivo = edição pendente ou o que veio da ECU.
                fun value(n: String): Double = edits[n] ?: f[n] ?: 0.0
                val retard = value(Ms2WritableFields.REV_LIM_RETARD).toInt()
                val fuelCut = value(Ms2WritableFields.REV_LIM_FUEL_CUT) == 1.0
                val sparkCut = value(Ms2WritableFields.REV_LIM_SPARK_CUT) == 1.0
                val cltBased = value(Ms2WritableFields.REV_LIM_CLT_BASED) == 1.0
                val overboost = value(Ms2WritableFields.OVERBOOST_OPTION).toInt()

                Text(strings["ms2_rev_sec_retard"], style = MaterialTheme.typography.titleMedium)
                ChipRow(RETARD_MODES, retard) { edits = edits + (Ms2WritableFields.REV_LIM_RETARD to it.toDouble()) }
                // RevLimRtdAng ("Retard To") só vale no modo ângulo fixo; nos demais fica escondido como no
                // TunerStudio, mas mostramos o valor gravado para quem compara com o MSQ.
                if (retard != RETARD_FIXED) {
                    val stored = String.format(Locale.getDefault(), "%.1f", f[Ms2WritableFields.REV_LIM_FIXED_ANGLE] ?: 0.0)
                    Text(strings.format("ms2_rev_fixed_angle_inactive_note", stored), style = MaterialTheme.typography.bodySmall)
                }

                Text(strings["ms2_rev_f_clt_based"], style = MaterialTheme.typography.titleMedium)
                ChipRow(CLT_MODES, if (cltBased) 1 else 0) {
                    edits = edits + (Ms2WritableFields.REV_LIM_CLT_BASED to it.toDouble())
                }

                Text(strings["ms2_rev_sec_cut"], style = MaterialTheme.typography.titleMedium)
                SWITCH_FIELDS.forEach { (n, key) ->
                    if (n == Ms2WritableFields.REV_LIM_FUEL_PROGRESSIVE && !fuelCut) return@forEach
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(strings[key], Modifier.weight(1f))
                        Switch(checked = value(n) == 1.0, onCheckedChange = { edits = edits + (n to if (it) 1.0 else 0.0) })
                    }
                }
                if (sparkCut) {
                    Text(strings["ms2_rev_spark_cut_warning"], color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (cltBased) {
                    Text(strings["ms2_rev_clt_curve_note"], style = MaterialTheme.typography.bodySmall)
                }

                Text(strings["ms2_rev_sec_overboost"], style = MaterialTheme.typography.titleMedium)
                ChipRow(OVERBOOST_MODES, overboost) { edits = edits + (Ms2WritableFields.OVERBOOST_OPTION to it.toDouble()) }
                if (overboost == 0) {
                    Text(strings["ms2_rev_overboost_off_warning"], style = MaterialTheme.typography.bodySmall)
                }

                // Campos ocultos pela condição (ex.: retardo fixo no modo progressivo) não são tocados.
                val visible = ms2RevVisibleFields(retard, cltBased, overboost)
                val parsed = ms2ParseFields(visible, texts)
                NUMERIC_FIELDS.filter { it.first in visible }.forEach { (n, key) ->
                    Ms2NumberField(n, key, texts[n] ?: "") { v -> texts = texts + (n to v) }
                }

                val issueTexts = ms2RevLimiterIssues(parsed).map {
                    when (it) {
                        Ms2RevLimiterIssue.HYSTERESIS_NOT_BELOW_LIMIT -> strings["ms2_rev_err_hyst"]
                        Ms2RevLimiterIssue.OVERBOOST_HYSTERESIS_ABOVE_MAX -> strings["ms2_rev_err_overboost_hyst"]
                    }
                }
                val errors = ms2RangeErrors(NUMERIC_FIELDS, parsed) + issueTexts
                if (retard == RETARD_OFF && !sparkCut && !fuelCut) {
                    Text(strings["ms2_rev_no_method_warning"], color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                val changes = ms2ChangedFields(f, parsed, edits)
                ReportUnsavedChanges(changes.isNotEmpty(), changes.size)
                Button(
                    enabled = !readOnly && errors.isEmpty() && changes.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            val r = backend.writeFields(changes)
                            message = r.fold({ savedMsg }, { saveError + " " + (it.message ?: "") })
                            if (r.isSuccess) reloadKey++
                        }
                    },
                ) { Text(strings["btn_save"]) }
                OutlinedButton(onClick = { reloadKey++ }) { Text(strings["ms2_wue_reload"]) }
            }
            else -> OutlinedButton(onClick = { reloadKey++ }) { Text(strings["ms2_wue_reload"]) }
        }
        message?.let { Text(it) }
        OutlinedButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Text(strings["ms2_wue_back"]) }
    }
}

@Composable
private fun ChipRow(labelKeys: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val strings = LocalStrings.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labelKeys.forEachIndexed { i, key ->
            FilterChip(selected = selected == i, onClick = { onSelect(i) }, label = { Text(strings[key]) })
        }
    }
}
