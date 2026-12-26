package com.v2ray.ang.util

import com.v2ray.ang.dto.UrlContentRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException

class HttpUtilTest {
    private val request = HttpUtil.subscriptionRequest(
        UrlContentRequest(
            url = "https://user:pass@sub.example.com/a",
            httpPort = 10808,
            proxyUsername = "local",
            proxyPassword = "secret",
            userAgent = "custom-client",
            requestHeaders = """{"X-HWID":"override","X-Token":"private","Proxy-Authorization":"bad"}""",
            deviceHeaders = mapOf("x-hwid" to "device"),
        )
    )

    @Test
    fun sameOriginPreservesPanelHeadersButNeverSendsLocalProxyCredentials() {
        val next = HttpUtil.redirectedSubscriptionRequest(request, "/b")
        assertEquals("/b", next.url.encodedPath)
        assertEquals("override", next.header("x-hwid"))
        assertEquals("private", next.header("x-token"))
        assertNotNull(next.header("Authorization"))
        assertNull(next.header("Proxy-Authorization"))
    }

    @Test
    fun changedHostOrPortClearsDeviceAndAuthorizationHeadersPermanently() {
        for (url in listOf("//other.example.com/sub", "https://sub.example.com:8443/sub")) {
            val redirected = HttpUtil.redirectedSubscriptionRequest(request, url)
            val returned = HttpUtil.redirectedSubscriptionRequest(redirected, "https://sub.example.com/b")
            for (hop in listOf(redirected, returned)) {
                assertNull(hop.header("Authorization"))
                assertNull(hop.header("x-hwid"))
                assertNull(hop.header("x-token"))
                assertNull(hop.header("Proxy-Authorization"))
            }
        }
    }

    @Test
    fun httpsRedirectCannotDowngradeToPlaintext() {
        assertThrows(IOException::class.java) {
            HttpUtil.redirectedSubscriptionRequest(request, "http://sub.example.com/b")
        }
    }
}
