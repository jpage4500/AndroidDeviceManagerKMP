package com.jpage4500.devicemanager.util

import com.jpage4500.devicemanager.adb.*

// a phone has no adb to run
actual object AdbServerHost {
    actual fun installed(): List<AdbBinary> = emptyList()

    actual fun resolve(configured: String?): String? = null

    actual suspend fun version(path: String): String? = null

    actual suspend fun start(server: AdbServer): Boolean = false

    actual fun otherAdb(serverPath: String): String? = null
}
