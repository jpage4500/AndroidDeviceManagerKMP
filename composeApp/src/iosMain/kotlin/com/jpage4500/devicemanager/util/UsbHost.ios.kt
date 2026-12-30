package com.jpage4500.devicemanager.util

// a phone's devices are on another machine's USB
actual object UsbHost {
    actual suspend fun read(serials: Set<String>): UsbHostState? = null
}
