package com.jpage4500.devicemanager.util

import com.jpage4500.devicemanager.adb.*
import kotlinx.coroutines.*
import java.io.*
import java.util.concurrent.*

private val log = LoggerConfig.createLogger("AdbServerHost")

// start-server returns once the daemon is listening — a second or two, longer on a first run that
// writes ~/.android/adbkey
private const val START_MS = 15_000L

// `adb version` answers in milliseconds and starts no server; this is for one that hangs
private const val VERSION_MS = 5_000L

actual object AdbServerHost {
    /** file and when it was last written -> its version, so an adb updated in place is read again. */
    private val versions = ConcurrentHashMap<Pair<String, Long>, String>()

    @Volatile
    private var lastFound: List<AdbBinary>? = null

    actual fun installed(): List<AdbBinary> {
        val found = HostPath.findAll("adb").map { AdbBinary(it, cachedVersion(it)) }
        // every script and scrcpy launch comes through here, so only a change is worth a line
        if (found != lastFound) {
            lastFound = found
            log.i("installed: ${found.joinToString { "${it.path} (${it.version ?: "doesn't run"})" }.ifEmpty { "no adb found" }}")
        }
        return found
    }

    /**
     * the newest rather than the first: an Android SDK's copy comes before Homebrew's on the `PATH`,
     * and on one Mac its adb 32 was picked over the 37 just installed. Of two the same age the first
     * wins, and one that doesn't run is only picked when none do.
     */
    actual fun resolve(configured: String?): String? {
        configured?.takeIf { it.isNotBlank() && File(it).isFile }?.let { return it }
        val found = installed()
        return (found.filter { it.version != null }.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
            ?: found.firstOrNull())?.path
    }

    /** `37.0.3-16887417` against `32.0.0-8006631`, number by number; anything not a number is 0. */
    private fun compareVersions(a: String?, b: String?): Int {
        val left = a.orEmpty().split('.', '-').map { it.toLongOrNull() ?: 0 }
        val right = b.orEmpty().split('.', '-').map { it.toLongOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val order = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (order != 0) return order
        }
        return 0
    }

    // one that failed isn't remembered: it may only have been slow, on a busy machine at launch
    private fun cachedVersion(path: String): String? {
        val file = File(path)
        val key = runCatching { file.canonicalPath }.getOrDefault(path) to file.lastModified()
        return versions[key] ?: readVersion(path)?.also { versions[key] = it }
    }

    private fun readVersion(path: String): String? = runCatching {
        val process = ProcessBuilder(path, "version").redirectErrorStream(true).start()
        // waited for before reading, so one that hangs can't hold the read; a few lines fit the pipe
        if (!process.waitFor(VERSION_MS, TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            log.w("readVersion: $path: timed out")
            return@runCatching null
        }
        val lines = process.inputStream.bufferedReader().use { it.readLines() }
        // an adb built for a newer macOS prints the loader's error, which must not pass for a version
        if (process.exitValue() != 0) {
            log.w("readVersion: $path: exited ${process.exitValue()}: ${lines.firstOrNull()}")
            return@runCatching null
        }
        // "Version 37.0.1-15733141" on the second line; a build too old for it only has the first
        lines.firstOrNull { it.startsWith("Version ") }?.removePrefix("Version ")?.trim()
            ?: lines.firstOrNull()?.substringAfterLast(' ')?.trim()
    }.onFailure { log.e("readVersion: $path: ${it.message}") }.getOrNull()

    actual suspend fun version(path: String): String? = withContext(Dispatchers.IO) { cachedVersion(path) }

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
