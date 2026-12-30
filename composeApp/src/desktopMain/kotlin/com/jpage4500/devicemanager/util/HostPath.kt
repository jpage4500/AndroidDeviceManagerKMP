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
     *
     * the adb is the one this app starts the server with ([AdbServerHost.resolve]), which may run
     * each adb on the machine once, so off the UI thread.
     */
    fun apply(env: MutableMap<String, String>, server: AdbServer?) {
        val key = env.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
        val current = currentDirs(env)
        val dirs = extraDirs().filterNot { it in current } + current
        // a script's `adb` and scrcpy's (which reads $ADB) should be the one that started the
        // server, not whichever is first on PATH
        val adb = AdbServerHost.resolve()
        env[key] = (if (adb == null) dirs else withAdbFirst(dirs, File(adb).absoluteFile.parent))
            .joinToString(File.pathSeparator)
        if (adb != null) env["ADB"] = adb
        if (server != null && !server.isLoopback) env["ANDROID_ADB_SERVER_ADDRESS"] = server.host
        if (server != null && server.port != AdbServer.LOCAL.port) env["ANDROID_ADB_SERVER_PORT"] = server.port.toString()
    }

    /**
     * [dirs] with [adbDir] moved ahead of any other folder holding an adb, and no further.
     *
     * at the very front it would bring the rest of its folder along: `/usr/local/bin` there puts
     * Homebrew's scrcpy ahead of the one in `~/.local/bin`.
     */
    private fun withAdbFirst(dirs: List<String>, adbDir: String): List<String> {
        val own = dirs.indexOf(adbDir)
        val other = dirs.indexOfFirst { it != adbDir && File(it, fileName("adb")).isFile }
        return when {
            other < 0 -> if (own < 0) dirs + adbDir else dirs
            own in 0 until other -> dirs
            else -> dirs.take(other) + adbDir + dirs.drop(other).filterNot { it == adbDir }
        }
    }

    private fun fileName(name: String): String = if (isWindows()) "$name.exe" else name

    /** the first [name] on the extended `PATH` (with `.exe` on Windows), or null. */
    fun find(name: String): String? = findAll(name).firstOrNull()

    /** every [name] on the extended `PATH`, in order, leaving out a second link to the same file. */
    fun findAll(name: String): List<String> = (extraDirs() + currentDirs(System.getenv()))
        .map { File(it, fileName(name)) }
        .filter { it.isFile && it.canExecute() }
        .distinctBy { file -> runCatching { file.canonicalPath }.getOrDefault(file.absolutePath) }
        .map { it.absolutePath }
}
