package com.jpage4500.devicemanager.manager

import com.jpage4500.devicemanager.adb.*
import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.util.*

private val log = LoggerConfig.createLogger("InstallManager")

/**
 * put a local file onto devices — an APK to install, anything else to copy.
 *
 * `pm install` can only read a path **on the device**, so an APK is pushed to a scratch folder first
 * and removed afterwards. That is what `adb install` does too; it just hides it.
 *
 * Several devices at once is the point — it is how a bench of 45 gets the same build. The ids are
 * [com.jpage4500.devicemanager.data.Device.id]s, so one list can span two desks.
 */
object InstallManager {
    /** somewhere every Android version lets the shell user write and `pm` read. */
    private const val SCRATCH = "/data/local/tmp"

    /** where a plain file lands. */
    private const val DROP = "/sdcard/Download"

    /** each device is two steps of the bar: the file arriving, then `pm` installing it. */
    private const val STEPS = 2

    /** what became of one file: [label] for the status bar, [lines] one per device. */
    private class Sent(val label: String, val lines: List<String>, val ok: Boolean)

    /**
     * put each of [files] on each of [deviceIds] — an APK installs, anything else is copied.
     *
     * one bar for the lot: it fills once across every file and device, and the steps along the way
     * go through [StatusManager.progress] so History gets a start and a result rather than a line
     * per device. Failures wait for the result, whose detail has every device's outcome.
     */
    suspend fun send(deviceIds: List<String>, files: List<LocalFile>) {
        if (deviceIds.isEmpty() || files.isEmpty()) return
        val total = files.size * deviceIds.size * STEPS
        StatusManager.post(runningLabel(files[0], deviceIds), progress = 0)
        val results = files.mapIndexed { index, file ->
            val before = index * deviceIds.size * STEPS
            sendFile(deviceIds, file) { steps ->
                StatusManager.progress(runningLabel(file, deviceIds), (before + steps) * 100 / total)
            }
        }
        val sent = results.count { it.ok }
        StatusManager.post(
            label = results.singleOrNull()?.label ?: "Sent $sent of ${files.size} files to ${target(deviceIds)}",
            progress = 100,
            isError = sent < files.size,
            detail = if (results.size == 1) results[0].lines.joinToString("\n")
            else results.joinToString("\n\n") { (listOf(it.label) + it.lines).joinToString("\n") },
        )
    }

    /** one file's share of [send]. [onStep] hears how many of its steps are done. */
    private suspend fun sendFile(deviceIds: List<String>, file: LocalFile, onStep: (Int) -> Unit): Sent {
        val timer = Timer()
        val isApk = isApk(file)
        val size = Utils.bytesToDisplayString(file.size)
        val action = if (isApk) "install" else "copy"
        log.i("$action: ${file.name} ($size) on ${deviceIds.size}: ${deviceIds.joinToString { describe(it) }}")
        val bytes = readLocalFile(file.path)
        if (bytes == null) {
            log.w("$action: couldn't read ${file.path}")
            return Sent("Couldn't read ${file.name}", emptyList(), ok = false)
        }
        val lines = mutableListOf<String>()
        val failed = mutableListOf<String>()
        deviceIds.forEachIndexed { index, deviceId ->
            onStep(index * STEPS)
            val result = if (isApk) installBytes(deviceId, bytes, file.name) { onStep(index * STEPS + 1) }
            else DeviceManager.whileBusy(deviceId) { DeviceManager.pushFile(deviceId, bytes, "$DROP/${file.name}") }
            result
                .onSuccess { lines += "✅ ${DeviceManager.nameOf(deviceId)}" }
                .onFailure {
                    // the serial too: a bench is mostly the same model, and "Pixel 8a" names 17 of them
                    val reason = "${describe(deviceId)}: ${it.message}"
                    lines += "❌ $reason"
                    failed += reason
                }
        }
        val done = deviceIds.size - failed.size
        val summary = "$action: ${file.name} ($size) on $done of ${deviceIds.size} in ${timer.desc()}"
        if (failed.isEmpty()) log.i(summary) else log.w("$summary, failed: ${failed.joinToString("; ")}")
        val label = when {
            // one device has nothing to count, so there's room for the reason
            deviceIds.size == 1 && failed.isNotEmpty() -> failed[0]
            isApk -> "Installed ${file.name} on $done of ${deviceIds.size}"
            else -> "Copied ${file.name} to $done of ${deviceIds.size}"
        }
        return Sent(label, lines, ok = failed.isEmpty())
    }

    /**
     * push [bytes] to the scratch folder as [fileName], install them, and remove them again.
     *
     * One device's share of an install, and what Share Devices' `/api/install` runs for a client
     * — which is why it takes bytes rather than a local file.
     *
     * says nothing in the status bar itself: the caller has one bar for all of its devices, and the
     * commands run here each posting their own is what made it flicker between the two.
     *
     * @param onPushed the file is on the device and `pm` is about to start
     * @return a failure carrying pm's last line, or the push's error
     */
    suspend fun installBytes(
        deviceId: String,
        bytes: ByteArray,
        fileName: String,
        onPushed: () -> Unit = {},
    ): Result<Unit> = DeviceManager.whileBusy(deviceId) {
        val remote = "$SCRATCH/$fileName"
        val pushed = DeviceManager.pushFile(deviceId, bytes, remote)
        if (pushed.isFailure) return@whileBusy pushed
        onPushed()
        // 2>&1: pm writes "Error: ..." lines to stderr. the install timeout, not the 15s one a quick
        // query gets — pm doesn't answer until dexopt is done, and a big APK on a busy device can
        // take longer than that
        val ran = DeviceManager.exec(
            deviceId = deviceId,
            command = "pm install -r -d ${Utils.shellQuote(remote)} 2>&1",
            timeoutMs = AdbStream.INSTALL_MS,
        )
        DeviceManager.exec(deviceId, "rm -f ${Utils.shellQuote(remote)}")
        val output = ran.getOrElse {
            log.w("installBytes: $deviceId: ${it.message}")
            return@whileBusy Result.failure(it)
        }.trim()
        // pm prints "Success" or "Failure [REASON]"; the exit code isn't carried by exec:
        if (output.contains("Success", ignoreCase = true)) return@whileBusy Result.success(Unit)
        log.w("installBytes: $deviceId: ${output.take(200)}")
        val reason = output.lineSequence().lastOrNull { it.isNotBlank() } ?: "pm install printed nothing"
        Result.failure(IllegalStateException(reason))
    }

    private fun isApk(file: LocalFile): Boolean = file.name.endsWith(".apk", ignoreCase = true)

    /** the same words from start to finish — which device it's on is the busy mark on its row. */
    private fun runningLabel(file: LocalFile, deviceIds: List<String>): String =
        if (isApk(file)) "Installing ${file.name} on ${target(deviceIds)}"
        else "Copying ${file.name} to ${target(deviceIds)}"

    private fun target(deviceIds: List<String>): String =
        deviceIds.singleOrNull()?.let { DeviceManager.nameOf(it) } ?: "${deviceIds.size} devices"

    private fun describe(deviceId: String): String =
        "${DeviceManager.nameOf(deviceId)} (${Device.serialOf(deviceId)})"
}
