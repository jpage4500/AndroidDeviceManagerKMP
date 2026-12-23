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

    /**
     * install [file] on each of [serials].
     *
     * `-r` reinstalls over an existing copy keeping its data, which is what makes this useful for
     * iterating on a build. `-d` allows a downgrade, for the same reason.
     */
    suspend fun installApk(deviceIds: List<String>, file: LocalFile): Int {
        val bytes = readLocalFile(file.path)
        if (bytes == null) {
            StatusManager.post("Couldn't read ${file.name}", isError = true)
            return 0
        }
        var installed = 0
        val lines = mutableListOf<String>()
        deviceIds.forEachIndexed { index, deviceId ->
            val name = DeviceManager.nameOf(deviceId)
            StatusManager.post("Installing ${file.name} on $name", progress = percent(index, deviceIds.size))
            installBytes(deviceId, bytes, file.name)
                .onSuccess {
                    installed++
                    lines += "✅ $name"
                }
                .onFailure {
                    // the serial too: a bench is mostly the same model, and "Pixel 8a" names 17 of them
                    lines += "❌ $name (${Device.serialOf(deviceId)}): ${it.message}"
                    StatusManager.post("$name: ${it.message}", isError = true)
                }
        }
        StatusManager.post(
            "Installed ${file.name} on $installed of ${deviceIds.size}",
            progress = 100,
            isError = installed < deviceIds.size,
            detail = lines.joinToString("\n"),
        )
        return installed
    }

    /**
     * push [bytes] to the scratch folder as [fileName], install them, and remove them again.
     *
     * One device's share of [installApk], and what Share Devices' `/api/install` runs for a client
     * — which is why it takes bytes rather than a local file.
     *
     * @return a failure carrying pm's last line, or the push's error
     */
    suspend fun installBytes(deviceId: String, bytes: ByteArray, fileName: String): Result<Unit> {
        val remote = "$SCRATCH/$fileName"
        val pushed = DeviceManager.pushFile(deviceId, bytes, remote)
        if (pushed.isFailure) return pushed
        // 2>&1: pm writes "Error: ..." lines to stderr. the install timeout, not the 15s one a quick
        // query gets — pm doesn't answer until dexopt is done, and a big APK on a busy device can
        // take longer than that
        val ran = DeviceManager.runCommand(
            deviceId = deviceId,
            command = "pm install -r -d ${Utils.shellQuote(remote)} 2>&1",
            label = "Installing on",
            timeoutMs = AdbStream.INSTALL_MS,
        )
        DeviceManager.runCommand(deviceId, "rm -f ${Utils.shellQuote(remote)}", "Cleaning up on")
        val output = ran.getOrElse {
            log.w("installBytes: $deviceId: ${it.message}")
            return Result.failure(it)
        }.trim()
        // pm prints "Success" or "Failure [REASON]"; the exit code isn't carried by exec:
        if (output.contains("Success", ignoreCase = true)) return Result.success(Unit)
        log.w("installBytes: $deviceId: ${output.take(200)}")
        val reason = output.lineSequence().lastOrNull { it.isNotBlank() } ?: "pm install printed nothing"
        return Result.failure(IllegalStateException(reason))
    }

    /** copy [file] to each device's Download folder. */
    suspend fun copyFile(deviceIds: List<String>, file: LocalFile): Int {
        val bytes = readLocalFile(file.path) ?: return 0
        var copied = 0
        deviceIds.forEachIndexed { index, deviceId ->
            StatusManager.post(
                "Copying ${file.name} to ${DeviceManager.nameOf(deviceId)}",
                progress = percent(index, deviceIds.size),
            )
            if (DeviceManager.pushFile(deviceId, bytes, "$DROP/${file.name}").isSuccess) copied++
        }
        StatusManager.post("Copied ${file.name} to $copied of ${deviceIds.size}", progress = 100)
        return copied
    }

    /** an APK installs; anything else is copied. */
    suspend fun send(deviceIds: List<String>, files: List<LocalFile>) {
        files.forEach { file ->
            if (file.name.endsWith(".apk", ignoreCase = true)) installApk(deviceIds, file)
            else copyFile(deviceIds, file)
        }
    }

    private fun percent(index: Int, total: Int): Int =
        if (total <= 0) 0 else (index * 100) / total
}
