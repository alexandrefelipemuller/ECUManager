package com.speeduino.manager.desktop.feature.configs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.speeduino.manager.desktop.LocalStrings
import io.ecucore.EcuLiveData
import io.ecucore.model.MegaSpeedIdleTestParams
import io.ecucore.model.MegaSpeedTestCommand
import io.ecucore.model.Ms2WritableFields
import kotlinx.coroutines.launch

/** `IdleCtl` do .ini: 2 = válvula PWM (posição é duty %), 3 = motor de passo. */
private const val IDLE_CTL_PWM = 2
private const val IDLE_CTL_STEPPER = 3

/** `iacstep`/`idleDC` (S16 @54) no bloco de saída do MS2/Extra e da MegaSpeed. */
private const val IAC_LIVE_OFFSET = 54
private const val IDLE_DC_SCALE = 0.392

private val STEPPER_PRESETS = listOf(0, 50, 100, 150, 200, 255)
private val PWM_PRESETS = listOf(0, 20, 40, 60, 80, 100)

/** Operações do teste da válvula; a segurança (rpm, limites, watchdog, writeGuard) está no ecu-core. */
internal interface IdleValveTestBackend {
    suspend fun readParams(): Result<MegaSpeedIdleTestParams>
    suspend fun writeParams(params: MegaSpeedIdleTestParams, pwm: Boolean): Result<Unit>
    suspend fun execute(command: MegaSpeedTestCommand): Result<Unit>

    /** Resultado = quantos comandos de desligar falharam (0 = tudo desligado). */
    suspend fun emergencyStop(): Result<Int>

    /** Desliga o teste, se estiver ativo, sem depender da tela continuar aberta. */
    fun stopIfActive()
}

/**
 * Teste da válvula de lenta (MS2/Extra e MegaSpeed), port da tela do app Android. Sair da tela
 * desliga o teste.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IdleValveTestScreen(
    isConnected: Boolean,
    readOnly: Boolean,
    liveData: EcuLiveData?,
    actions: IdleValveTestBackend,
    backend: Ms2CurveBackend,
    onBack: () -> Unit,
) {
    val strings = LocalStrings.current
    val scope = rememberCoroutineScope()
    var idleCtl by remember { mutableStateOf<Int?>(null) }
    var positionText by remember { mutableStateOf("") }
    var homeText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isConnected) {
        active = false
        if (!isConnected) return@LaunchedEffect
        loading = true
        // Sem o campo IdleCtl (sem .ini) assume motor de passo, o caso comum.
        idleCtl = backend.readFields(listOf(Ms2WritableFields.IDLE_CTL)).getOrNull()
            ?.get(Ms2WritableFields.IDLE_CTL)?.toInt() ?: IDLE_CTL_STEPPER
        actions.readParams()
            .onSuccess {
                positionText = it.position.toString()
                homeText = it.homeSteps.toString()
            }
            .onFailure { message = strings["idle_test_load_error"] + " " + (it.message ?: "") }
        loading = false
    }

    // Sair da tela nunca deixa a válvula presa numa posição de teste.
    DisposableEffect(Unit) {
        onDispose { actions.stopIfActive() }
    }

    val pwm = idleCtl == IDLE_CTL_PWM
    val maxPosition = if (pwm) MegaSpeedIdleTestParams.MAX_PWM_DUTY else MegaSpeedIdleTestParams.MAX_POSITION

    fun run(block: suspend () -> Result<Unit>) {
        busy = true
        message = null
        scope.launch {
            block().onFailure { message = it.message ?: it.javaClass.simpleName }
            busy = false
        }
    }

    fun sendPosition(position: Int?) {
        val home = homeText.trim().toIntOrNull()
        val params = if (position != null && home != null) MegaSpeedIdleTestParams(position, home) else null
        if (params == null || params.validate(pwm) != null) {
            message = strings["idle_test_invalid"]
            return
        }
        positionText = params.position.toString()
        run {
            actions.writeParams(params, pwm)
                .mapCatching { actions.execute(MegaSpeedTestCommand.IDLE_ON).getOrThrow() }
                .onSuccess { active = true }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onBack) { Text(strings["action.back"]) }
        Text(strings["idle_test_title"], style = MaterialTheme.typography.headlineSmall)
        Text(strings["idle_test_desc"], style = MaterialTheme.typography.bodyMedium)

        // Mover a válvula grava na ECU; o "Parar" continua sempre liberado.
        val canWrite = !readOnly

        when {
            !isConnected -> Text(strings["ms2_idle_connect_first"])
            loading -> CircularProgressIndicator()
            idleCtl != IDLE_CTL_STEPPER && idleCtl != IDLE_CTL_PWM ->
                Text(strings["idle_test_no_valve"], color = MaterialTheme.colorScheme.error)
            else -> {
                LiveIdleCard(liveData, pwm)
                OutlinedTextField(
                    value = positionText,
                    onValueChange = { positionText = it },
                    label = {
                        Text(strings.format(if (pwm) "idle_test_position_pwm" else "idle_test_position_steps", maxPosition))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (if (pwm) PWM_PRESETS else STEPPER_PRESETS).forEach { preset ->
                        FilterChip(
                            selected = active && positionText.trim() == preset.toString(),
                            enabled = !busy && canWrite,
                            onClick = { sendPosition(preset) },
                            label = { Text(preset.toString()) },
                        )
                    }
                }
                if (!pwm) {
                    OutlinedTextField(
                        value = homeText,
                        onValueChange = { homeText = it },
                        label = { Text(strings["idle_test_home_steps"]) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy && canWrite,
                        onClick = { sendPosition(positionText.trim().toIntOrNull()) },
                        modifier = Modifier.weight(1f),
                    ) { Text(strings["idle_test_go"]) }
                    if (!pwm) {
                        OutlinedButton(
                            enabled = !busy && canWrite,
                            onClick = {
                                run { actions.execute(MegaSpeedTestCommand.IDLE_HOME).onSuccess { active = true } }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(strings["idle_test_home"]) }
                    }
                }
                Button(
                    onClick = {
                        run {
                            actions.emergencyStop().mapCatching { failures ->
                                check(failures == 0) { strings["idle_test_stop_failed"] }
                                active = false
                                message = strings["idle_test_stopped"]
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(strings["idle_test_stop"]) }
                Text(strings["idle_test_watchdog_note"], style = MaterialTheme.typography.bodySmall)
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun LiveIdleCard(liveData: EcuLiveData?, pwm: Boolean) {
    val strings = LocalStrings.current
    val block = liveData?.outputChannelData
    val raw = block?.takeIf { it.size >= IAC_LIVE_OFFSET + 2 }?.let {
        ((it[IAC_LIVE_OFFSET].toInt() shl 8) or (it[IAC_LIVE_OFFSET + 1].toInt() and 0xFF)).toShort().toInt()
    }
    val valveText = when {
        raw == null -> "—"
        pwm -> "%.0f %%".format(raw * IDLE_DC_SCALE)
        else -> raw.toString()
    }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceAround) {
            LiveValue(strings[if (pwm) "idle_test_live_duty" else "idle_test_live_step"], valveText)
            LiveValue(strings["idle_test_live_rpm"], liveData?.rpm?.toString() ?: "—")
        }
    }
}

@Composable
private fun LiveValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
}
