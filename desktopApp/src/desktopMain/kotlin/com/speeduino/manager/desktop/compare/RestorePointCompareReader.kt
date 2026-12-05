package com.speeduino.manager.desktop.compare

import io.ecucore.model.EcuFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val READ_ATTEMPTS = 3
private const val RETRY_DELAY_MS = 450L

/** Páginas que não entram na comparação (a página 0 da Speeduino é de status, não restaurada). */
internal fun restoreCompareSkips(family: EcuFamily): Set<Int> =
    if (family == EcuFamily.SPEEDUINO) setOf(0) else emptySet()

/**
 * Lê da ECU, com novas tentativas, cada página presente no ponto de restauração. Uma página que
 * falhe em todas as tentativas fica de fora do resultado (o diff a lista como não comparada).
 */
internal suspend fun readPagesForCompare(
    pointPages: Map<Int, ByteArray>,
    read: suspend (page: Int, size: Int) -> ByteArray,
): Map<Int, ByteArray> {
    val result = linkedMapOf<Int, ByteArray>()
    for ((page, bytes) in pointPages.entries.sortedBy { it.key }) {
        for (attempt in 1..READ_ATTEMPTS) {
            try {
                result[page] = read(page, bytes.size)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt < READ_ATTEMPTS) delay(RETRY_DELAY_MS * attempt)
            }
        }
    }
    return result
}
