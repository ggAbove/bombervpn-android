package com.v2ray.ang.handler

import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreConfigManager
import com.v2ray.ang.dto.SubscriptionUpdateResult
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionCache
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.dto.entities.SubscriptionUsageInfo
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.fmt.CustomFmt
import com.v2ray.ang.fmt.Hysteria2Fmt
import com.v2ray.ang.fmt.NaiveFmt
import com.v2ray.ang.fmt.ShadowsocksFmt
import com.v2ray.ang.fmt.SocksFmt
import com.v2ray.ang.fmt.TrojanFmt
import com.v2ray.ang.fmt.V2rayNFmt
import com.v2ray.ang.fmt.VlessFmt
import com.v2ray.ang.fmt.VmessFmt
import com.v2ray.ang.fmt.WireguardFmt
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.QRCodeDecoder
import com.v2ray.ang.util.Utils
import okhttp3.Headers

object AngConfigManager {

    private data class ParsedProfile(
        val profile: ProfileItem,
        val rawConfig: String? = null,
    )

    // Parser mapping for different config types (lazy initialized)
    private val configFmtParsers: Map<String, (String) -> ProfileItem?> by lazy {
        mapOf(
            EConfigType.NAIVE.protocolScheme to NaiveFmt::parse,
            EConfigType.VMESS.protocolScheme to VmessFmt::parse,
            EConfigType.SHADOWSOCKS.protocolScheme to ShadowsocksFmt::parse,
            EConfigType.SOCKS.protocolScheme to SocksFmt::parse,
            AppConfig.SOCKS4 to SocksFmt::parse,
            AppConfig.SOCKS5 to SocksFmt::parse,
            EConfigType.TROJAN.protocolScheme to TrojanFmt::parse,
            EConfigType.VLESS.protocolScheme to VlessFmt::parse,
            EConfigType.WIREGUARD.protocolScheme to WireguardFmt::parse,
            EConfigType.HYSTERIA2.protocolScheme to Hysteria2Fmt::parse,
            AppConfig.HY2 to Hysteria2Fmt::parse,
        )
    }

    /**
     * Shares the configuration to the clipboard.
     *
     * @param context The context.
     * @param guid The GUID of the configuration.
     * @return The result code.
     */
    fun share2Clipboard(context: Context, guid: String): Int {
        try {
            val conf = shareConfig(guid)
            if (TextUtils.isEmpty(conf)) {
                return -1
            }

            Utils.setClipboard(context, conf)

        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share config to clipboard", e)
            return -1
        }
        return 0
    }

    /**
     * Shares non-custom configurations to the clipboard.
     *
     * @param context The context.
     * @param serverList The list of server GUIDs.
     * @return The number of configurations shared.
     */
    fun shareNonCustomConfigsToClipboard(context: Context, serverList: List<String>): Int {
        try {
            val sb = StringBuilder()
            for (guid in serverList) {
                val url = shareConfig(guid)
                if (TextUtils.isEmpty(url)) {
                    continue
                }
                sb.append(url)
                sb.appendLine()
            }
            if (sb.count() > 0) {
                Utils.setClipboard(context, sb.toString())
            }
            return sb.lines().count() - 1
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share non-custom configs to clipboard", e)
            return -1
        }
    }

    /**
     * Shares the configuration as a QR code.
     *
     * @param guid The GUID of the configuration.
     * @return The QR code bitmap.
     */
    fun share2QRCode(guid: String): Bitmap? {
        try {
            val conf = shareConfig(guid)
            if (TextUtils.isEmpty(conf)) {
                return null
            }
            return QRCodeDecoder.createQRCode(conf)

        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share config as QR code", e)
            return null
        }
    }

    /**
     * Shares the full content of the configuration to the clipboard.
     *
     * @param context The context.
     * @param guid The GUID of the configuration.
     * @return The result code.
     */
    fun shareFullContent2Clipboard(context: Context, guid: String?): Int {
        try {
            if (guid == null) return -1
            val result = CoreConfigManager.getV2rayConfig(context, guid)
            if (result.status) {
                Utils.setClipboard(context, result.content)
            } else {
                return -1
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share full content to clipboard", e)
            return -1
        }
        return 0
    }

    /**
     * Shares the configuration.
     *
     * @param guid The GUID of the configuration.
     * @return The configuration string.
     */
    private fun shareConfig(guid: String): String {
        try {
            val config = MmkvManager.decodeServerConfig(guid) ?: return ""

            return config.configType.protocolScheme + when (config.configType) {
                EConfigType.NAIVE -> NaiveFmt.toUri(config)
                EConfigType.VMESS -> VmessFmt.toUri(config)
                EConfigType.SHADOWSOCKS -> ShadowsocksFmt.toUri(config)
                EConfigType.SOCKS -> SocksFmt.toUri(config)
                EConfigType.VLESS -> VlessFmt.toUri(config)
                EConfigType.TROJAN -> TrojanFmt.toUri(config)
                EConfigType.WIREGUARD -> WireguardFmt.toUri(config)
                EConfigType.HYSTERIA2 -> Hysteria2Fmt.toUri(config)
                else -> {}
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to share config for GUID: $guid", e)
            return ""
        }
    }

    /**
     * Imports a batch of configurations.
     *
     * @param server The server string.
     * @param subid The subscription ID.
     * @param append Whether to append the configurations.
     * @return A pair containing the number of configurations and subscriptions imported.
     */
    fun importBatchConfig(server: String?, subid: String, append: Boolean): Pair<Int, Int> {
        return try {
            val text = unpackPayload(server)
            val configs = parseProfiles(text, subid, MmkvManager.decodeSubscription(subid))
            if (configs.isNotEmpty()) commitProfiles(configs, subid, append)
            val urls = text.lineSequence().map(String::trim)
                .filter { it.startsWith("http", ignoreCase = true) && Utils.isValidSubUrl(it) }.toList()
            val subscriptions = if (urls.isEmpty()) 0 else {
                importSubscriptions(urls, MmkvManager.decodeSubscriptions(), ::refreshSubscription)
            }
            configs.size to subscriptions
        } catch (e: ProfileStorageException) {
            LogUtil.e(AppConfig.TAG, "Failed to store imported profiles", e)
            0 to 0
        }
    }

    /** A panel may wrap either a list of links or a full Xray JSON document in base64. */
    internal fun unpackPayload(server: String?, decode: (String) -> String = Utils::decode): String {
        val text = server.orEmpty().trim().removePrefix("\uFEFF").trimStart()
        if (text.isEmpty() || text.startsWith('{') || text.startsWith('[') || "://" in text) return text
        return decode(text).trim().removePrefix("\uFEFF").trimStart()
    }

    /** Import only requested URLs. A title fragment is local metadata, not a second account. */
    internal fun importSubscriptions(
        urls: List<String>,
        existing: List<SubscriptionCache>,
        update: (SubscriptionCache, Boolean) -> SubscriptionUpdateResult,
    ): Int {
        val byUrl = existing.associateBy { it.subscription.url.substringBefore('#') }
        return urls.distinctBy { it.substringBefore('#') }.count { url ->
            val previous = byUrl[url.substringBefore('#')]
            val target = previous ?: run {
                val name = url.substringAfter('#', "").let(Utils::decodeURIComponent).trim()
                val id = Utils.getUuid().ifBlank { return@count false }
                SubscriptionCache(id, SubscriptionItem(remarks = name.ifBlank { "import sub" }, url = url))
            }
            update(target, previous == null).successCount > 0
        }
    }

    private fun parseProfiles(text: String, subid: String, subItem: SubscriptionItem?): List<ParsedProfile> {
        if (text.isBlank()) return emptyList()
        return try {
            when {
                text.startsWith("[Interface]") && text.contains("[Peer]") -> {
                    val config = WireguardFmt.parseWireguardConfFile(text)
                    config.subscriptionId = subid
                    config.description = generateDescription(config)
                    listOf(ParsedProfile(config, text))
                }
                text.startsWith('{') || text.startsWith('[') -> {
                    val json = JsonParser.parseString(text)
                    val entries = if (json.isJsonArray) json.asJsonArray.toList() else listOf(json)
                    entries.map { entry ->
                        val obj = entry.asJsonObject
                        require(obj.get("inbounds")?.isJsonArray == true &&
                                obj.get("outbounds")?.isJsonArray == true &&
                                obj.getAsJsonArray("outbounds").size() > 0 &&
                                obj.get("routing")?.isJsonObject == true)
                        val raw = entry.toString()
                        val config = CustomFmt.parse(raw)
                        populateNestedEndpoint(config, obj)
                        config.subscriptionId = subid
                        config.description = generateDescription(config)
                        ParsedProfile(config, raw)
                    }
                }
                else -> {
                    val (v2raynLines, links) = text.lineSequence().map(String::trim).distinct()
                        .partition { it.startsWith(AppConfig.V2RAYNFMTS, ignoreCase = true) }
                    val profiles = links.mapNotNull { parseConfig(it, subid, subItem) }
                    (profiles + V2rayNFmt.parse(v2raynLines, subid)).map(::ParsedProfile)
                }
            }.filterNot {
                // Remnawave returns non-routable notices for expired and HWID-limited accounts.
                it.profile.serverPort == "1" && it.profile.server in setOf("0.0.0.0", "::", "[::]")
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to parse profile batch", IllegalArgumentException(e.javaClass.simpleName))
            emptyList()
        }
    }

    /** Remnawave stores Xray endpoints under vnext/servers, unlike the flat form read by CustomFmt. */
    private fun populateNestedEndpoint(profile: ProfileItem, json: JsonObject) {
        if (!profile.server.isNullOrBlank()) return
        for (entry in json.getAsJsonArray("outbounds")) {
            val outbound = entry.asJsonObject
            val key = when (outbound.get("protocol")?.asString?.lowercase()) {
                "vless", "vmess" -> "vnext"
                "shadowsocks", "trojan" -> "servers"
                else -> continue
            }
            val endpoint = outbound.getAsJsonObject("settings")?.getAsJsonArray(key)
                ?.firstOrNull()?.asJsonObject ?: continue
            val host = endpoint.get("address")?.asString ?: continue
            val port = endpoint.get("port")?.asString ?: continue
            profile.server = host
            profile.serverPort = port
            return
        }
    }

    /**
     * Commits parsed profiles before removing the profiles they replace.
     *
     * @param configs The parsed profiles to save.
     * @param subid The subscription ID.
     * @param append Whether to append to the existing server list.
     */
    private fun commitProfiles(
        configs: List<ParsedProfile>,
        subid: String,
        append: Boolean,
        subscription: SubscriptionItem? = null,
        isNew: Boolean = false,
    ) {
        val keyToProfile = linkedMapOf<String, ProfileItem>()
        val rawConfigs = mutableMapOf<String, String>()

        configs.forEach { parsed ->
            val key = Utils.getUuid().ifBlank { throw ProfileStorageException("Missing profile GUID") }
            keyToProfile[key] = parsed.profile
            parsed.rawConfig?.let { raw -> rawConfigs[key] = raw }
        }

        MmkvManager.saveServerProfiles(
            profiles = keyToProfile,
            rawConfigs = rawConfigs,
            subscriptionId = subid,
            append = append,
            subscription = subscription,
            isNew = isNew,
        )
    }

    /**
     * Parses the configuration from a QR code or string.
     * Only parses and returns ProfileItem, does not save.
     *
     * @param str The configuration string.
     * @param subid The subscription ID.
     * @param subItem The subscription item.
     * @return The parsed ProfileItem or null if parsing fails or filtered out.
     */
    private fun parseConfig(
        str: String?,
        subid: String,
        subItem: SubscriptionItem?
    ): ProfileItem? {
        try {
            if (str.isNullOrEmpty()) {
                return null
            }

            val config = configFmtParsers.firstNotNullOfOrNull { (scheme, parser) ->
                if (str.startsWith(scheme)) parser(str) else null
            }

            if (config == null) {
                return null
            }

            // Apply filter
            if (subItem?.filter.isNotNullEmpty() && config.remarks.isNotNullEmpty()) {
                val matched = Regex(pattern = subItem?.filter.orEmpty())
                    .containsMatchIn(input = config.remarks)
                if (!matched) return null
            }

            config.subscriptionId = subid
            config.description = generateDescription(config)

            return config
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to parse config", IllegalArgumentException(e.javaClass.simpleName))
            return null
        }
    }

    /**
     * Updates the configuration via all subscriptions.
     *
     * @return Detailed result of the subscription update operation.
     */
    fun updateConfigViaSubAll(): SubscriptionUpdateResult {
        return try {
            val subscriptions = MmkvManager.decodeSubscriptions()
            subscriptions.fold(SubscriptionUpdateResult()) { acc, subscription ->
                acc + updateConfigViaSub(subscription)
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update config via all subscriptions", e)
            SubscriptionUpdateResult()
        }
    }

    /**
     * Updates the configuration via a subscription.
     *
     * @param it The subscription item.
     * @return Subscription update result.
     */
    fun updateConfigViaSub(it: SubscriptionCache): SubscriptionUpdateResult = refreshSubscription(it, false)

    private fun refreshSubscription(it: SubscriptionCache, isNew: Boolean): SubscriptionUpdateResult {
        try {
            // Check if disabled
            if (!it.subscription.enabled) {
                return SubscriptionUpdateResult(skipCount = 1)
            }

            // Validate subscription info
            if (TextUtils.isEmpty(it.guid)
                || TextUtils.isEmpty(it.subscription.remarks)
                || TextUtils.isEmpty(it.subscription.url)
            ) {
                return SubscriptionUpdateResult(skipCount = 1)
            }

            val url = HttpUtil.toIdnUrl(it.subscription.url)
            if (!Utils.isValidUrl(url)) {
                return SubscriptionUpdateResult(failureCount = 1)
            }
            if (!it.subscription.allowInsecureUrl) {
                if (!Utils.isValidSubUrl(url)) {
                    return SubscriptionUpdateResult(failureCount = 1)
                }
            }
            LogUtil.i(AppConfig.TAG, "Fetching subscription ${it.guid}")
            val userAgent = it.subscription.userAgent
            val requestHeaders = it.subscription.requestHeaders
            val deviceHeaders = SubscriptionDeviceHeaders.current()
            val proxyUsername = SettingsManager.getSocksUsername()
            val proxyPassword = SettingsManager.getSocksPassword()

            // Account info (traffic, expiry, support link) the panel sends in the response headers.
            var usageInfo: SubscriptionUsageInfo? = null
            val captureUsageInfo: (Headers) -> Unit = { headers ->
                usageInfo = SubscriptionInfoParser.parse(
                    userInfo = headers["Subscription-Userinfo"],
                    profileTitle = headers["Profile-Title"],
                    supportUrl = headers["Support-Url"],
                    webPageUrl = headers["Profile-Web-Page-Url"],
                )
            }

            var configText = try {
                val httpPort = SettingsManager.getHttpPort()
                HttpUtil.getUrlContentWithUserAgent(
                    UrlContentRequest(
                        url = url,
                        userAgent = userAgent,
                        requestHeaders = requestHeaders,
                        deviceHeaders = deviceHeaders,
                        timeout = 15000,
                        httpPort = httpPort,
                        proxyUsername = proxyUsername,
                        proxyPassword = proxyPassword
                    ),
                    captureUsageInfo
                )
            } catch (e: Exception) {
                LogUtil.d(AppConfig.TAG, "Subscription ${it.guid} proxy unavailable", IllegalStateException(e.javaClass.simpleName))
                ""
            }
            if (configText.isEmpty()) {
                configText = try {
                    HttpUtil.getUrlContentWithUserAgent(
                        UrlContentRequest(
                            url = url,
                            userAgent = userAgent,
                            requestHeaders = requestHeaders,
                            deviceHeaders = deviceHeaders
                        ),
                        captureUsageInfo
                    )
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Subscription ${it.guid} download failed", IllegalStateException(e.javaClass.simpleName))
                    ""
                }
            }
            if (configText.isEmpty()) {
                return SubscriptionUpdateResult(failureCount = 1)
            }

            val profiles = parseProfiles(unpackPayload(configText), it.guid, it.subscription)
            if (profiles.isEmpty()) return SubscriptionUpdateResult(failureCount = 1)
            val updated = it.subscription.copy(
                lastUpdated = System.currentTimeMillis(),
                usageInfo = usageInfo,
                remarks = if (isNew && it.subscription.url.substringAfter('#', "").isBlank()) {
                    usageInfo?.title ?: it.subscription.remarks
                } else it.subscription.remarks,
            )
            commitProfiles(profiles, it.guid, append = false, subscription = updated, isNew = isNew)
            LogUtil.i(AppConfig.TAG, "Subscription ${it.guid} updated, ${profiles.size} configs")
            return SubscriptionUpdateResult(configCount = profiles.size, successCount = 1)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update subscription ${it.guid}", IllegalStateException(e.javaClass.simpleName))
            return SubscriptionUpdateResult(failureCount = 1)
        }
    }

    /**
     * Removes invalid server configurations for a subscription.
     *
     * @param subId The subscription ID.
     */
    fun removeInvalidServer(subId: String) {
        val serverList = MmkvManager.decodeServerList(subId)
        val invalidServers = serverList.filter {
            val aff = MmkvManager.decodeServerAffiliationInfo(it)
            aff != null && aff.testDelayMillis < 0L
        }
        MmkvManager.removeServers(invalidServers, subId)
    }

    /**
     * Sorts servers by test results for a subscription.
     *
     * @param subId The subscription ID.
     */
    fun sortByTestResultsForSub(subId: String) {
        val serverList = MmkvManager.decodeServerList(subId)
        if (serverList.isEmpty()) return

        val sorted = serverList
            .map { guid ->
                val delay =
                    MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
                guid to if (delay <= 0L) Long.MAX_VALUE else delay
            }
            .sortedBy { it.second }
            .map { it.first }
            .toMutableList()
        MmkvManager.reorderServerList(sorted, subId)
    }

    /** Generates a description for the profile.
     *
     * @param profile The profile item.
     * @return The generated description.
     */
    fun generateDescription(profile: ProfileItem): String {
        // Hide xxx:xxx:***/xxx.xxx.xxx.***
        val server = profile.server
        val port = profile.serverPort
        if (server.isNullOrBlank() && port.isNullOrBlank()) return ""

        val addrPart = server?.let {
            if (it.contains(":"))
                it.split(":").take(2).joinToString(":", postfix = ":***")
            else
                it.split('.').dropLast(1).joinToString(".", postfix = ".***")
        } ?: ""

        return "$addrPart : ${port ?: ""}"
    }
}
