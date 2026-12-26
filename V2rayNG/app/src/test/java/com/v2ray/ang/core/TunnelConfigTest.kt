package com.v2ray.ang.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig
import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class TunnelConfigTest {
    private fun template(name: String = "v2ray_config.json"): V2rayConfig =
        checkNotNull(JsonUtil.fromJson(File("src/main/assets/$name").readText(), V2rayConfig::class.java))

    @Test
    fun coldStartRetriesLocalRefusalsAndTimeoutsWithinTheBudget() {
        for (error in listOf(ConnectException(), SocketTimeoutException())) {
            assertTrue(NaiveProcess.retryListenerConnect(error, 100_000_000L))
            assertFalse(NaiveProcess.retryListenerConnect(error, 4_000_000_000L))
        }
        assertFalse(NaiveProcess.retryListenerConnect(IOException(), 0L))
    }

    @Test
    fun rootUsesLocalSocksRegardlessOfPreviousAndroidVpnSettings() {
        for (vpn in listOf(true, false)) {
            for (hev in listOf(true, false)) {
                assertEquals("socks", CoreConfigManager.tunnelInbound(vpn, root = true, hev = hev))
            }
        }
        assertEquals("tun", CoreConfigManager.tunnelInbound(vpn = true, root = false, hev = false))
        assertEquals("socks", CoreConfigManager.tunnelInbound(vpn = true, root = false, hev = true))
        assertNull(CoreConfigManager.tunnelInbound(vpn = false, root = false, hev = true))
    }

    @Test
    fun customWithoutListenerGetsLoopbackOnlySocksOnHevPort() {
        val raw = JsonObject()
        val local = template().inbounds.first().copy(port = 29365)
        CoreConfigManager.bindHevSocks(raw, local)
        val listener = raw.getAsJsonArray("inbounds").single().asJsonObject
        assertEquals(AppConfig.LOOPBACK, listener.get("listen").asString)
        assertEquals("socks", listener.get("protocol").asString)
        assertEquals(29365, listener.get("port").asInt)
        assertTrue(listener.getAsJsonObject("settings").get("udp").asBoolean)
    }

    @Test
    fun customKeepsProviderRoutingAndSniffingWhileMatchingLocalCredentials() {
        val raw = JsonParser.parseString(
            """{
                "inbounds":[
                    {"tag":"other","protocol":"http","port":19890},
                    {"tag":"provider","protocol":"socks","listen":"0.0.0.0","port":"1080",
                     "sniffing":{"routeOnly":true},"settings":{"auth":"noauth","udp":false,"userLevel":5}}
                ],
                "routing":{"rules":[{"inboundTag":["provider"],"outboundTag":"uk"}]}
            }"""
        ).asJsonObject
        val routing = raw.getAsJsonObject("routing").deepCopy()
        val local = template().inbounds.first()
        local.settings!!.auth = "password"
        local.settings!!.accounts = listOf(V2rayConfig.InboundBean.InSettingsBean.SocksAccountBean("test", "test"))
        CoreConfigManager.bindHevSocks(raw, local)
        val listeners = raw.getAsJsonArray("inbounds")
        val socks = listeners[1].asJsonObject
        assertEquals(2, listeners.size())
        assertEquals(19890, listeners[0].asJsonObject.get("port").asInt)
        assertEquals("provider", socks.get("tag").asString)
        assertEquals(AppConfig.LOOPBACK, socks.get("listen").asString)
        assertEquals(local.port, socks.get("port").asInt)
        assertTrue(socks.getAsJsonObject("sniffing").get("routeOnly").asBoolean)
        assertEquals(routing, raw.getAsJsonObject("routing"))
        val settings = socks.getAsJsonObject("settings")
        assertEquals(5, settings.get("userLevel").asInt)
        assertEquals("password", settings.get("auth").asString)
        assertEquals("test", settings.getAsJsonArray("accounts").single().asJsonObject.get("user").asString)
        assertTrue(settings.get("udp").asBoolean)
        CoreConfigManager.bindHevSocks(raw, template().inbounds.first())
        assertFalse(settings.has("accounts"))
        assertEquals("noauth", settings.get("auth").asString)
    }

    @Test
    fun customDoesNotReplaceDifferentProtocolOnSamePort() {
        val raw = JsonParser.parseString("""{"inbounds":[{"port":10808,"protocol":"http"}]}""").asJsonObject
        val original = raw.deepCopy()
        val local = template().inbounds.first()
        assertThrows(IllegalArgumentException::class.java) { CoreConfigManager.bindHevSocks(raw, local) }
        assertEquals(original, raw)
    }

    @Test
    fun naiveInterceptsDnsBeforeCatchAllAndRoutesDohThroughProxyForBothTunnelTypes() {
        for (asset in listOf("v2ray_config.json", "v2ray_config_with_tun.json")) {
            val config = template(asset)
            val direct = V2rayConfig.RoutingBean.RulesBean(outboundTag = AppConfig.TAG_DIRECT, network = "tcp,udp")
            config.routing.rules.add(direct)
            CoreConfigManager.configureNaiveDns(config, listOf("8.8.8.8", "https+local://example.com"), emptyMap())
            assertEquals(listOf(AppConfig.DNS_PROXY), config.dns!!.servers)
            assertEquals(AppConfig.TAG_DNS, config.dns!!.tag)
            val intercept = config.routing.rules[0]
            assertEquals("53", intercept.port)
            assertTrue(config.inbounds.all { it.tag in intercept.inboundTag.orEmpty() })
            assertTrue(config.outbounds.any { it.protocol == "dns" && it.tag == intercept.outboundTag })
            assertEquals(listOf(AppConfig.TAG_DNS), config.routing.rules[1].inboundTag)
            assertEquals(AppConfig.TAG_PROXY, config.routing.rules[1].outboundTag)
            assertEquals(direct, config.routing.rules[2])
        }
    }

    @Test
    fun naiveKeepsRoutedDohAndHosts() {
        val config = template()
        val custom = "https://example.com/dns-query"
        val hosts = mapOf("example.com" to "192.0.2.1")
        CoreConfigManager.configureNaiveDns(config, listOf(custom, "1.1.1.1"), hosts)
        assertEquals(listOf(custom), config.dns!!.servers)
        assertEquals(hosts, config.dns!!.hosts)
    }
}
