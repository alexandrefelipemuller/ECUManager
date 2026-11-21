package com.speeduino.manager.desktop.feature.firmware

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
import io.ecucore.firmware.FlashPhase

/** Grava firmware oficial (ou um .hex local) na ECU pelo cabo USB. */
@Composable
internal fun FirmwareFlashScreenDesktop(
    controller: FirmwareFlashController,
    ecuConnected: Boolean,
    onOpenRestorePoints: () -> Unit,
) {
    val strings = LocalStrings.current
    val state by controller.state.collectAsState()
    var confirming by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    val running = state.status.isRunning

    LaunchedEffect(Unit) { controller.loadVersionsIfNeeded() }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(strings["firmware_title"], style = MaterialTheme.typography.headlineSmall)
        Text(strings["firmware_description"], style = MaterialTheme.typography.bodyMedium)

        Section(strings["firmware_step_version"]) {
            val local = state.localFile
            if (local != null) {
                Text(strings.format("firmware_local_selected", local.name), style = MaterialTheme.typography.bodyMedium)
            } else {
                DropdownField(
                    label = strings["firmware_version"],
                    value = state.selectedVersion ?: if (state.versionsLoading) strings["firmware_versions_loading"] else strings["label.none"],
                    options = state.versions,
                ) { if (!running) controller.selectVersion(it) }
                if (state.versionsFailed) {
                    Text(strings["firmware_versions_failed"], color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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

        StatusBlock(state.status, onCancel = controller::cancel, onOpenRestorePoints = onOpenRestorePoints)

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
private fun StatusBlock(status: FirmwareFlashStatus, onCancel: () -> Unit, onOpenRestorePoints: () -> Unit) {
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
        is FirmwareFlashStatus.Success -> {
            Text(
                strings[if (status.reconnecting) "firmware_status_success_reconnecting" else "firmware_status_success"],
                color = MaterialTheme.colorScheme.primary,
            )
            Hint(strings["firmware_after_flash_hint"])
            OutlinedButton(onClick = onOpenRestorePoints) { Text(strings["restore_points_title"]) }
        }
        is FirmwareFlashStatus.Failed -> Text(strings[status.errorKey], color = MaterialTheme.colorScheme.error)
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
