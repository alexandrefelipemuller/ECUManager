package com.speeduino.manager.desktop.firmware

import io.ecucore.firmware.BoardDetection
import io.ecucore.firmware.FirmwareBoard
import io.ecucore.firmware.FirmwareFormatException
import io.ecucore.firmware.FirmwareImage
import io.ecucore.firmware.FirmwareImageValidator
import io.ecucore.firmware.FirmwareValidation
import io.ecucore.firmware.FlashException
import io.ecucore.firmware.FlashMethod
import io.ecucore.firmware.FlashProgress
import io.ecucore.firmware.IntelHexParser
import io.ecucore.firmware.SpeeduinoFirmwareCatalog
import io.ecucore.firmware.Stk500v2Programmer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

internal sealed class FirmwareFlashStatus {
    object Idle : FirmwareFlashStatus()
    object Downloading : FirmwareFlashStatus()
    data class Flashing(val progress: FlashProgress) : FirmwareFlashStatus()
    object Success : FirmwareFlashStatus()
    /** [errorKey] é chave de Localization; [detail] é o texto técnico para o log. */
    data class Failed(val errorKey: String, val detail: String) : FirmwareFlashStatus()

    val isRunning: Boolean get() = this is Downloading || this is Flashing
}

internal data class FirmwareFlashUiState(
    val versions: List<String> = emptyList(),
    val versionsLoading: Boolean = false,
    val versionsFailed: Boolean = false,
    val selectedVersion: String? = null,
    val localFile: File? = null,
    val ports: List<FirmwarePortEntry> = emptyList(),
    val selectedPort: String? = null,
    val board: FirmwareBoard = FirmwareBoard.ATMEGA2560,
    val status: FirmwareFlashStatus = FirmwareFlashStatus.Idle,
    val log: List<String> = emptyList(),
) {
    val selectedPortEntry: FirmwarePortEntry? get() = ports.firstOrNull { it.systemPortName == selectedPort }

    /** Fase 2 só grava AVR; DFU/Teensy chegam nas fases 4/5. */
    val boardSupported: Boolean get() = board.method == FlashMethod.STK500V2_SERIAL

    val canFlash: Boolean
        get() = !status.isRunning && boardSupported && selectedPort != null &&
            (localFile != null || selectedVersion != null) &&
            selectedPortEntry?.detection !is BoardDetection.Unsupported
}

/**
 * Fluxo de gravação de firmware: lista de versões oficiais, download com cache, seleção de
 * porta/placa e gravação via [Stk500v2Programmer]. Vive no controller principal para a gravação
 * continuar se o usuário trocar de tela.
 */
internal class FirmwareFlashController(
    private val scope: CoroutineScope,
    private val cacheDir: File,
    private val isEcuConnected: () -> Boolean,
    private val disconnectEcu: () -> Unit,
) {
    private val _state = MutableStateFlow(FirmwareFlashUiState())
    val state: StateFlow<FirmwareFlashUiState> = _state.asStateFlow()

    private var flashJob: Job? = null
    @Volatile private var cancelRequested = false

    fun loadVersionsIfNeeded() {
        val current = _state.value
        if (current.versions.isEmpty() && !current.versionsLoading) loadVersions()
        refreshPorts()
    }

    fun loadVersions() {
        _state.update { it.copy(versionsLoading = true, versionsFailed = false) }
        scope.launch {
            val versions = runCatching {
                withContext(Dispatchers.IO) {
                    SpeeduinoFirmwareCatalog.parseVersions(String(httpGet(SpeeduinoFirmwareCatalog.VERSIONS_URL)))
                }
            }
            _state.update {
                it.copy(
                    versionsLoading = false,
                    versionsFailed = versions.isFailure,
                    versions = versions.getOrDefault(it.versions),
                    selectedVersion = it.selectedVersion ?: versions.getOrNull()?.firstOrNull(),
                )
            }
        }
    }

    fun refreshPorts() {
        val ports = runCatching { FirmwarePorts.list() }.getOrDefault(emptyList())
        _state.update { s ->
            val keep = s.selectedPort?.takeIf { sel -> ports.any { it.systemPortName == sel } }
            val selected = keep ?: ports.firstOrNull { it.detection is BoardDetection.Detected }?.systemPortName
                ?: ports.firstOrNull()?.systemPortName
            s.copy(ports = ports).withPort(selected)
        }
    }

    fun selectVersion(version: String) = _state.update { it.copy(selectedVersion = version, localFile = null) }

    fun selectLocalFile(file: File?) = _state.update { it.copy(localFile = file) }

    fun selectPort(systemPortName: String) = _state.update { it.withPort(systemPortName) }

    fun selectBoard(board: FirmwareBoard) = _state.update { it.copy(board = board) }

    fun cancel() {
        cancelRequested = true
    }

    fun flash() {
        val snapshot = _state.value
        if (!snapshot.canFlash) return
        val portName = snapshot.selectedPort ?: return
        cancelRequested = false
        _state.update { it.copy(status = FirmwareFlashStatus.Downloading, log = emptyList()) }

        flashJob = scope.launch {
            try {
                if (isEcuConnected()) {
                    log("Desconectando a ECU para liberar a porta")
                    disconnectEcu()
                }
                val image = withContext(Dispatchers.IO) { loadImage(snapshot) }
                when (val v = FirmwareImageValidator.validate(image, snapshot.board)) {
                    is FirmwareValidation.Invalid -> {
                        fail("firmware_error_incompatible", "Imagem incompatível com ${snapshot.board.displayName}: ${v.problem}")
                        return@launch
                    }
                    FirmwareValidation.Ok -> log("Imagem: ${image.size} bytes a partir de 0x${image.baseAddress.toString(16)}")
                }
                _state.update { it.copy(status = FirmwareFlashStatus.Flashing(FlashProgress(io.ecucore.firmware.FlashPhase.CONNECTING, 0, 0))) }
                withContext(Dispatchers.IO) {
                    JSerialCommFirmwarePort.open(portName).use { port ->
                        Stk500v2Programmer(port, log = ::log).flash(
                            image,
                            isCancelled = { cancelRequested },
                            onProgress = { p -> _state.update { it.copy(status = FirmwareFlashStatus.Flashing(p)) } },
                        )
                    }
                }
                log("Gravação concluída")
                _state.update { it.copy(status = FirmwareFlashStatus.Success) }
            } catch (e: FlashException) {
                fail(errorKeyFor(e.kind), e.message.orEmpty())
            } catch (e: FirmwareFormatException) {
                fail("firmware_error_invalid_file", e.message.orEmpty())
            } catch (e: java.io.IOException) {
                fail("firmware_error_io", e.message ?: e.javaClass.simpleName)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                fail("firmware_error_io", e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun loadImage(snapshot: FirmwareFlashUiState): FirmwareImage {
        val file = snapshot.localFile ?: downloadFirmware(requireNotNull(snapshot.selectedVersion), snapshot.board)
        log("Arquivo: ${file.absolutePath}")
        return when (file.extension.lowercase()) {
            "bin" -> FirmwareImage.fromBin(file.readBytes(), snapshot.board.flashStart)
            else -> IntelHexParser.parse(file.readText(Charsets.US_ASCII))
        }
    }

    private fun downloadFirmware(version: String, board: FirmwareBoard): File {
        val url = SpeeduinoFirmwareCatalog.firmwareUrl(version, board)
        val target = cacheDir.apply { mkdirs() }.resolve(url.substringAfterLast('/'))
        if (target.exists() && target.length() > 0 && SpeeduinoFirmwareCatalog.isCacheable(version)) {
            log("Usando cópia em cache de $version")
            return target
        }
        log("Baixando $url")
        val bytes = httpGet(url)
        val tmp = File(target.parentFile, target.name + ".part")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
        return target
    }

    private fun httpGet(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode !in 200..299) {
                throw java.io.IOException("HTTP ${connection.responseCode} em $url")
            }
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun log(line: String) = _state.update { it.copy(log = it.log + line) }

    private fun fail(key: String, detail: String) {
        log("Erro: $detail")
        _state.update { it.copy(status = FirmwareFlashStatus.Failed(key, detail)) }
    }

    private fun FirmwareFlashUiState.withPort(systemPortName: String?): FirmwareFlashUiState {
        val entry = ports.firstOrNull { it.systemPortName == systemPortName }
        val board = when (val d = entry?.detection) {
            is BoardDetection.Detected -> d.board
            is BoardDetection.Assumed -> d.assumed
            is BoardDetection.Unsupported -> d.board
            null -> board
        }
        return copy(selectedPort = systemPortName, board = board)
    }

    private fun errorKeyFor(kind: FlashException.Kind): String = when (kind) {
        FlashException.Kind.NO_SYNC -> "firmware_error_no_sync"
        FlashException.Kind.WRONG_SIGNATURE -> "firmware_error_signature"
        FlashException.Kind.VERIFY_FAILED -> "firmware_error_verify"
        FlashException.Kind.CANCELLED -> "firmware_error_cancelled"
        FlashException.Kind.COMMAND_FAILED,
        FlashException.Kind.TIMEOUT -> "firmware_error_comm"
    }
}
