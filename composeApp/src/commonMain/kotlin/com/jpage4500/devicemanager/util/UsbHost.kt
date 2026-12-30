package com.jpage4500.devicemanager.util

/** what this computer says about its own USB and power; a null is something it couldn't say. */
data class UsbHostState(
    /** how many of the serials asked about are still attached, whatever adb thinks. */
    val attached: Int?,
    /** `AC Power, 98%; charging; 0:20 remaining`, as `pmset` words it. */
    val power: String?,
)

/**
 * the computer's side of a USB connection, read past adb.
 *
 * what tells a hub that died from an adb server that went blind: both empty adb's list, but only the
 * first empties this one. Desktop only — a Mac answers both halves, Linux the first, Windows neither.
 */
expect object UsbHost {
    /** never throws; null where there's nothing to ask. */
    suspend fun read(serials: Set<String>): UsbHostState?
}
