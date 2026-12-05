package com.speeduino.manager.desktop.firmware

import io.ecucore.firmware.BoardDetection
import io.ecucore.firmware.FirmwareBoard
import io.ecucore.firmware.FirmwareFormatException
import io.ecucore.firmware.FirmwareImage
import io.ecucore.firmware.FirmwareImageValidator
import io.ecucore.firmware.FirmwareValidation
import io.ecucore.firmware.FirmwareVariant
import io.ecucore.firmware.FirmwareVariantSource
import io.ecucore.firmware.FirmwareVariants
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
    object SavingRestorePoint : FirmwareFlashStatus()
    data class Flashing(val progress: FlashProgress) : FirmwareFlashStatus()
    /** [flashed]: versão ou arquivo gravado; [reconnecting]: o app vai reconectar sozinho à ECU. */
    data class Success(val flashed: String, val reconnecting: Boolean) : FirmwareFlashStatus()
    /** [errorKey] é chave de Localization; [detail] é o texto técnico para o log. */
    data class Failed(val errorKey: String, val detail: String) : FirmwareFlashStatus()

    val isRunning: Boolean get() = this is Downloading || this is SavingRestorePoint || this is Flashing
}

internal data class FirmwareFlashUiState(
    val variant: FirmwareVariant = FirmwareVariants.SPEEDUINO,
    /** Releases da variante atual quando ela vem do GitHub (tag → release); vazio para a oficial. */
    val githubReleases: Map<String, GitHubFirmwareRelease> = emptyMap(),
    val versions: List<String> = emptyList(),
    val versionsLoading: Boolean = false,
    val versionsFailed: Boolean = false,
    val selectedVersion: String? = null,
    val localFile: File? = null,
    val ports: List<FirmwarePortEntry> = emptyList(),
    val selectedPort: String? = null,
    val board: FirmwareBoard = FirmwareBoard.ATMEGA2560,
    /** Salvar ponto de restauração antes de gravar (só faz sentido com a ECU conectada). */
    val saveRestorePoint: Boolean = true,
    val reconnectAfter: Boolean = true,
    val status: FirmwareFlashStatus = FirmwareFlashStatus.Idle,
    val log: List<String> = emptyList(),
    /** Notas por versão; ausente = ainda não buscada, null = falhou. */
    val releaseNotes: Map<String, FirmwareReleaseNotes?> = emptyMap(),
    val releaseNotesLoading: String? = null,
    val baseTunes: List<SpeeduinoBaseTune> = emptyList(),
    val baseTunesLoading: Boolean = false,
    val baseTunesFailed: Boolean = false,
    /** Nome do base tune sendo baixado/aplicado. */
    val baseTuneApplying: String? = null,
) {
    val selectedPortEntry: FirmwarePortEntry? get() = ports.firstOrNull { it.systemPortName == selectedPort }

    val selectedRelease: GitHubFirmwareRelease? get() = selectedVersion?.let { githubReleases[it] }

    /** A versão online escolhida tem binário para a placa? (sempre true para a Speeduino oficial). */
    val firmwareAvailableForBoard: Boolean
        get() = when (variant.source) {
            FirmwareVariantSource.SpeeduinoOfficial -> true
            is FirmwareVariantSource.GitHubReleases ->
                selectedRelease?.let { variant.firmwareAssetFor(board, it.assets.keys.toList()) } != null
        }

    /** Rótulo usado no log, no ponto de restauração e no resultado. */
    val flashLabel: String
        get() = localFile?.name ?: listOfNotNull(variant.displayName, selectedVersion).joinToString(" ")

    /** Fase 2 só grava AVR; DFU/Teensy chegam nas fases 4/5. */
    val boardSupported: Boolean get() = board.method == FlashMethod.STK500V2_SERIAL

    val canFlash: Boolean
        get() = !status.isRunning && boardSupported && selectedPort != null &&
            (localFile != null || (selectedVersion != null && firmwareAvailableForBoard)) &&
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
    private val createRestorePoint: suspend (name: String) -> Boolean,
    /** Baixa o INI oficial da versão para o cache e devolve a assinatura declarada nele. */
    private val downloadFirmwareIni: (cacheName: String, url: String) -> String,
    private val reconnectSerial: (port: String) -> Unit,
    /** Importa um .msq sobre a configuração da ECU conectada (confere a assinatura). */
    private val importMsq: (File) -> Unit,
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

    fun selectVariant(variant: FirmwareVariant) {
        if (variant == _state.value.variant || _state.value.status.isRunning) return
        _state.update {
            it.copy(variant = variant, versions = emptyList(), githubReleases = emptyMap(), selectedVersion = null, localFile = null)
        }
        loadVersions()
    }

    fun loadVersions() {
        val variant = _state.value.variant
        _state.update { it.copy(versionsLoading = true, versionsFailed = false) }
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when (val source = variant.source) {
                        FirmwareVariantSource.SpeeduinoOfficial ->
                            SpeeduinoFirmwareCatalog.parseVersions(String(httpGet(SpeeduinoFirmwareCatalog.VERSIONS_URL))) to emptyList()
                        is FirmwareVariantSource.GitHubReleases -> {
                            val releases = SpeeduinoOnlineInfoParser.parseGitHubReleases(String(httpGet(source.releasesApiUrl), Charsets.UTF_8))
                            releases.map { it.tag } to releases
                        }
                    }
                }
            }
            _state.update { s ->
                // O usuário pode ter trocado de variante enquanto a lista carregava.
                if (s.variant != variant) return@update s
                val (versions, releases) = result.getOrNull() ?: (s.versions to s.githubReleases.values.toList())
                s.copy(
                    versionsLoading = false,
                    versionsFailed = result.isFailure,
                    versions = versions,
                    githubReleases = releases.associateBy { it.tag },
                    // Notas das releases do GitHub já vêm na própria lista.
                    releaseNotes = s.releaseNotes + releases.associate { "${variant.id}:${it.tag}" to it.notes },
                    selectedVersion = s.selectedVersion ?: versions.firstOrNull(),
                )
            }
        }
    }

    /** Chave das notas em [FirmwareFlashUiState.releaseNotes]: a mesma tag pode existir em variantes diferentes. */
    fun notesKey(version: String): String = "${_state.value.variant.id}:$version"

    fun loadReleaseNotes(version: String) {
        val current = _state.value
        if (current.variant.source != FirmwareVariantSource.SpeeduinoOfficial) return
        val key = notesKey(version)
        if (key in current.releaseNotes || current.releaseNotesLoading == key) return
        _state.update { it.copy(releaseNotesLoading = key) }
        scope.launch {
            val notes = runCatching {
                withContext(Dispatchers.IO) {
                    SpeeduinoOnlineInfoParser.parseReleaseNotes(String(httpGet(SpeeduinoFirmwareCatalog.releaseNotesUrl(version))))
                }
            }.getOrNull()
            _state.update {
                it.copy(
                    releaseNotes = it.releaseNotes + (key to notes),
                    releaseNotesLoading = it.releaseNotesLoading.takeIf { v -> v != key },
                )
            }
        }
    }

    fun loadBaseTunes(force: Boolean = false) {
        val current = _state.value
        if (current.baseTunesLoading || (current.baseTunes.isNotEmpty() && !force)) return
        _state.update { it.copy(baseTunesLoading = true, baseTunesFailed = false) }
        scope.launch {
            val tunes = runCatching {
                withContext(Dispatchers.IO) {
                    SpeeduinoOnlineInfoParser.parseBaseTunes(String(httpGet(SpeeduinoFirmwareCatalog.BASE_TUNE_INDEX_URL), Charsets.UTF_8))
                }
            }
            _state.update {
                it.copy(baseTunesLoading = false, baseTunesFailed = tunes.isFailure, baseTunes = tunes.getOrDefault(it.baseTunes))
            }
        }
    }

    /**
     * Baixa o .msq do base tune (branch da versão da ECU, senão `main`) e importa pela rotina
     * normal de .msq — que recusa se a assinatura não bater com a ECU conectada.
     */
    fun applyBaseTune(tune: SpeeduinoBaseTune, ecuSignature: String?) {
        if (_state.value.baseTuneApplying != null) return
        _state.update { it.copy(baseTuneApplying = tune.displayName) }
        scope.launch {
            try {
                val version = SpeeduinoOnlineInfoParser.versionFromSignature(ecuSignature) ?: _state.value.selectedVersion
                val file = withContext(Dispatchers.IO) {
                    val urls = SpeeduinoFirmwareCatalog.baseTuneUrls(version, tune.make, tune.filename)
                    var lastError: Exception? = null
                    for (url in urls) {
                        try {
                            log("Baixando base tune $url")
                            val bytes = httpGet(url)
                            return@withContext cacheDir.resolve("tunes").apply { mkdirs() }
                                .resolve(tune.filename.replace(Regex("[^A-Za-z0-9._ -]"), "_"))
                                .apply { writeBytes(bytes) }
                        } catch (e: java.io.IOException) {
                            lastError = e
                        }
                    }
                    throw lastError ?: java.io.IOException("Base tune indisponível")
                }
                importMsq(file)
                log("Base tune ${tune.displayName} enviado para importação")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Erro ao baixar base tune: ${e.message}")
            } finally {
                _state.update { it.copy(baseTuneApplying = null) }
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

    fun setSaveRestorePoint(value: Boolean) = _state.update { it.copy(saveRestorePoint = value) }

    fun setReconnectAfter(value: Boolean) = _state.update { it.copy(reconnectAfter = value) }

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
                val image = withContext(Dispatchers.IO) { loadImage(snapshot) }
                // O INI vem antes da gravação: depois dela a ECU pode estar sem rede/sem firmware
                // e o app precisa do INI certo já na primeira reconexão.
                val version = snapshot.selectedVersion
                if (snapshot.localFile == null && version != null) {
                    val iniUrl = when (snapshot.variant.source) {
                        FirmwareVariantSource.SpeeduinoOfficial -> SpeeduinoFirmwareCatalog.iniUrl(version)
                        is FirmwareVariantSource.GitHubReleases -> snapshot.selectedRelease?.let { r ->
                            snapshot.variant.iniAssetFor(r.assets.keys.toList())?.let { r.assets[it] }
                        }
                    }
                    if (iniUrl == null) {
                        log("Aviso: a release não tem .ini; o catálogo será usado")
                    } else {
                        withContext(Dispatchers.IO) {
                            runCatching { downloadFirmwareIni(cacheName(snapshot.variant, version), iniUrl) }
                                .onSuccess { log("INI de ${snapshot.flashLabel} baixado (assinatura \"$it\")") }
                                .onFailure { log("Aviso: INI não baixado (${it.message}); o catálogo será usado") }
                        }
                    }
                }
                when (val v = FirmwareImageValidator.validate(image, snapshot.board)) {
                    is FirmwareValidation.Invalid -> {
                        fail("firmware_error_incompatible", "Imagem incompatível com ${snapshot.board.displayName}: ${v.problem}")
                        return@launch
                    }
                    FirmwareValidation.Ok -> log("Imagem: ${image.size} bytes a partir de 0x${image.baseAddress.toString(16)}")
                }
                if (isEcuConnected()) {
                    if (snapshot.saveRestorePoint) {
                        _state.update { it.copy(status = FirmwareFlashStatus.SavingRestorePoint) }
                        val name = "Antes do firmware ${snapshot.flashLabel}"
                        if (!createRestorePoint(name)) {
                            fail("firmware_error_restore_point", "Não foi possível salvar o ponto de restauração")
                            return@launch
                        }
                        log("Ponto de restauração salvo: $name")
                    }
                    log("Desconectando a ECU para liberar a porta")
                    disconnectEcu()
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
                val flashed = snapshot.flashLabel
                _state.update { it.copy(status = FirmwareFlashStatus.Success(flashed, reconnecting = snapshot.reconnectAfter)) }
                if (snapshot.reconnectAfter) {
                    // O firmware novo leva ~1-2 s para subir após sair do bootloader.
                    kotlinx.coroutines.delay(RECONNECT_DELAY_MS)
                    log("Reconectando em $portName")
                    reconnectSerial(portName)
                }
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
        val file = snapshot.localFile ?: downloadFirmware(snapshot, requireNotNull(snapshot.selectedVersion))
        log("Arquivo: ${file.absolutePath}")
        return when (file.extension.lowercase()) {
            "bin" -> FirmwareImage.fromBin(file.readBytes(), snapshot.board.flashStart)
            else -> IntelHexParser.parse(file.readText(Charsets.US_ASCII))
        }
    }

    private fun downloadFirmware(snapshot: FirmwareFlashUiState, version: String): File {
        val variant = snapshot.variant
        val url = when (variant.source) {
            FirmwareVariantSource.SpeeduinoOfficial -> SpeeduinoFirmwareCatalog.firmwareUrl(version, snapshot.board)
            is FirmwareVariantSource.GitHubReleases -> {
                val release = snapshot.selectedRelease ?: throw java.io.IOException("Release $version não encontrada")
                val asset = variant.firmwareAssetFor(snapshot.board, release.assets.keys.toList())
                    ?: throw java.io.IOException("A release $version não tem firmware para ${snapshot.board.displayName}")
                release.assets.getValue(asset)
            }
        }
        // Prefixo da variante+versão: assets de forks costumam ter nomes genéricos (firmware.hex).
        val fileName = cacheName(variant, version) + "-" + url.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = cacheDir.apply { mkdirs() }.resolve(fileName)
        val cacheable = SpeeduinoFirmwareCatalog.isCacheable(version) && !(snapshot.selectedRelease?.prerelease ?: false)
        if (target.exists() && target.length() > 0 && cacheable) {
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

    private fun cacheName(variant: FirmwareVariant, version: String): String =
        "${variant.id}-$version".replace(Regex("[^A-Za-z0-9._-]"), "_")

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

    private companion object {
        const val RECONNECT_DELAY_MS = 2_000L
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
