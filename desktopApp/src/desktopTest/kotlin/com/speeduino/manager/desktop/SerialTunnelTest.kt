package com.speeduino.manager.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SerialTunnelTest {

    @Test
    fun `so mostra os enderecos que o celular alcanca`() {
        val all = listOf(
            NicAddress("gpd0 gpd0", "10.106.0.40"),
            NicAddress("docker0 docker0", "172.17.0.1"),
            NicAddress("lxcbr0 lxcbr0", "10.0.3.1"),
            NicAddress("eth0 eth0", "10.1.1.5"),
            NicAddress("wlp2s0 wlp2s0", "192.168.1.2"),
            NicAddress("eth7 VirtualBox Host-Only Ethernet Adapter", "192.168.56.1"),
        )
        assertEquals(listOf("192.168.1.2", "10.1.1.5"), lanAddresses(all))
    }

    @Test
    fun `sem interface fisica mostra o que houver`() {
        assertEquals(listOf("10.8.0.2"), lanAddresses(listOf(NicAddress("tun0 tun0", "10.8.0.2"))))
    }

    @Test
    fun `porta serial inexistente aparece como erro e parar volta ao inicio`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default)
        val service = SerialTunnelService(scope)
        try {
            service.start("porta-que-nao-existe", 115200, 0)
            withTimeout(15_000) { service.state.first { it.status == SerialTunnelStatus.ERROR } }
            service.stop()
            assertEquals(SerialTunnelStatus.IDLE, service.state.value.status)
        } finally {
            service.stop()
            scope.cancel()
        }
    }
}
