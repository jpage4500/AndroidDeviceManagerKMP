package com.jpage4500.devicemanager.util

import kotlinx.coroutines.*
import java.io.*
import java.util.concurrent.*

private val log = LoggerConfig.createLogger("UsbHost")

// both programs answer well inside a second; this is for a USB stack too busy failing to answer
private const val READ_MS = 5_000L

actual object UsbHost {
    actual suspend fun read(serials: Set<String>): UsbHostState? = withContext(Dispatchers.IO) {
        when {
            isMac() -> UsbHostState(macAttached(serials), macPower())
            isWindows() -> null
            else -> UsbHostState(linuxAttached(serials), null)
        }
    }

    /** ioreg rather than system_profiler, which opens every device and takes seconds over a fleet. */
    private fun macAttached(serials: Set<String>): Int? {
        val tree = output("/usr/sbin/ioreg", "-p", "IOUSB", "-l", "-w0") ?: return null
        return serials.count { tree.contains("\"$it\"") }
    }

    /**
     * `Now drawing from 'AC Power'`, then on a laptop
     * ` -InternalBattery-0 (id=123)<tab>98%; charging; 0:20 remaining present: true`.
     */
    private fun macPower(): String? {
        val text = output("/usr/bin/pmset", "-g", "batt") ?: return null
        val source = text.substringAfter('\'', "").substringBefore('\'')
        val battery = text.substringAfter('\t', "").substringBefore(" present").substringBefore('\n').trim()
        return listOf(source, battery).filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }
    }

    private fun linuxAttached(serials: Set<String>): Int? {
        val found = File("/sys/bus/usb/devices").listFiles()
            ?.mapNotNull { runCatching { File(it, "serial").readText().trim() }.getOrNull() }
            ?.toSet() ?: return null
        return serials.count { it in found }
    }

    private fun output(vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        // killing it ends the read below, which has no timeout of its own
        val killed = CompletableFuture.runAsync(
            { process.destroyForcibly() },
            CompletableFuture.delayedExecutor(READ_MS, TimeUnit.MILLISECONDS),
        )
        val text = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        killed.cancel(false)
        if (exit == 0) text else null.also { log.w("output: ${command.first()} exited $exit") }
    }.onFailure { log.w("output: ${command.first()}: ${it.message}") }.getOrNull()
}
