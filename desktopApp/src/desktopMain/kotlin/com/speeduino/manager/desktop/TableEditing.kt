package com.speeduino.manager.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Edição local das tabelas: histórico do que ainda não foi gravado e ajuste rápido de valores.
// Espelha `TableEditHistory`, `QuickAdjustRow` e `ScaledNumbers` do app Android.

/** Edições locais ainda não gravadas de uma tabela. Desfazer aqui nunca escreve na ECU. */
internal class TableEditHistory<T : Any> {
    private var past by mutableStateOf<List<T>>(emptyList())

    val canUndo: Boolean get() = past.isNotEmpty()

    /** Registra que [before] virou [after] por uma edição do usuário. */
    fun record(before: T, after: T) {
        if (before == after) return
        past = past + before
    }

    /** Estado anterior à última edição, ou null se não há o que desfazer. */
    fun undo(): T? {
        val previous = past.lastOrNull() ?: return null
        past = past.dropLast(1)
        return previous
    }

    fun clear() {
        past = emptyList()
    }
}

/**
 * Conversões entre o valor cru do modelo (ex.: décimos de grau no MS2) e o mostrado/digitado.
 * Com escala >= 1.0 o comportamento é o de inteiros.
 */
internal object ScaledNumbers {
    /** Cru -> texto. Escala < 1.0 mostra 1 casa decimal (ponto, independente de locale). */
    fun format(raw: Int, scale: Double): String {
        if (scale >= 1.0) return raw.toString()
        val tenths = (raw * scale * 10).roundToLong()
        val sign = if (tenths < 0) "-" else ""
        val magnitude = abs(tenths)
        return "$sign${magnitude / 10}.${magnitude % 10}"
    }

    /** Texto (vírgula ou ponto) -> cru. Escala >= 1.0 exige inteiro. */
    fun parse(text: String, scale: Double): Int? {
        val trimmed = text.trim()
        if (scale >= 1.0) return trimmed.toIntOrNull()
        val value = trimmed.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        return (value / scale).roundToInt()
    }

    /** Valor do usuário -> cru (para limites e passos). */
    fun toRaw(userValue: Double, scale: Double): Int = (userValue / scale).roundToInt()
}

/** Botão de ajuste rápido: transforma o valor cru atual do campo em outro valor cru. */
internal data class QuickAdjustStep(val label: String, val testTag: String, val transform: (Int) -> Int)

/** Passos fixos (em unidades cruas) mais, opcionalmente, ±5 %. */
internal fun buildQuickAdjustSteps(
    rawDeltas: List<Int>,
    formatValue: (Int) -> String,
    includePercent: Boolean,
): List<QuickAdjustStep> {
    val steps = rawDeltas.map { delta ->
        val sign = if (delta < 0) "-" else "+"
        QuickAdjustStep(sign + formatValue(abs(delta)), "quick_adjust_delta_$delta") { it + delta }
    }.toMutableList()
    if (includePercent) {
        steps += QuickAdjustStep("-5%", "quick_adjust_percent_minus") { percentStep(it, 0.95) }
        steps += QuickAdjustStep("+5%", "quick_adjust_percent_plus") { percentStep(it, 1.05) }
    }
    return steps
}

/** Aplica o fator e garante movimento de ao menos 1 unidade (valores pequenos arredondariam para si mesmos). */
internal fun percentStep(value: Int, factor: Double): Int {
    val scaled = (value * factor).roundToInt()
    return when {
        scaled != value -> scaled
        factor > 1.0 -> value + 1
        else -> value - 1
    }
}

/** Texto do campo após um passo, limitado ao intervalo; `null` se o texto atual não for válido. */
internal fun applyQuickAdjust(
    text: String,
    step: QuickAdjustStep,
    parseValue: (String) -> Int?,
    formatValue: (Int) -> String,
    clampRange: IntRange,
): String? {
    val current = parseValue(text) ?: return null
    return formatValue(step.transform(current).coerceIn(clampRange))
}

/** Linha de botões de ajuste rápido (-5, -1, +1, +5, ±5 %) para um campo de texto numérico. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickAdjustRow(
    steps: List<QuickAdjustStep>,
    text: String,
    onTextChange: (String) -> Unit,
    parseValue: (String) -> Int?,
    formatValue: (Int) -> String,
    clampRange: IntRange,
) {
    if (steps.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        steps.forEach { step ->
            OutlinedButton(
                onClick = { applyQuickAdjust(text, step, parseValue, formatValue, clampRange)?.let(onTextChange) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.testTag(step.testTag),
            ) { Text(step.label) }
        }
    }
}

/**
 * Atalho de desfazer (Ctrl+Z / Cmd+Z) da janela. A tela visível registra o que fazer; o evento só
 * chega aqui se nenhum componente focado (um campo de texto, por exemplo) o tiver consumido.
 */
internal class UndoShortcut {
    private var handler: (() -> Boolean)? = null

    fun register(onUndo: () -> Boolean): () -> Unit {
        handler = onUndo
        return { if (handler === onUndo) handler = null }
    }

    /** true se o pedido de desfazer foi atendido. */
    fun trigger(): Boolean = handler?.invoke() ?: false

    fun onKeyEvent(event: KeyEvent): Boolean {
        val isUndo = event.type == KeyEventType.KeyDown && event.key == Key.Z &&
            (event.isCtrlPressed || event.isMetaPressed) && !event.isShiftPressed
        return isUndo && trigger()
    }
}

internal val LocalUndoShortcut = compositionLocalOf { UndoShortcut() }

/** Liga [onUndo] ao atalho enquanto a tela está na composição. */
@Composable
internal fun UndoShortcutEffect(onUndo: () -> Boolean) {
    val shortcut = LocalUndoShortcut.current
    val latest by rememberUpdatedState(onUndo)
    DisposableEffect(shortcut) {
        val unregister = shortcut.register { latest() }
        onDispose { unregister() }
    }
}
