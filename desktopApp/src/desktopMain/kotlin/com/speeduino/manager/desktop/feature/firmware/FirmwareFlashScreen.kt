package com.speeduino.manager.desktop.feature.firmware

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.graphics.graphicsLayer
import com.speeduino.manager.desktop.firmware.SpeeduinoBaseTune
import com.speeduino.manager.desktop.firmware.SpeeduinoOnlineInfoParser
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.speeduino.manager.desktop.LocalStrings
import com.speeduino.manager.desktop.firmware.FirmwareFlashController
import com.speeduino.manager.desktop.firmware.FirmwareFlashStatus
import com.speeduino.manager.desktop.ui.DropdownField
import com.speeduino.manager.desktop.ui.chooseOpenFile
import io.ecucore.firmware.BoardDetection
import io.ecucore.firmware.FirmwareBoard
import io.ecucore.firmware.FirmwareVariantSource
import io.ecucore.firmware.FirmwareVariants
import io.ecucore.firmware.FlashPhase

/** Grava firmware oficial (ou um .hex local) na ECU pelo cabo USB. */
@Composable
internal fun FirmwareFlashScreenDesktop(
    controller: FirmwareFlashController,
    ecuConnected: Boolean,
    /** Assinatura informada pela ECU conectada (ex.: "speeduino 202501.4"). */
    ecuSignature: String?,
    /** Mensagem do importador de .msq (resultado do base tune). */
    configMessage: String?,
    onOpenRestorePoints: () -> Unit,
) {
    val strings = LocalStrings.current
    val state by controller.state.collectAsState()
    var confirming by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    var showBaseTunes by remember { mutableStateOf(false) }
    val ecuVersion = SpeeduinoOnlineInfoParser.versionFromSignature(ecuSignature)
    val running = state.status.isRunning

    LaunchedEffect(Unit) { controller.loadVersionsIfNeeded() }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(strings["firmware_title"], style = MaterialTheme.typography.headlineSmall)
        Text(strings["firmware_description"], style = MaterialTheme.typography.bodyMedium)
        Hint(
            if (ecuConnected && !ecuSignature.isNullOrBlank()) strings.format("firmware_current_ecu", ecuSignature)
            else strings["firmware_current_ecu_unknown"]
        )

        Section(strings["firmware_step_version"]) {
            val local = state.localFile
            if (local != null) {
                Text(strings.format("firmware_local_selected", local.name), style = MaterialTheme.typography.bodyMedium)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownField(
                        label = strings["firmware_variant"],
                        value = state.variant.displayName,
                        options = FirmwareVariants.all.map { it.displayName },
                        modifier = Modifier.weight(1f),
                    ) { name -> FirmwareVariants.all.firstOrNull { it.displayName == name }?.let(controller::selectVariant) }
                    DropdownField(
                        label = strings["firmware_version"],
                        value = state.selectedVersion ?: when {
                            state.versionsLoading -> strings["firmware_versions_loading"]
                            !state.versionsFailed && state.versions.isEmpty() -> strings["firmware_no_releases"]
                            else -> strings["label.none"]
                        },
                        options = state.versions,
                        modifier = Modifier.weight(1f),
                    ) { if (!running) controller.selectVersion(it) }
                }
                val source = state.variant.source
                if (source is FirmwareVariantSource.GitHubReleases) {
                    Hint(strings.format("firmware_variant_source", source.webUrl))
                    if (!state.versionsLoading && !state.versionsFailed && state.versions.isEmpty()) {
                        Hint(strings["firmware_no_releases_hint"], error = true)
                    }
                }
                if (state.selectedRelease?.prerelease == true) Hint(strings["firmware_prerelease"], error = true)
                if (state.selectedVersion != null && !state.firmwareAvailableForBoard) {
                    Hint(strings.format("firmware_no_asset_for_board", state.board.displayName), error = true)
                }
                if (state.versionsFailed) {
                    Text(strings["firmware_versions_failed"], color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                val selected = state.selectedVersion
                if (selected != null && selected == ecuVersion && state.variant == FirmwareVariants.SPEEDUINO) {
                    Hint(strings["firmware_same_version"])
                }
                if (selected != null) {
                    TextButton(onClick = {
                        showNotes = !showNotes
                        if (showNotes) controller.loadReleaseNotes(selected)
                    }) { Text(strings[if (showNotes) "firmware_hide_notes" else "firmware_show_notes"]) }
                    if (showNotes) ReleaseNotesBlock(state, controller.notesKey(selected))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !running, onClick = {
                    chooseOpenFile(strings["firmware_choose_file"])
                        ?.takeIf { it.extension.lowercase() in setOf("hex", "bin") }
                        ?.let(controller::selectLocalFile)
                }) { Text(strings["firmware_choose_file"]) }
                if (local != null) {
                    TextButton(enabled = !running, onClick = { controller.selectLocalFile(null) }) { Text(strings["firmware_use_online"]) }
                } else if (state.versionsFailed) {
                    TextButton(onClick = controller::loadVersions) { Text(strings["firmware_retry"]) }
                }
            }
        }

        Section(strings["firmware_step_board"]) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownField(
                    label = strings["label.serialPort"],
                    value = state.selectedPortEntry?.let(::portLabel) ?: strings["label.none"],
                    options = state.ports.map(::portLabel),
                    modifier = Modifier.weight(1f),
                ) { label -> state.ports.firstOrNull { portLabel(it) == label }?.let { controller.selectPort(it.systemPortName) } }
                OutlinedButton(enabled = !running, onClick = controller::refreshPorts) { Text(strings["firmware_refresh_ports"]) }
            }
            DropdownField(
                label = strings["firmware_board"],
                value = state.board.displayName,
                options = FirmwareBoard.entries.map { it.displayName },
            ) { name -> if (!running) FirmwareBoard.entries.firstOrNull { it.displayName == name }?.let(controller::selectBoard) }

            when (val d = state.selectedPortEntry?.detection) {
                is BoardDetection.Assumed -> Hint(strings["firmware_board_assumed"])
                is BoardDetection.Unsupported -> Hint(
                    strings[if (d.reason == BoardDetection.Reason.STM32_NOT_IN_DFU) "firmware_stm32_dfu_hint" else "firmware_teensy_unsupported"],
                    error = true,
                )
                else -> Unit
            }
            if (!state.boardSupported) Hint(strings["firmware_board_not_yet"], error = true)
            if (state.ports.isEmpty()) Hint(strings["firmware_no_ports"])
        }

        Section(strings["firmware_step_options"]) {
            CheckRow(
                text = strings["firmware_opt_restore_point"],
                checked = state.saveRestorePoint && ecuConnected,
                enabled = ecuConnected && !running,
                onChange = controller::setSaveRestorePoint,
            )
            if (!ecuConnected) Hint(strings["firmware_opt_restore_point_offline"])
            CheckRow(
                text = strings["firmware_opt_reconnect"],
                checked = state.reconnectAfter,
                enabled = !running,
                onChange = controller::setReconnectAfter,
            )
            if (ecuConnected && !running) Hint(strings["firmware_will_disconnect"])
        }

        Button(onClick = { confirming = true }, enabled = state.canFlash, modifier = Modifier.fillMaxWidth()) {
            Text(strings["firmware_flash_action"])
        }

        StatusBlock(
            status = state.status,
            ecuConnected = ecuConnected,
            ecuSignature = ecuSignature,
            onCancel = controller::cancel,
            onOpenRestorePoints = onOpenRestorePoints,
            onOpenBaseTunes = { showBaseTunes = true },
        )

        Section(strings["firmware_step_base_tune"]) {
            Text(strings["firmware_base_tune_description"], style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled = ecuConnected && !running, onClick = { showBaseTunes = true }) {
                Text(strings["firmware_base_tune_action"])
            }
            if (!ecuConnected) Hint(strings["firmware_base_tune_connect_hint"])
            state.baseTuneApplying?.let { Hint(strings.format("firmware_base_tune_applying", it)) }
            configMessage?.takeIf { it.isNotBlank() }?.let { Hint(it) }
        }

        if (state.log.isNotEmpty()) {
            TextButton(onClick = { showLog = !showLog }) {
                Text(strings[if (showLog) "firmware_hide_log" else "firmware_show_log"])
            }
            if (showLog) {
                Text(
                    state.log.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }

    if (showBaseTunes) {
        BaseTuneDialog(
            controller = controller,
            onDismiss = { showBaseTunes = false },
            onApply = { tune -> showBaseTunes = false; controller.applyBaseTune(tune, ecuSignature) },
        )
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(strings["firmware_confirm_title"]) },
            text = {
                val what = state.localFile?.name ?: state.selectedVersion.orEmpty()
                Text(strings.format("firmware_confirm_body", what, state.board.displayName, state.selectedPort.orEmpty()))
            },
            confirmButton = {
                Button(onClick = { confirming = false; controller.flash() }) { Text(strings["firmware_flash_action"]) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(strings["action.cancel"]) } },
        )
    }
}

@Composable
private fun StatusBlock(
    status: FirmwareFlashStatus,
    ecuConnected: Boolean,
    ecuSignature: String?,
    onCancel: () -> Unit,
    onOpenRestorePoints: () -> Unit,
    onOpenBaseTunes: () -> Unit,
) {
    val strings = LocalStrings.current
    when (status) {
        FirmwareFlashStatus.Idle -> Unit
        FirmwareFlashStatus.SavingRestorePoint -> {
            Text(strings["firmware_status_restore_point"])
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        FirmwareFlashStatus.Downloading -> {
            Text(strings["firmware_status_downloading"])
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is FirmwareFlashStatus.Flashing -> {
            val p = status.progress
            val label = when (p.phase) {
                FlashPhase.CONNECTING -> strings["firmware_status_connecting"]
                FlashPhase.WRITING -> strings.format("firmware_status_writing", p.overallPercent)
                FlashPhase.VERIFYING -> strings.format("firmware_status_verifying", p.overallPercent)
                FlashPhase.DONE -> strings["firmware_status_success"]
            }
            Text(label)
            if (p.phase == FlashPhase.CONNECTING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(progress = { p.overallPercent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Hint(strings["firmware_do_not_unplug"], error = true)
            OutlinedButton(onClick = onCancel) { Text(strings["action.cancel"]) }
        }
        is FirmwareFlashStatus.Success -> ResultCard(
            success = true,
            title = strings["firmware_result_success_title"],
            message = strings.format("firmware_result_success_body", status.flashed),
        ) {
            val reconnectLine = when {
                ecuConnected && !ecuSignature.isNullOrBlank() -> strings.format("firmware_result_running", ecuSignature)
                status.reconnecting -> strings["firmware_result_reconnecting"]
                else -> strings["firmware_result_reconnect_manually"]
            }
            Text(reconnectLine, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(strings["firmware_after_flash_hint"], style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenRestorePoints) { Text(strings["restore_points_title"]) }
                OutlinedButton(onClick = onOpenBaseTunes, enabled = ecuConnected) { Text(strings["firmware_base_tune_action"]) }
            }
        }
        is FirmwareFlashStatus.Failed -> ResultCard(
            success = false,
            title = strings["firmware_result_failed_title"],
            message = strings[status.errorKey],
        ) {}
    }
}

@Composable
private fun ResultCard(success: Boolean, title: String, message: String, extra: @Composable () -> Unit) {
    val container = if (success) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
    val onContainer = if (success) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
    // Entra com um leve "pop" para chamar atenção quando a gravação termina.
    val scale = remember { Animatable(0.85f) }
    LaunchedEffect(title) { scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
    Card(
        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = scale.value; scaleY = scale.value },
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(
                imageVector = if (success) Icons.Default.CheckCircle else Icons.Default.Error,
                contentDescription = null,
                tint = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(56.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = onContainer)
                Text(message, style = MaterialTheme.typography.bodyMedium, color = onContainer)
                extra()
            }
        }
    }
}

@Composable
private fun ReleaseNotesBlock(state: com.speeduino.manager.desktop.firmware.FirmwareFlashUiState, key: String) {
    val strings = LocalStrings.current
    when {
        state.releaseNotesLoading == key -> LinearProgressIndicator(Modifier.fillMaxWidth())
        key !in state.releaseNotes -> Unit
        else -> {
            val notes = state.releaseNotes[key]
            if (notes == null) {
                Hint(strings["firmware_notes_failed"], error = true)
            } else {
                Text(notes.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    notes.body.ifBlank { strings["firmware_notes_empty"] },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Hint(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun portLabel(entry: com.speeduino.manager.desktop.firmware.FirmwarePortEntry): String =
    if (entry.description.isBlank()) entry.systemPortName else "${entry.systemPortName} (${entry.description})"

@Composable
private fun BaseTuneDialog(
    controller: FirmwareFlashController,
    onDismiss: () -> Unit,
    onApply: (SpeeduinoBaseTune) -> Unit,
) {
    val strings = LocalStrings.current
    val state by controller.state.collectAsState()
    LaunchedEffect(Unit) { controller.loadBaseTunes() }
    val all = strings["firmware_filter_all"]
    var make by remember { mutableStateOf(all) }
    var type by remember { mutableStateOf(all) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<SpeeduinoBaseTune?>(null) }
    val filtered = state.baseTunes.filter {
        (make == all || it.make == make) && (type == all || it.type == type) &&
            (query.isBlank() || it.displayName.contains(query, ignoreCase = true) || it.description.contains(query, ignoreCase = true))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings["firmware_base_tune_action"]) },
        text = {
            Column(Modifier.widthIn(min = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    state.baseTunesLoading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.baseTunesFailed -> {
                        Hint(strings["firmware_base_tune_failed"], error = true)
                        TextButton(onClick = { controller.loadBaseTunes(force = true) }) { Text(strings["firmware_retry"]) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownField(
                        label = strings["firmware_filter_make"],
                        value = make,
                        options = listOf(all) + state.baseTunes.map { it.make }.distinct().sorted(),
                        modifier = Modifier.weight(1f),
                    ) { make = it; selected = null }
                    DropdownField(
                        label = strings["firmware_filter_type"],
                        value = type,
                        options = listOf(all) + state.baseTunes.map { it.type }.filter { it.isNotBlank() }.distinct().sorted(),
                        modifier = Modifier.weight(1f),
                    ) { type = it; selected = null }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(strings["firmware_filter_search"]) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(filtered, key = { it.make + "/" + it.filename }) { tune ->
                        val isSelected = tune == selected
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable { selected = tune }
                                .background(if (isSelected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                .padding(8.dp)
                        ) {
                            Text("${tune.make} · ${tune.displayName}", style = MaterialTheme.typography.bodyMedium)
                            val meta = listOf(tune.type, tune.provider, tune.board).filter { it.isNotBlank() }.joinToString(" · ")
                            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall)
                            if (isSelected && tune.description.isNotBlank()) Text(tune.description, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                selected?.board?.takeIf { it.isNotBlank() }?.let { Hint(strings.format("firmware_base_tune_board_warning", it), error = true) }
            }
        },
        confirmButton = {
            Button(enabled = selected != null, onClick = { selected?.let(onApply) }) { Text(strings["firmware_base_tune_apply"]) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings["action.cancel"]) } },
    )
}
