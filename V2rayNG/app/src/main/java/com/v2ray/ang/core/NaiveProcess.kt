package com.v2ray.ang.core

import android.content.Context
import android.os.Build
import com.google.gson.Gson
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.fmt.NaiveFmt
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID

/** A daemon session or a single latency probe owns one child. Never persist its loopback profile. */
internal class NaiveProcess private constructor(
    private val child: Process,
    val local: ProfileItem,
) : Closeable {
    override fun close() {
        child.destroy()
    }

    fun awaitExit() = child.waitFor()

    companion object {
        internal fun configuration(remote: ProfileItem, local: ProfileItem): String {
            require(remote.configType == EConfigType.NAIVE)
            val authority = NaiveFmt.toUri(remote).substringBefore('#')
            require(NaiveFmt.parse(EConfigType.NAIVE.protocolScheme + authority) != null)
            return Gson().toJson(mapOf(
                "listen" to "socks://${local.username}:${local.password}@127.0.0.1:${local.serverPort}",
                "proxy" to "https://$authority",
            ))
        }

        internal fun retryListenerConnect(error: IOException, elapsedNanos: Long): Boolean =
            elapsedNanos < 4_000_000_000L && (error is ConnectException || error is SocketTimeoutException)

        fun start(context: Context, remote: ProfileItem): NaiveProcess {
            val port = ServerSocket().use {
                it.bind(InetSocketAddress("127.0.0.1", 0))
                it.localPort
            }
            val local = ProfileItem(
                configType = EConfigType.SOCKS,
                remarks = remote.remarks,
                method = "naive",
                server = "127.0.0.1",
                serverPort = port.toString(),
                username = UUID.randomUUID().toString(),
                password = UUID.randomUUID().toString(),
            )
            val json = configuration(remote, local)
            val binary = File(context.applicationInfo.nativeLibraryDir, "libnaive.so")
            // The pipe keeps both credentials out of argv, logcat and persistent files.
            val builder = ProcessBuilder(binary.absolutePath, "/proc/self/fd/0")
                .directory(context.cacheDir)
                .redirectErrorStream(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) builder.redirectOutput(File("/dev/null"))
            val child = builder.start()
            try {
                // Android 7 lacks redirectOutput. Drain until child exit so its pipe cannot fill.
                // Remove this reader when minSdk reaches 26.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    Thread({
                        try {
                            child.inputStream.use { input ->
                                val buffer = ByteArray(4096)
                                while (input.read(buffer) != -1) Unit
                            }
                        } catch (_: IOException) {
                            // destroy() closes the process streams.
                        }
                    }, "NaiveProxy-output").start()
                }
                child.outputStream.use { it.write(json.toByteArray()) }
                val started = System.nanoTime()
                do {
                    check(runCatching { child.exitValue() }.exceptionOrNull() is IllegalThreadStateException) {
                        "NaiveProxy exited during startup"
                    }
                    Socket().use { socket ->
                        val connected = try {
                            socket.connect(InetSocketAddress("127.0.0.1", port), 250)
                            true
                        } catch (error: IOException) {
                            if (!retryListenerConnect(error, System.nanoTime() - started)) {
                                throw IOException("NaiveProxy listener unavailable", error)
                            }
                            false
                        }
                        if (connected) {
                            // Chromium can fetch a server preamble before answering the SOCKS greeting.
                            // A read timeout here must not restart the loopback connection attempts.
                            socket.soTimeout = 8000
                            socket.getOutputStream().write(byteArrayOf(5, 1, 2))
                            val response = socket.getInputStream()
                            check(response.read() == 5 && response.read() == 2) { "Invalid NaiveProxy listener" }
                            return NaiveProcess(child, local)
                        }
                    }
                    Thread.sleep(20)
                } while (true)
            } catch (error: Exception) {
                child.destroy()
                throw error
            }
        }
    }
}
