package com.v2ray.ang.contracts

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Network
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

interface ServiceControl {
    /**
     * Gets the service instance.
     * @return The service instance.
     */
    fun getService(): Service

    /**
     * Starts the service.
     */
    fun startService()

    /**
     * Stops the service.
     */
    fun stopService()

    /** Wait until the old run mode has released its listener, routes and tunnel before restarting. */
    suspend fun stopAndJoin()

    /**
     * Protects the VPN socket.
     * @param socket The socket to protect.
     * @return True if the socket is protected, false otherwise.
     */
    fun vpnProtect(socket: Int): Boolean

    /**
     * Declares the networks the tunnel runs on top of.
     * Only meaningful for the VPN service, the other run modes have no interface to report.
     *
     * @param networks The upstream networks, null to let the system pick.
     * @return True if the networks were accepted.
     */
    fun setUnderlyingNetworks(networks: Array<Network>?): Boolean = false
}

/**
 * Owns the command receiver and startup sequence for one Android service instance.
 * The service supplies its mode-specific acquisitions and releases, including any partially acquired resources.
 */
internal class CoreRunSession(
    private val service: Service,
    private val mode: String,
    private val interfaceSetup: suspend () -> ParcelFileDescriptor? = { null },
    private val afterCoreStart: () -> Unit = {},
    private val beforeCoreStop: () -> Unit = {},
    private val afterCoreStop: () -> Unit = {},
) {
    private var coreAttempted = false
    private var failed = false
    private var stopReceiverRegistered = false
    private val session = ServiceSession(::setup, ::reportSetupFailure, ::release)
    var profileId: String? = null
        private set

    // The core takes over command reception only after any interface and HEV are ready.
    private val setupStopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra("key", 0) == AppConfig.MSG_STATE_STOP) stop()
        }
    }

    fun start() {
        session.start {
            ContextCompat.registerReceiver(
                service,
                setupStopReceiver,
                IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            stopReceiverRegistered = true
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START, "")
        }
    }

    fun stop() {
        session.stop()
    }

    suspend fun stopAndJoin() {
        session.stop().join()
    }

    private suspend fun setup(): Boolean {
        profileId = MmkvManager.getSelectServer()
        val descriptor = interfaceSetup()
        currentCoroutineContext().ensureActive()
        coreAttempted = true
        if (!CoreServiceManager.startCoreLoop(descriptor)) return false
        unregisterSetupReceiver()
        currentCoroutineContext().ensureActive()
        afterCoreStart()
        currentCoroutineContext().ensureActive()
        CoreServiceManager.markReady()
        return true
    }

    private fun reportSetupFailure(error: Throwable) {
        failed = true
        LogUtil.e(AppConfig.TAG, "$mode setup: failed to initialize tunnel profile=$profileId", error)
        MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, service.getString(R.string.toast_services_failure))
    }

    private fun unregisterSetupReceiver() {
        if (!stopReceiverRegistered) return
        stopReceiverRegistered = false
        cleanup("unregister setup receiver") { service.unregisterReceiver(setupStopReceiver) }
    }

    private fun release() {
        unregisterSetupReceiver()
        if (coreAttempted) cleanup("stop network monitor") { CoreServiceManager.beginStop() }
        cleanup("release routing") { beforeCoreStop() }
        if (coreAttempted) {
            cleanup("stop core") { CoreServiceManager.stopCoreLoop() }
        } else {
            cleanup("remove foreground notification") { NotificationManager.cancelNotification() }
            if (!failed) MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_STOP_SUCCESS, "")
        }
        cleanup("stop service") { service.stopSelf() }
        cleanup("close interface") { afterCoreStop() }
    }

    private inline fun cleanup(operation: String, action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "$mode cleanup: failed to $operation profile=$profileId", e)
        } catch (e: LinkageError) {
            LogUtil.e(AppConfig.TAG, "$mode cleanup: failed to $operation profile=$profileId", e)
        }
    }
}

/** Owns exactly one service instance's setup and teardown, including a revoke during setup. */
internal class ServiceSession(
    private val setup: suspend () -> Boolean,
    private val onFailure: (Throwable) -> Unit,
    private val release: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var setupJob: Job? = null
    private var cleanupJob: Job? = null

    @Synchronized
    fun start(beforeSetup: () -> Unit = {}) {
        if (setupJob != null || cleanupJob != null) return
        try {
            beforeSetup()
        } catch (e: Exception) {
            fail(e)
            return
        }
        setupJob = scope.launch {
            try {
                if (!setup()) stop()
            } catch (e: CancellationException) {
                stop()
                throw e
            } catch (e: Exception) {
                fail(e)
            } catch (e: LinkageError) {
                // A missing or incompatible native tunnel library must unwind partial setup.
                fail(e)
            }
        }
    }

    private fun fail(error: Throwable) {
        try {
            onFailure(error)
        } finally {
            stop()
        }
    }

    @Synchronized
    fun stop(): Job {
        cleanupJob?.let { return it }
        val pending = setupJob
        pending?.cancel()
        return scope.launch {
            try {
                pending?.join()
                release()
            } finally {
                scope.cancel()
            }
        }.also { cleanupJob = it }
    }
}
