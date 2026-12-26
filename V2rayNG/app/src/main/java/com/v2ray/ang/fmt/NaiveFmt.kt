package com.v2ray.ang.fmt

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import java.net.URI
import java.net.URLEncoder

/** Only authenticated TLS proxies. Never silently discard transport options from an import. */
object NaiveFmt {
    fun parse(link: String): ProfileItem? {
        // URI exceptions include the input, which contains credentials.
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        if (!link.startsWith(EConfigType.NAIVE.protocolScheme) ||
            uri.rawQuery != null || uri.path !in listOf("", "/") ||
            uri.rawAuthority.orEmpty().endsWith(':')
        ) return null
        val host = uri.host ?: return null
        val port = if (uri.port == -1) 443 else uri.port
        if (port !in 1..65535 || '%' in host) return null
        val auth = uri.userInfo?.split(':', limit = 2) ?: return null
        if (auth.size != 2 || auth.any { part -> part.isBlank() || part.any { it.isISOControl() || it == '\uFFFD' } }) return null
        val name = uri.fragment.orEmpty().trim()
        return ProfileItem(
            configType = EConfigType.NAIVE,
            server = host.removeSurrounding("[", "]"),
            serverPort = port.toString(),
            username = auth.first(),
            password = auth.last(),
            remarks = name.ifBlank { "NaiveProxy · $host" }
        )
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun toUri(profile: ProfileItem): String {
        val host = requireNotNull(profile.server)
        val address = if (':' in host) "[$host]" else host
        val user = encode(requireNotNull(profile.username))
        val password = encode(requireNotNull(profile.password))
        return "$user:$password@$address:${profile.serverPort}#${encode(profile.remarks)}"
    }
}
