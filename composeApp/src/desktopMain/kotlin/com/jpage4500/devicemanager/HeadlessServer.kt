package com.jpage4500.devicemanager

import co.touchlab.kermit.*
import com.jpage4500.devicemanager.manager.*
import com.jpage4500.devicemanager.util.*
import kotlinx.coroutines.*
import java.awt.*
import kotlin.system.*

private val log = LoggerConfig.createLogger("HeadlessServer")

private const val ARG_SERVER = "--server"
private const val ARG_PORT = "--port"
private const val ARG_TOKEN = "--token"
private const val ARG_LOG_LEVEL = "--log-level"

/**
 * whether to run as [runHeadless] rather than open a window: asked for with `--server`, or forced by
 * a machine with no display to open one on (a Linux box over ssh) — the Swing app's rule.
 */
fun isHeadlessLaunch(args: Array<String>): Boolean =
    args.any { it.equals(ARG_SERVER, ignoreCase = true) } || GraphicsEnvironment.isHeadless()

/**
 * Share Devices with no window: this machine's devices served to other copies of the app, for a
 * Linux box under a desk of USB hubs. The Swing app's `--server` mode, same arguments:
 *
 * `java -jar adm-all.jar --server [--port 8765] [--token SECRET]`
 *
 * `--port` and `--token` are saved, as the dialog saves them, so the next run without them — or the
 * desktop app opened on the same machine — serves on the same ones. Without a token ever set, one
 * is generated. The token and an `adm://` connection string per network go to the log, which is
 * where someone at the other end of an ssh session reads them.
 *
 * Never returns: the process is the server, and ends when it's killed.
 */
fun runHeadless(args: Array<String>) {
    log.i("runHeadless: args: ${args.joinToString(" ")}")
    var port = ShareServer.savedPort()
    var token: String? = null
    var i = 0
    while (i < args.size) {
        val arg = args[i]
        val value = args.getOrNull(i + 1)
        when {
            arg.equals(ARG_PORT, ignoreCase = true) && value != null -> {
                value.toIntOrNull()?.takeIf { it in 1..65535 }?.let { port = it }
                    ?: log.w("runHeadless: ignoring bad port: $value")
                i++
            }
            arg.equals(ARG_TOKEN, ignoreCase = true) && value != null -> {
                token = value.takeIf { it.isNotBlank() }
                i++
            }
            arg.equals(ARG_LOG_LEVEL, ignoreCase = true) && value != null -> {
                setFileLogLevel(value)
                i++
            }
        }
        i++
    }

    // the device list is what every endpoint answers from
    DeviceManager.start()

    runBlocking {
        val error = ShareServer.start(port, token ?: ShareServer.savedOrNewToken())
        if (error != null) {
            log.e("runHeadless: unable to start on port $port: $error")
            exitProcess(1)
        }
        printConnectionInfo()
        // the listener's coroutines run on daemon threads, so this is what keeps the process up
        awaitCancellation()
    }
}

/** how much goes to the log file this run: verbose, debug, info, warn or error — the Swing names. */
private fun setFileLogLevel(name: String) {
    val level = when (name.lowercase()) {
        "verbose", "trace", "v" -> Severity.Verbose
        "debug", "d" -> Severity.Debug
        "info", "i" -> Severity.Info
        "warn", "w" -> Severity.Warn
        "error", "e" -> Severity.Error
        else -> {
            log.e("setFileLogLevel: unknown level: $name")
            return
        }
    }
    AppLogWriter.fileLogLevel = level
    log.i("setFileLogLevel: $level")
}

/** the token, the port, and an `adm://` string for each address a client could reach this at. */
private suspend fun printConnectionInfo() {
    val state = ShareServer.state.value
    val networks = ShareHost.networks()
    log.i("***********************************************************")
    log.i("Connect to \"${state.name}\" using:")
    log.i("Token: ${state.token}")
    log.i("Port: ${state.port}")
    for (network in networks) {
        log.i("Network: ${network.typeDesc}: ${network.ip}${network.host?.let { ", $it" }.orEmpty()}")
        log.i("  > ${ShareServer.connectionString(network.ip)}")
    }
    if (networks.isEmpty()) log.w("Network: none found - connect with this machine's address by hand")
    log.i("***********************************************************")
}
