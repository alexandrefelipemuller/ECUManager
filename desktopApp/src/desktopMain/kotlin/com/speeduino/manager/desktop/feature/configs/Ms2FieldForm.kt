package com.speeduino.manager.desktop.feature.configs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.speeduino.manager.desktop.LocalStrings
import com.speeduino.manager.desktop.ui.parseCurveNumber
import io.ecucore.model.Ms2WritableFields
import java.util.Locale
import kotlin.math.round

// Formulário de campos escalares da MS2 ([Ms2WritableFields]) comum às telas de EGO e de limitador.

private const val DECIMAL_BASE = 10.0

/** Texto de cada campo numérico com as casas decimais da especificação. */
internal fun ms2FieldTexts(names: List<String>, values: Map<String, Double>): Map<String, String> =
    names.associateWith { n ->
        String.format(Locale.getDefault(), "%.${Ms2WritableFields.byName(n)!!.decimals}f", values[n] ?: 0.0)
    }

internal fun ms2ParseFields(names: List<String>, texts: Map<String, String>): Map<String, Double?> =
    names.associateWith { parseCurveNumber(texts[it] ?: "") }

internal fun ms2FieldInRange(name: String, value: Double?): Boolean {
    val spec = Ms2WritableFields.byName(name)!!
    return value != null && value >= spec.min && value <= spec.max
}

/**
 * Só o que mudou em relação ao lido: primeiro as opções ([edits]: chips e chaves), depois os numéricos.
 * O numérico é comparado com o lido arredondado como a tela o mostra: "13" não é mudança de 12,5.
 */
internal fun ms2ChangedFields(
    read: Map<String, Double>,
    parsed: Map<String, Double?>,
    edits: Map<String, Double> = emptyMap(),
): Map<String, Double> = buildMap {
    edits.forEach { (n, v) -> if (v != read[n]) put(n, v) }
    parsed.forEach { (n, v) ->
        var p = 1.0
        repeat(Ms2WritableFields.byName(n)!!.decimals) { p *= DECIMAL_BASE }
        if (v != null && v != round((read[n] ?: 0.0) * p) / p) put(n, v)
    }
}

/** Grava um campo por vez; para no primeiro que falhar. */
internal suspend fun Ms2CurveBackend.writeFields(changes: Map<String, Double>): Result<Unit> = runCatching {
    changes.forEach { (n, v) -> writeField(n, v).getOrThrow() }
}

/** Mensagem de faixa ("Rótulo: min..max") de cada campo visível inválido. [labels]: campo para chave de string. */
@Composable
internal fun ms2RangeErrors(labels: List<Pair<String, String>>, parsed: Map<String, Double?>): List<String> {
    val strings = LocalStrings.current
    return labels.filter { (n, _) -> n in parsed && !ms2FieldInRange(n, parsed[n]) }.map { (n, key) ->
        val spec = Ms2WritableFields.byName(n)!!
        strings[key] + ": " + spec.min + ".." + spec.max
    }
}

@Composable
internal fun Ms2NumberField(name: String, labelKey: String, text: String, onValueChange: (String) -> Unit) {
    val spec = Ms2WritableFields.byName(name)!!
    val label = LocalStrings.current[labelKey] + if (spec.unit.isNotEmpty()) " (${spec.unit})" else ""
    OutlinedTextField(
        value = text,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        isError = !ms2FieldInRange(name, parseCurveNumber(text)),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}
