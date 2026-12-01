package com.jpage4500.devicemanager.util

import com.jpage4500.devicemanager.manager.*
import platform.UIKit.*

// the phone is the client of Share Devices, not a server — the button doesn't appear
actual object ShareHost {
    actual val supported: Boolean = false
    actual suspend fun start(port: Int): String? = "not supported"
    actual suspend fun stop() = Unit
    actual suspend fun networks(): List<LocalNetwork> = emptyList()

    // since iOS 16 this is the generic "iPhone" without a special entitlement, not the user's name for it
    actual suspend fun hostName(): String? = UIDevice.currentDevice.name.takeIf { it.isNotBlank() }
}
