package com.v2ray.ang.fmt

import com.google.gson.JsonParser
import com.v2ray.ang.core.NaiveProcess
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NaiveFmtTest {
    private val scheme = "naive+https://"

    @Test
    fun roundTrip() {
        val link = scheme + "a%2Bb:p%40ss%3Aword%23%25@example.org:8445#UK%20%2B%20%D0%A2"
        val profile = requireNotNull(NaiveFmt.parse(link))
        assertEquals(EConfigType.NAIVE, profile.configType)
        assertEquals("a+b", profile.username)
        assertEquals("p@ss:word#%", profile.password)
        assertEquals("UK + Т", profile.remarks)
        assertEquals(link, profile.configType.protocolScheme + NaiveFmt.toUri(profile))
    }

    @Test
    fun defaultsAndIpv6() {
        val profile = requireNotNull(NaiveFmt.parse(scheme + "u:p@[::1]/"))
        assertEquals("443", profile.serverPort)
        assertEquals("::1", profile.server)
        assertEquals("::1", NaiveFmt.parse(scheme + NaiveFmt.toUri(profile))?.server)
    }

    @Test
    fun rejectAmbiguousUnsafeOrUnsupportedInput() {
        for (invalid in listOf("u:p@x:0", "u:p@x:65536", "u:p@x:", "u:p@x/path", "x", "u:@x",
            ":p@x", "u:p@x?insecure=1", "u:p%0d%0a@x", "u:p%@x", "u:p@x@x", "", "/")) {
            assertNull(NaiveFmt.parse(scheme + invalid))
        }
        assertNull(NaiveFmt.parse("http://a:b@x"))
        assertNull(NaiveFmt.parse("naive+quic://a:b@x"))
    }

    @Test
    fun childUsesAuthenticatedLoopbackAndKeepsTitleOutOfEndpoint() {
        val remote = requireNotNull(NaiveFmt.parse(scheme + "u:p%40ss@example.org:8445#UK"))
        val local = ProfileItem(configType = EConfigType.SOCKS, serverPort = "32000", username = "one", password = "time")
        val json = JsonParser.parseString(NaiveProcess.configuration(remote, local)).asJsonObject
        assertEquals("socks://one:time@127.0.0.1:32000", json["listen"].asString)
        assertEquals("https://u:p%40ss@example.org:8445", json["proxy"].asString)
    }
}
