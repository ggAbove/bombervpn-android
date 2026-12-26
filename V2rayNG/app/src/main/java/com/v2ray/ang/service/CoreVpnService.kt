package com.v2ray.ang.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Network
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.LOOPBACK
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.contracts.CoreRunSession
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.handler.AppLocaleManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.root.RootLanSharing
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.lang.ref.SoftReference

@SuppressLint("VpnServicePolicy")
class CoreVpnService : VpnService(), ServiceControl {
    private var vpnInterface: ParcelFileDescriptor? = null
    private var tun2SocksService: TProxyService? = null
    private val session = CoreRunSession(
        service = this,
        mode = "VPN",
        interfaceSetup = ::setupVpnService,
        afterCoreStart = {
            tun2SocksService?.requireRunning()
            RootLanSharing.startClientSharing(this)
        },
        beforeCoreStop = {
            try {
                tun2SocksService?.stopTun2Socks()
            } finally {
                tun2SocksService = null
                RootLanSharing.stopClientSharing(this)
            }
        },
        afterCoreStop = {
            vpnInterface?.close()
            vpnInterface = null
        },
    )

    override fun onCreate() {
        super.onCreate()
        CoreServiceManager.serviceControl = SoftReference(this)
    }

    override fun onRevoke() {
        stopService()
    }

    override fun onDestroy() {
        stopService()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationManager.ensureForeground()
        // Null and SERVICE_INTERFACE are valid Android Always-on starts, including duplicates.
        startService()
        // Setup is asynchronous. Android must not resurrect a failed or incomplete tunnel.
        return START_NOT_STICKY
    }

    override fun getService(): Service = this

    override fun startService() = session.start()

    override fun stopService() = session.stop()

    override suspend fun stopAndJoin() = session.stopAndJoin()

    override fun vpnProtect(socket: Int): Boolean {
        return protect(socket)
    }

    override fun setUnderlyingNetworks(networks: Array<Network>?): Boolean {
        return super<VpnService>.setUnderlyingNetworks(networks)
    }

    override fun attachBaseContext(newBase: Context?) {
        val context = newBase?.let(AppLocaleManager::localizedContext)
        super.attachBaseContext(context)
    }

    private suspend fun setupVpnService(): ParcelFileDescriptor {
        check(prepare(this) == null) { "VPN permission not granted" }
        val builder = Builder()
        configureNetworkSettings(builder)
        configurePerAppProxy(builder)
        configurePlatformFeatures(builder)
        currentCoroutineContext().ensureActive()
        val descriptor = checkNotNull(builder.establish()) { "VPN interface was not established" }
        vpnInterface = descriptor
        currentCoroutineContext().ensureActive()
        if (SettingsManager.isUsingHevTun()) {
            val tunnel = TProxyService(applicationContext, descriptor)
            tunnel.startTun2Socks()
            tun2SocksService = tunnel
        }
        return descriptor
    }

    /**
     * Configures the basic network settings for the VPN.
     * This includes IP addresses, routing rules, and DNS servers.
     *
     * @param builder The VPN Builder to configure
     */
    private fun configureNetworkSettings(builder: Builder) {
        val vpnConfig = SettingsManager.getCurrentVpnInterfaceAddressConfig()
        val bypassLan = SettingsManager.routingRulesetsBypassLan()

        // Configure IPv4 settings
        builder.setMtu(SettingsManager.getVpnMtu())
        builder.addAddress(vpnConfig.ipv4Client, 30)

        // Configure routing rules
        if (bypassLan) {
            AppConfig.ROUTED_IP_LIST.forEach {
                val addr = it.split('/')
                builder.addRoute(addr[0], addr[1].toInt())
            }
        } else {
            builder.addRoute("0.0.0.0", 0)
        }

        // Configure IPv6 if enabled
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_IPV6_ENABLED) == true) {
            builder.addAddress(vpnConfig.ipv6Client, 126)
            if (bypassLan) {
                builder.addRoute("2000::", 3) // Currently only 1/8 of total IPv6 is in use
                builder.addRoute("fc00::", 18) // Xray-core default FakeIPv6 Pool
            } else {
                builder.addRoute("::", 0)
            }
        }

        // Configure DNS servers
        //if (MmkvManager.decodeSettingsBool(AppConfig.PREF_LOCAL_DNS_ENABLED) == true) {
        //  builder.addDnsServer(PRIVATE_VLAN4_ROUTER)
        //} else {
        SettingsManager.getVpnDnsServers().forEach {
            if (Utils.isPureIpAddress(it)) {
                builder.addDnsServer(it)
            }
        }

        //builder.setSession(V2RayServiceManager.getRunningServerName())
    }

    /**
     * Configures platform-specific VPN features for different Android versions.
     *
     * @param builder The VPN Builder to configure
     */
    private fun configurePlatformFeatures(builder: Builder) {
        // Android Q (API 29) and above: Configure metering and HTTP proxy
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
            if (MmkvManager.decodeSettingsBool(AppConfig.PREF_APPEND_HTTP_PROXY)) {
                builder.setHttpProxy(ProxyInfo.buildDirectProxy(LOOPBACK, SettingsManager.getHttpPort()))
            }
        }
    }

    /**
     * Configures per-app proxy rules for the VPN builder.
     *
     * - If per-app proxy is not enabled, disallow the VPN service's own package.
     * - If no apps are selected, disallow the VPN service's own package.
     * - If bypass mode is enabled, disallow all selected apps (including self).
     * - If proxy mode is enabled, only allow the selected apps (excluding self).
     *
     * @param builder The VPN Builder to configure.
     */
    private fun configurePerAppProxy(builder: Builder) {
        val selected = if (MmkvManager.decodeSettingsBool(AppConfig.PREF_PER_APP_PROXY)) {
            MmkvManager.decodeSettingsStringSet(AppConfig.PREF_PER_APP_PROXY_SET).orEmpty()
        } else {
            emptySet()
        }
        configureVpnApps(
            self = BuildConfig.APPLICATION_ID,
            selected = selected,
            bypass = MmkvManager.decodeSettingsBool(AppConfig.PREF_BYPASS_APPS),
            exclude = { name ->
                try {
                    builder.addDisallowedApplication(name)
                } catch (e: PackageManager.NameNotFoundException) {
                    if (name == BuildConfig.APPLICATION_ID) throw e
                    LogUtil.w(AppConfig.TAG, "VPN setup: excluded app missing profile=${session.profileId}", e)
                }
            },
            allow = { name ->
                try {
                    builder.addAllowedApplication(name)
                    true
                } catch (e: PackageManager.NameNotFoundException) {
                    LogUtil.w(AppConfig.TAG, "VPN setup: allowed app missing profile=${session.profileId}", e)
                    false
                }
            },
        )
    }
}

/** Android captures every UID if no application was successfully added to an allowlist. */
internal fun configureVpnApps(
    self: String,
    selected: Set<String>,
    bypass: Boolean,
    exclude: (String) -> Unit,
    allow: (String) -> Boolean,
) {
    if (selected.isEmpty() || bypass) {
        exclude(self)
        selected.filterNot { it == self }.forEach(exclude)
    } else {
        check(selected.count { it != self && allow(it) } > 0) { "No installed applications in VPN allowlist" }
    }
}
