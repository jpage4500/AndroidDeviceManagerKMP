package com.jpage4500.devicemanager.util

import com.jpage4500.devicemanager.adb.*
import com.jpage4500.devicemanager.data.*
import java.io.File

/**
 * `PATH` as a program started from this app should see it — scripts and scrcpy both.
 *
 * an app started from the Dock or Finder gets launchd's bare `PATH`, which has no Android SDK or
 * Homebrew on it — a script that works in a terminal would fail here with "adb: not found", and
 * scrcpy, which runs adb itself, the same way.
 */
object HostPath {
    /**
     * the usual homes of adb and scrcpy that exist on this machine, most specific first.
     *
     * `~/.local/bin` leads: it's where `scripts/install-scrcpy.sh` puts the self-contained scrcpy,
     * which is installed there precisely because Homebrew's broke, so it must win over Homebrew's.
     */
    private fun extraDirs(): List<String> {
        val home = System.getProperty("user.home")
        return listOfNotNull(
            "$home/.local/bin",
            System.getenv("ANDROID_HOME")?.let { "$it/platform-tools" },
            System.getenv("ANDROID_SDK_ROOT")?.let { "$it/platform-tools" },
            "$home/Library/Android/sdk/platform-tools",
            "$home/Android/Sdk/platform-tools",
            "/opt/homebrew/bin",
            "/usr/local/bin",
        ).filter { File(it).isDirectory }
    }

    private fun currentDirs(env: Map<String, String>): List<String> {
        val key = env.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
        return env[key].orEmpty().split(File.pathSeparator).filter { it.isNotEmpty() }
    }

    /**
     * [env] with the extra directories in front of `PATH`, and [server] passed on so adb — run by
     * a script or by scrcpy — talks to the same server the device table comes from.
     */
    fun apply(env: MutableMap<String, String>, server: AdbServer?) {
        val key = env.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
        val current = currentDirs(env)
        // the adb picked in Settings, ahead of everything: a script's `adb` and scrcpy's (which reads
        // $ADB) should be the one that started the server, not whichever is first on PATH
        val picked = SettingsManager.getString(AppPref.ADB_PATH)?.takeIf { it.isNotBlank() }?.let(::File)
            ?.takeIf { it.isFile }
        val first = listOfNotNull(picked?.parent)
        env[key] = (first + extraDirs().filterNot { it in current || it in first } + current.filterNot { it in first })
            .joinToString(File.pathSeparator)
        if (picked != null) env["ADB"] = picked.path
        if (server != null && !server.isLoopback) env["ANDROID_ADB_SERVER_ADDRESS"] = server.host
        if (server != null && server.port != AdbServer.LOCAL.port) env["ANDROID_ADB_SERVER_PORT"] = server.port.toString()
    }

    /** the first [name] on the extended `PATH` (with `.exe` on Windows), or null. */
    fun find(name: String): String? {
        val fileName = if (isWindows()) "$name.exe" else name
        return (extraDirs() + currentDirs(System.getenv()))
            .map { File(it, fileName) }
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }
}
