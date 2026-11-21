package com.speeduino.manager.desktop.firmware

import com.fazecast.jSerialComm.SerialPort
import io.ecucore.firmware.BoardDetection
import io.ecucore.firmware.FirmwareBoardDetector
import io.ecucore.firmware.FirmwareSerialPort
import io.ecucore.firmware.UsbDeviceInfo

/** Porta candidata a gravação, com a placa deduzida pelo VID/PID USB. */
internal data class FirmwarePortEntry(
    val systemPortName: String,
    val description: String,
    val detection: BoardDetection,
)

internal object FirmwarePorts {
    fun list(): List<FirmwarePortEntry> = SerialPort.getCommPorts().map { port ->
        val vid = port.vendorID.takeIf { it > 0 }
        val pid = port.productID.takeIf { it > 0 }
        FirmwarePortEntry(
            systemPortName = port.systemPortName,
            description = port.portDescription.orEmpty(),
            detection = FirmwareBoardDetector.detect(UsbDeviceInfo(vid, pid)),
        )
    }
}

/** [FirmwareSerialPort] sobre jSerialComm, 115200 8N1 como o `avrdude -cwiring`. */
internal class JSerialCommFirmwarePort private constructor(private val port: SerialPort) : FirmwareSerialPort, AutoCloseable {

    override fun resetToBootloader() {
        // Mesmo pulso do avrdude (wiring.c): DTR/RTS baixos 50 ms, altos 50 ms. A borda de descida
        // do DTR, via capacitor, reseta o ATmega2560 e ele fica ~1 s esperando no bootloader.
        port.clearDTR()
        port.clearRTS()
        Thread.sleep(50)
        port.setDTR()
        port.setRTS()
        Thread.sleep(50)
        port.flushIOBuffers()
    }

    override fun write(data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            val written = port.writeBytes(data, data.size - offset, offset)
            if (written < 0) throw java.io.IOException("Falha ao escrever na porta ${port.systemPortName}")
            offset += written
        }
    }

    override fun read(buffer: ByteArray, timeoutMs: Int): Int {
        port.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, timeoutMs.coerceAtLeast(1), 0)
        val n = port.readBytes(buffer, buffer.size)
        if (n < 0) throw java.io.IOException("Porta ${port.systemPortName} desconectada")
        return n
    }

    override fun discardInput() {
        port.flushIOBuffers()
    }

    override fun close() {
        port.closePort()
    }

    companion object {
        fun open(systemPortName: String): JSerialCommFirmwarePort {
            val port = SerialPort.getCommPort(systemPortName)
            port.setComPortParameters(115200, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY)
            port.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED)
            if (!port.openPort()) {
                throw java.io.IOException("Não foi possível abrir $systemPortName (em uso por outro programa ou sem permissão)")
            }
            return JSerialCommFirmwarePort(port)
        }
    }
}
