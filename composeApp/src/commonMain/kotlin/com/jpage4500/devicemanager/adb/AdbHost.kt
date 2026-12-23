package com.jpage4500.devicemanager.adb

import com.jpage4500.devicemanager.util.*

private val log = LoggerConfig.createLogger("AdbHost")

/**
 * the adb **server's** own commands — the ones that act on the server rather than on a device.
 *
 * each answers with a length-prefixed sentence after the OKAY, and that sentence is what says
 * whether it worked: `host:connect` returns OKAY even for "failed to connect to ...".
 */

/** `adb connect host:port`. @return what the server said, or an error */
suspend fun adbConnect(server: AdbServer, host: String, port: Int): AdbOutcome<String> =
    hostCommand(server, "host:connect:$host:$port")

/** `adb version` — the cheapest question the server answers, so the one that asks if it is there. */
suspend fun adbVersion(server: AdbServer): AdbOutcome<String> = hostCommand(server, "host:version")

/**
 * `adb -s <serial> reconnect`: the server drops its transport to the device and opens a new one.
 *
 * what unsticks a USB device that has stopped answering while still listed as `device`.
 */
suspend fun adbReconnect(server: AdbServer, serial: String): AdbOutcome<String> =
    hostCommand(server, "host-serial:$serial:reconnect")

/** `adb disconnect <serial>`. */
suspend fun adbDisconnect(server: AdbServer, serial: String): AdbOutcome<String> =
    hostCommand(server, "host:disconnect:$serial")

/**
 * `adb pair <host>:<port> <code>` — Android 11+ wireless pairing.
 *
 * [port] is the **pairing** port the device advertises over mDNS while its pairing dialog is up, not
 * the 5555 you connect to afterwards; the two are different and the pairing one is random.
 *
 * The whole point of going through the server is that it does the cryptography: pairing is a SPAKE2
 * exchange followed by a TLS 1.3 session with client certificates, and there is no pure-Kotlin
 * implementation of the first half. The server already holds the key material and speaks both.
 * See docs/MOBILE-UI.md.
 */
suspend fun adbPair(server: AdbServer, host: String, port: Int, code: String): AdbOutcome<String> =
    when (val outcome = hostCommand(server, "host:pair:$code:$host:$port")) {
        is AdbOutcome.Err -> outcome
        // the server answers OKAY either way and says so in the sentence, as it does for connect —
        // but here the failure wording is "Failed: ..." rather than "failed to ..."
        is AdbOutcome.Ok ->
            if (outcome.value.contains("successfully paired", ignoreCase = true)) {
                outcome
            } else {
                AdbOutcome.Err(AdbError.CONNECT_FAILED, outcome.value.ifBlank { "pairing was refused" })
            }
    }

/**
 * the running adb server: its release and build, and the binary it was started from.
 *
 * [version], [build] and [path] are null on a server older than `host:server-status`, which leaves
 * only [protocol] — `host:version`'s number, 41 for years across every release, so it can't tell
 * two adbs apart the way [path] can.
 */
data class AdbServerStatus(
    val version: String? = null,
    val build: String? = null,
    val path: String? = null,
    val protocol: Int? = null,
) {
    /** the way `adb version` writes it: `37.0.1-15733141`. */
    val release: String? get() = version?.let { if (build.isNullOrEmpty()) it else "$it-$build" }

    override fun toString(): String =
        release?.let { "adb $it at ${path ?: "an unknown path"}" } ?: "adb protocol $protocol"
}

/**
 * `adb server-status`, falling back to `adb version`'s protocol number on a server too old for it.
 *
 * `host:server-status` answers with a protobuf rather than text — see [parseServerStatus].
 */
suspend fun adbServerStatus(server: AdbServer): AdbOutcome<AdbServerStatus> {
    val connection = AdbConnection.openOrNull(server)
        ?: return AdbOutcome.Err(AdbError.NO_SERVER, "no adb server on $server")
    val status = connection.use {
        when (it.request("host:server-status")) {
            is AdbOutcome.Err -> null
            is AdbOutcome.Ok -> runCatching { parseServerStatus(it.readFrameBytes()) }.getOrNull()
        }
    }
    if (status != null) return AdbOutcome.Ok(status)
    return adbVersion(server).map { AdbServerStatus(protocol = it.toIntOrNull(16)) }
}

/**
 * the few fields of adb's `AdbServerStatus` protobuf this app shows, read by hand rather than with a
 * protobuf library for three strings.
 *
 * Field numbers as platform-tools 37.0.1 sends them: 5 version, 6 build, 7 executable path. Every
 * other field is skipped by its wire type. null when there's no version, which is what the fallback
 * in [adbServerStatus] is for.
 */
internal fun parseServerStatus(bytes: ByteArray): AdbServerStatus? {
    var at = 0
    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val byte = bytes[at++].toInt() and 0xff
            result = result or ((byte and 0x7f).toLong() shl shift)
            if (byte < 0x80) return result
            shift += 7
        }
    }

    val strings = mutableMapOf<Int, String>()
    while (at < bytes.size) {
        val key = varint()
        when ((key and 7).toInt()) {
            0 -> varint()
            1 -> at += 8
            2 -> {
                val length = varint().toInt()
                strings[(key ushr 3).toInt()] = bytes.decodeToString(at, at + length)
                at += length
            }
            5 -> at += 4
            else -> return null
        }
    }
    val version = strings[5]?.takeIf { it.isNotEmpty() } ?: return null
    return AdbServerStatus(version = version, build = strings[6], path = strings[7]?.takeIf { it.isNotEmpty() })
}

/** where a wireless device is, so a new server can dial it again. */
data class WirelessAddress(
    val serial: String,
    val host: String,
    val port: Int,
    /** found by the server's own mDNS browse, so a server that can browse reconnects it by itself. */
    val viaMdns: Boolean,
)

/**
 * the address of each wireless serial in [serials].
 *
 * A `host:port` serial is its own address. An mDNS one — `adb-XXXX._adb-tls-connect._tcp`, or
 * `._adb._tcp` — is looked up in [services], a `host:mdns:services` reply: one
 * `<name>\t<type>\t<host>:<port>` line each, and the serial is `<name>.<type>`. A USB serial, or an
 * mDNS one the browse no longer lists, has no address and is left out.
 */
fun wirelessAddresses(serials: List<String>, services: String): List<WirelessAddress> {
    val byService = services.lineSequence().mapNotNull { line ->
        val parts = line.trim().split('\t')
        if (parts.size < 3) return@mapNotNull null
        val address = parts[2].trim()
        val port = address.substringAfterLast(':', "").toIntOrNull() ?: return@mapNotNull null
        val host = address.substringBeforeLast(':', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        "${parts[0].trim()}.${parts[1].trim().removeSuffix(".")}" to (host to port)
    }.toMap()
    return serials.mapNotNull { serial ->
        val port = serial.substringAfterLast(':', "").toIntOrNull()
        when {
            port != null -> WirelessAddress(serial, serial.substringBeforeLast(':'), port, viaMdns = false)
            else -> byService[serial.removeSuffix(".")]?.let { (host, port) ->
                WirelessAddress(serial, host, port, viaMdns = true)
            }
        }
    }
}

/**
 * `adb kill-server`, sent over the socket rather than by running `adb`.
 *
 * the server answers OKAY and then exits, sometimes before the OKAY is read — so a dropped
 * connection here is the command working, not failing. Nothing here starts it again; that is
 * `AdbServerHost`, once the port has closed.
 */
suspend fun adbKillServer(server: AdbServer): AdbOutcome<Unit> {
    val connection = AdbConnection.openOrNull(server)
        ?: return AdbOutcome.Err(AdbError.NO_SERVER, "no adb server on $server")
    return connection.use {
        val outcome = it.request("host:kill")
        if (outcome is AdbOutcome.Err && outcome.reason == AdbError.DISCONNECTED) AdbOutcome.Ok(Unit) else outcome
    }
}

/**
 * `adb mdns services` — every adb service the server's own mDNS browse has seen.
 *
 * One line per service, `<name>\t<type>\t<host>:<port>`. This is how the desktop browses at all: the
 * JVM has no mDNS, and the adb server it already runs has one — see `Mdns.desktop.kt`. Not logged,
 * because the pairing dialog asks once a second for as long as it is open.
 */
suspend fun adbMdnsServices(server: AdbServer): AdbOutcome<String> =
    hostCommand(server, "host:mdns:services", logReply = false)

private suspend fun hostCommand(
    server: AdbServer,
    command: String,
    logReply: Boolean = true,
): AdbOutcome<String> {
    val connection = AdbConnection.openOrNull(server)
        ?: return AdbOutcome.Err(AdbError.NO_SERVER, "no adb server on ${server.host}")
    return connection.use {
        when (val outcome = it.request(command)) {
            is AdbOutcome.Err -> outcome
            is AdbOutcome.Ok -> {
                val reply = runCatching { it.readFrame() }.getOrDefault("").trim()
                if (logReply) log.d("hostCommand: $command -> $reply")
                // the server says OKAY either way; the sentence is the real answer
                if (reply.startsWith("failed", ignoreCase = true) ||
                    reply.startsWith("unable", ignoreCase = true)
                ) {
                    AdbOutcome.Err(AdbError.CONNECT_FAILED, reply)
                } else {
                    AdbOutcome.Ok(reply)
                }
            }
        }
    }
}

/**
 * `adb reboot`, which is a device service rather than a shell command.
 *
 * `exec:reboot` would also work on most devices, but only because the shell user happens to hold
 * the permission — this is the route `adb reboot` itself takes.
 */
suspend fun adbReboot(server: AdbServer, serial: String): AdbOutcome<Unit> {
    val opened = AdbConnection.toDevice(server, serial)
    val connection = when (opened) {
        is AdbOutcome.Err -> return opened
        is AdbOutcome.Ok -> opened.value
    }
    return connection.use { it.request("reboot:") }
}
