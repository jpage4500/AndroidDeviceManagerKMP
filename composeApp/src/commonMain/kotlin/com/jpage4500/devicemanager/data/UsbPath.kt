package com.jpage4500.devicemanager.data

/**
 * where on the USB tree a device is plugged in, written `bus-port.port.port`: `20-3.1.2.4` is port 4
 * of the hub on port 2 of the hub on port 1 of the hub plugged into the computer's port 3.
 *
 * the way Linux and libusb write it. A Mac's own form is a number, whose hex is what its kernel log
 * prints after an `@`: `14312400` is bus 0x14 (20), then one digit a port.
 */
object UsbPath {
    private val PORTS = Regex("""\d+-\d+(\.\d+)*""")

    /** adb's `usb:` field — `20-3.1.2.4`, or `338764800X` from a Mac — as a path, or null. */
    fun parse(field: String?): String? {
        if (field == null) return null
        if (PORTS.matches(field)) return field
        if (!field.endsWith('X')) return null
        val location = field.dropLast(1).toLongOrNull()?.takeIf { it in 0x01000000L..0xffffffffL } ?: return null
        val hex = location.toString(16).padStart(8, '0')
        val ports = hex.drop(2).trimEnd('0')
        if (ports.isEmpty()) return null
        return "${hex.take(2).toInt(16)}-${ports.map { it.digitToInt(16) }.joinToString(".")}"
    }

    /** the hub [path] is plugged into, itself a path; null when it's straight into the computer. */
    fun hubOf(path: String): String? = path.substringBeforeLast('.', "").ifEmpty { null }

    /** the furthest hub down the tree that every one of [paths] is behind, or null if there's none. */
    fun sharedHub(paths: List<String>): String? {
        val hubs = paths.map { hubOf(it)?.split('.') ?: return null }
        val shared = hubs.reduceOrNull { a, b -> a.zip(b).takeWhile { (x, y) -> x == y }.map { it.first } }
        return shared?.takeIf { it.isNotEmpty() }?.joinToString(".")
    }
}
