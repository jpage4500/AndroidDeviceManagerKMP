package com.jpage4500.devicemanager.util

import com.jpage4500.devicemanager.adb.*
import kotlinx.coroutines.*
import java.io.*
import java.util.concurrent.*

private val log = LoggerConfig.createLogger("AdbServerHost")

// start-server returns once the daemon is listening — a second or two, longer on a first run that
// writes ~/.android/adbkey
private const val START_MS = 15_000L

actual object AdbServerHost {
    actual fun resolve(configured: String?): String? =
        configured?.takeIf { it.isNotBlank() && File(it).isFile } ?: HostPath.find("adb")

    actual suspend fun version(path: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder(path, "version").redirectErrorStream(true).start()
            val lines = process.inputStream.bufferedReader().use { it.readLines() }
            process.waitFor(5, TimeUnit.SECONDS)
            // "Version 37.0.1-15733141" on the second line; a build too old for it only has the first
            lines.firstOrNull { it.startsWith("Version ") }?.removePrefix("Version ")?.trim()
                ?: lines.firstOrNull()?.substringAfterLast(' ')?.trim()
        }.onFailure { log.e("version: ${it.message}") }.getOrNull()
    }

    actual suspend fun start(server: AdbServer): Boolean = withContext(Dispatchers.IO) {
        val adb = resolve()
        if (adb == null) {
            log.d("start: no adb found")
            return@withContext false
        }
        log.d("start: $adb -P ${server.port} start-server")
        runCatching {
            // output discarded rather than piped: the daemon adb forks inherits the pipe and would
            // hold it open for as long as it runs
            val builder = ProcessBuilder(adb, "-P", server.port.toString(), "start-server")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
            HostPath.apply(builder.environment(), null)
            val process = builder.start()
            if (!runInterruptible { process.waitFor(START_MS, TimeUnit.MILLISECONDS) }) {
                process.destroy()
                log.e("start: timed out")
                false
            } else {
                process.exitValue() == 0
            }
        }.onFailure { log.e("start: ${it.message}") }.getOrDefault(false)
    }

    actual fun otherAdb(serverPath: String): String? {
        val ours = resolve() ?: return null
        // canonical, so Homebrew's symlink and the file it points at count as one adb
        val same = runCatching { File(ours).canonicalPath == File(serverPath).canonicalPath }
            .getOrDefault(ours == serverPath)
        return if (same) null else ours
    }
}
