package com.jpage4500.devicemanager.manager

import kotlinx.coroutines.flow.*

/**
 * which devices something is holding open right now: a mirror (built-in or scrcpy) or a log stream.
 *
 * What turns a device's mark orange everywhere it's drawn — the device list and grid, the pickers,
 * the Logs and Files tabs, the menu-bar popup. A count per device rather than a set, because one
 * device can be mirrored and logged at once and closing one mustn't clear the other.
 *
 * [begin] and [end] come from coroutines and from scrcpy's exit thread alike; `update` is a
 * compare-and-set, so neither loses the other's change.
 */
object DeviceActivity {
    private val _inUse = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** device id -> how many things have it open; a device with nothing open isn't in it. */
    val inUse: StateFlow<Map<String, Int>> = _inUse.asStateFlow()

    fun begin(deviceId: String) {
        _inUse.update { it + (deviceId to (it[deviceId] ?: 0) + 1) }
    }

    fun end(deviceId: String) {
        _inUse.update { map ->
            val left = (map[deviceId] ?: 0) - 1
            if (left > 0) map + (deviceId to left) else map - deviceId
        }
    }
}
