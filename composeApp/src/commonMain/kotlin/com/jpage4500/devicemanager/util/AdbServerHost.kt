package com.jpage4500.devicemanager.util

import com.jpage4500.devicemanager.adb.*
import com.jpage4500.devicemanager.data.*

/** one adb on this machine, and what `adb version` says it is; null [version] when it wouldn't run. */
data class AdbBinary(val path: String, val version: String?)

/**
 * the `adb` program on this machine, run to start a server that isn't running.
 *
 * Desktop only, like [ScrcpyHost]: a phone has no adb to run, so [start] does nothing there. The adb
 * client itself never starts anything (see `AdbStream.openOrNull`) — this is the one place that does,
 * and only `AdbServerTransport` calls it, once each time it starts reading a loopback server.
 */
expect object AdbServerHost {
    /**
     * every adb on the extended `PATH`, in its order, each file once however many links reach it.
     * Runs any it hasn't seen before, so off the UI thread. Always empty on a phone.
     */
    fun installed(): List<AdbBinary>

    /**
     * the adb this app runs: [configured] when it's a file, else the newest of [installed]. Off the
     * UI thread, like that. Always null on a phone.
     */
    fun resolve(configured: String? = SettingsManager.getString(AppPref.ADB_PATH)): String?

    /** what `adb version` says the binary at [path] is — `37.0.1-15733141` — or null. */
    suspend fun version(path: String): String?

    /** `adb -P <port> start-server` with [resolve]'s adb; true if it exited cleanly, false if there's no adb. */
    suspend fun start(server: AdbServer): Boolean

    /**
     * the adb this app would start, when it isn't the binary at [serverPath] — two adbs on one
     * machine, such as Android Studio's own copy beside Homebrew's. null when they're the same file,
     * or there's no adb here to compare.
     */
    fun otherAdb(serverPath: String): String?
}
