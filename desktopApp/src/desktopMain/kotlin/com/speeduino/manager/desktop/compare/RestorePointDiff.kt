package com.speeduino.manager.desktop.compare

import io.ecucore.definition.FieldValue
import io.ecucore.definition.IniDefinition
import io.ecucore.definition.PageFieldCodec
import kotlin.math.abs

private const val ROUND_FACTOR = 1000.0

/** Constante escalar (ou rótulo/enum) que difere entre o ponto de restauração e a ECU. */
data class ScalarChange(
    val page: Int,
    val name: String,
    val units: String?,
    val pointValue: String,
    val ecuValue: String,
)

/** Tabela cujo conteúdo difere; [pointValues] e [ecuValues] são row-major com [rows] x [columns]. */
data class TableChange(
    val page: Int,
    val name: String,
    val units: String?,
    val rows: Int,
    val columns: Int,
    val pointValues: List<Double>,
    val ecuValues: List<Double>,
) {
    val changedCells: Int
        get() = pointValues.indices.count { abs(pointValues[it] - ecuValues[it]) > EPSILON }
}

/** Página que difere nos bytes mas sem nenhuma constante nomeada alterada (ou sem definição .ini). */
data class RawPageChange(val page: Int, val changedBytes: Int, val totalBytes: Int)

data class RestorePointDiffResult(
    val scalars: List<ScalarChange>,
    val tables: List<TableChange>,
    val rawPages: List<RawPageChange>,
    /** Páginas com tamanhos diferentes entre ponto e ECU (firmware/INI distintos): não comparadas. */
    val sizeMismatchPages: List<Int>,
    /** Páginas só presentes em um dos lados. */
    val missingPages: List<Int>,
) {
    val isIdentical: Boolean
        get() = scalars.isEmpty() && tables.isEmpty() && rawPages.isEmpty()

    val totalChanges: Int
        get() = scalars.size + tables.size + rawPages.size
}

internal const val EPSILON = 1e-9

object RestorePointDiff {

    /**
     * Compara as páginas do ponto de restauração com as lidas da ECU. Com [definition] os campos
     * são decodificados e nomeados (valores escalados, tabelas em células); sem ela (ou se a
     * decodificação falhar) a comparação cai para bytes por página.
     */
    fun compare(
        definition: IniDefinition?,
        pointPages: Map<Int, ByteArray>,
        ecuPages: Map<Int, ByteArray>,
    ): RestorePointDiffResult {
        val common = pointPages.keys.intersect(ecuPages.keys).sorted()
        val missing = (pointPages.keys.union(ecuPages.keys) - common.toSet()).sorted()
        val sizeMismatch = common.filter { pointPages.getValue(it).size != ecuPages.getValue(it).size }
        val comparable = common - sizeMismatch.toSet()

        val scalars = mutableListOf<ScalarChange>()
        val tables = mutableListOf<TableChange>()
        val pagesWithNamedChange = mutableSetOf<Int>()

        if (definition != null && comparable.isNotEmpty()) {
            runCatching {
                val point = decode(definition, pointPages, comparable)
                val ecu = decode(definition, ecuPages, comparable)
                for ((key, pointField) in point) {
                    val ecuField = ecu[key] ?: continue
                    val def = pointField.definition
                    val pointValue = pointField.value
                    val ecuValue = ecuField.value
                    when {
                        pointValue is FieldValue.Numeric && ecuValue is FieldValue.Numeric ->
                            if (abs(pointValue.value - ecuValue.value) > EPSILON) {
                                scalars += ScalarChange(key.first, def.name, def.units, fmt(pointValue.value),
                                        fmt(ecuValue.value))
                                pagesWithNamedChange += key.first
                            }
                        pointValue is FieldValue.Label && ecuValue is FieldValue.Label ->
                            if (pointValue.value != ecuValue.value) {
                                scalars += ScalarChange(key.first, def.name, null, pointValue.value, ecuValue.value)
                                pagesWithNamedChange += key.first
                            }
                        pointValue is FieldValue.Table && ecuValue is FieldValue.Table &&
                            pointValue.values.size == ecuValue.values.size -> {
                            val change = TableChange(
                                page = key.first,
                                name = def.name,
                                units = def.units,
                                rows = pointValue.rows,
                                columns = pointValue.columns,
                                pointValues = pointValue.values,
                                ecuValues = ecuValue.values,
                            )
                            if (change.changedCells > 0) {
                                tables += change
                                pagesWithNamedChange += key.first
                            }
                        }
                    }
                }
            }
        }

        val raw = comparable.mapNotNull { page ->
            if (page in pagesWithNamedChange) return@mapNotNull null
            val a = pointPages.getValue(page)
            val b = ecuPages.getValue(page)
            val changed = a.indices.count { a[it] != b[it] }
            if (changed == 0) null else RawPageChange(page, changed, a.size)
        }

        return RestorePointDiffResult(
            scalars = scalars.sortedWith(compareBy({ it.page }, { it.name })),
            tables = tables.sortedWith(compareBy({ it.page }, { it.name })),
            rawPages = raw,
            sizeMismatchPages = sizeMismatch,
            missingPages = missing,
        )
    }

    private fun decode(definition: IniDefinition, pages: Map<Int, ByteArray>, only: List<Int>) =
        PageFieldCodec.decodeAllPages(definition, pages.filterKeys { it in only })
            .flatMap { (page, fields) -> fields.map { (page to it.definition.name) to it } }
            .toMap()

    internal fun fmt(value: Double): String {
        val rounded = Math.round(value * ROUND_FACTOR) / ROUND_FACTOR
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    }
}
