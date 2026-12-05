package com.speeduino.manager.desktop

import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Simulador TCP do app Android (`EcuManager/simulator`) como processo auxiliar dos testes.
 * Aponte outro diretório com a variável de ambiente `ECU_SIMULATOR_DIR`.
 */
internal class TestSimulator(private val script: String) : AutoCloseable {
    val port = ServerSocket(0).use { it.localPort }
    private var process: Process? = null

    val available: Boolean
        get() {
            val ok = simulatorDir().resolve(script).isFile && runCatching {
                ProcessBuilder("python3", "--version").redirectErrorStream(true).start().waitFor() == 0
            }.getOrDefault(false)
            if (!ok) println("AVISO: $script ou python3 indisponível em ${simulatorDir()}; teste não executado.")
            return ok
        }

    fun start(): Boolean {
        process = ProcessBuilder("python3", "-u", simulatorDir().resolve(script).path, "--host", "127.0.0.1", "--port", port.toString())
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
        repeat(100) {
            if (runCatching { Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess) return true
            Thread.sleep(100)
        }
        return false
    }

    override fun close() {
        process?.destroy()
        process?.waitFor()
    }

    private fun simulatorDir(): File =
        File(System.getenv("ECU_SIMULATOR_DIR") ?: (System.getProperty("user.home") + "/Projects/EcuManager/simulator"))
}
