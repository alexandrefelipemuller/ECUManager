package com.speeduino.manager.desktop

import kotlin.math.roundToInt

/**
 * Eixo de carga das tabelas: o bin cru vezes `loadScale` é a unidade mostrada ao usuário
 * (MS2 guarda décimos de kPa; as demais famílias têm escala 1).
 */
internal fun formatLoadBin(raw: Int, scale: Double): String {
    if (scale == 1.0) return raw.toString()
    return (raw * scale).toBigDecimal().setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

internal fun parseLoadBin(text: String, scale: Double): Int? {
    if (scale == 1.0) return text.trim().toIntOrNull()
    val value = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    return (value / scale).roundToInt()
}

/** Carga ao vivo (unidade do usuário) na unidade crua dos bins, para o cursor da tabela. */
internal fun liveLoadToRaw(load: Int, scale: Double): Int = (load / scale).roundToInt()
