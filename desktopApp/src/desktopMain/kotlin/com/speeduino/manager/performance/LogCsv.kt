package com.speeduino.manager.performance

/** Lê um CSV de log (separador `,` ou `;`) como lista de linhas cabeçalho -> valor. */
internal fun parseCsv(csvText: String): List<Map<String, String>> {
    val lines = csvText.lineSequence().filter { it.isNotBlank() }.toList()
    if (lines.size < 2) return emptyList()
    val separator = if (lines.first().count { it == ';' } > lines.first().count { it == ',' }) ';' else ','
    val headers = splitCsvLine(lines.first(), separator).map { it.trim() }
    return lines.drop(1).mapNotNull { line ->
        val values = splitCsvLine(line, separator)
        if (values.isEmpty()) return@mapNotNull null
        headers.mapIndexedNotNull { index, header ->
            values.getOrNull(index)?.trim()?.let { header to it }
        }.toMap()
    }
}

private fun splitCsvLine(line: String, separator: Char): List<String> {
    val out = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    line.forEach { ch ->
        when {
            ch == '"' -> inQuotes = !inQuotes
            ch == separator && !inQuotes -> {
                out += current.toString()
                current.clear()
            }
            else -> current.append(ch)
        }
    }
    out += current.toString()
    return out
}

