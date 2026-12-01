package com.jpage4500.devicemanager.util

import android.os.*
import android.provider.Settings
import com.jpage4500.devicemanager.manager.*

// the phone is the client of Share Devices, not a server — the button doesn't appear
actual object ShareHost {
    actual val supported: Boolean = false
    actual suspend fun start(port: Int): String? = "not supported"
    actual suspend fun stop() = Unit
    actual suspend fun networks(): List<LocalNetwork> = emptyList()

    // the name set in Settings > About phone ("Joe's Pixel"), else the model
    actual suspend fun hostName(): String? =
        runCatching { Settings.Global.getString(AndroidContextProvider.context.contentResolver, "device_name") }
            .getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL?.takeIf { it.isNotBlank() }
}
