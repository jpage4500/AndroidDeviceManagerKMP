package com.jpage4500.devicemanager.manager

import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.util.*
import kotlinx.coroutines.*

private val log = LoggerConfig.createLogger("DropWatch")

/**
 * several devices dropping at once, written to the log as one event with where they were plugged in.
 *
 * One device going is its own cable. Forty going inside four seconds is something they share, and
 * what matters is what: on 12/26 a Mac's whole fleet dropped and never came back, and it took that
 * Mac's kernel log to learn that every phone was behind one port whose hub had stopped answering.
 *
 * Two lines an event: once the drops stop, with the hubs and what the computer itself still sees,
 * and a minute later with how many came back. If they mostly didn't, [LogManager.reportProblem]
 * sends the log.
 */
object DropWatch {
    /** fewer than this is somebody unplugging something. */
    private const val MIN_DEVICES = 3

    /** drops this close together are one event; the 12/26 one came in two waves 4 seconds apart. */
    private const val QUIET_MS = 5_000L

    /** devices that keep dropping and returning would otherwise never go quiet. */
    private const val MAX_MS = 2 * 60_000L

    private const val RECHECK_MS = 60_000L
    private const val POLL_MS = 500L

    private class Event(val startMs: Long, val online: Int) {
        /** each device as it was while connected, and when it first dropped. */
        val dropped = LinkedHashMap<String, Pair<Device, Long>>()
        var lastMs = startMs
    }

    // one at a time, so [events] and what's in them need no lock
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher.limitedParallelism(1))

    /** connection id -> the event under way on it. */
    private val events = mutableMapOf<String, Event>()

    /**
     * compare one connection's rows [before] a device list with the list itself.
     *
     * @param local the devices are on this computer's own USB, so it's worth asking the computer.
     */
    fun note(connectionId: String, before: List<Device>, after: List<Device>, local: Boolean) {
        val connected = after.filter { it.isOnline }.mapTo(HashSet()) { it.serial }
        val was = before.filter { it.isOnline }
        val dropped = was.filter { it.serial !in connected }
        if (dropped.isEmpty()) return
        val now = DateUtils.nowMs()
        scope.launch {
            val event = events.getOrPut(connectionId) {
                Event(now, was.size).also { launch { follow(connectionId, it, local) } }
            }
            dropped.forEach { if (it.serial !in event.dropped) event.dropped[it.serial] = it to now }
            event.lastMs = now
        }
    }

    private suspend fun follow(connectionId: String, event: Event, local: Boolean) {
        var host: String? = null
        while (true) {
            delay(POLL_MS)
            // asked as soon as it's clear this is more than one cable, not once it's all over
            if (host == null && event.dropped.size >= MIN_DEVICES) host = hostState(event, local)
            val now = DateUtils.nowMs()
            if (now - event.lastMs >= QUIET_MS || now - event.startMs >= MAX_MS) break
        }
        // a drop from here on is a new event
        events.remove(connectionId)
        val count = event.dropped.size
        if (count < MIN_DEVICES) return
        log.w(
            "follow: $connectionId: $count of ${maxOf(count, event.online)} devices dropped in " +
                "${seconds(event.lastMs - event.startMs)}, ${returned(connectionId, event)} back; " +
                "${where(event)}${host.orEmpty()}"
        )
        delay(RECHECK_MS)
        // disconnected on purpose meanwhile: its rows are gone, which isn't the same as not back
        if (DeviceManager.connections.value.none { it.id == connectionId }) return
        val back = returned(connectionId, event)
        val after = "$back of $count back after ${seconds(DateUtils.nowMs() - event.lastMs)}${hostState(event, local)}"
        log.w("follow: $connectionId: $after")
        // a fleet that comes back by itself is in the log for next time. another computer's devices
        // are that computer's to report, and from here a lost network looks just the same
        if (local && count - back >= MIN_DEVICES) {
            LogManager.reportProblem("$count of ${maxOf(count, event.online)} devices dropped, $after; ${where(event)}")
        }
    }

    private fun returned(connectionId: String, event: Event): Int =
        DeviceManager.devices.value.count { it.connectionId == connectionId && it.isOnline && it.serial in event.dropped }

    /** the hub they all share, then each hub with how many it lost and when its first one went. */
    private fun where(event: Event): String {
        val dropped = event.dropped.values.toList()
        val paths = dropped.mapNotNull { (device, _) -> device.usbPath }
        val shared = if (paths.size == dropped.size) UsbPath.sharedHub(paths) else null
        val hubs = dropped.groupBy { (device, _) -> place(device) }.map { (place, lost) ->
            "$place x${lost.size} at ${seconds(lost.minOf { it.second } - event.startMs)}"
        }
        return (if (shared != null) "all behind usb $shared" else "no hub in common") +
            hubs.joinToString(prefix = " [", postfix = "]")
    }

    private fun place(device: Device): String {
        val path = device.usbPath ?: return if (device.isWireless) "wireless" else "unknown"
        return UsbPath.hubOf(path) ?: "$path (no hub)"
    }

    private suspend fun hostState(event: Event, local: Boolean): String {
        if (!local) return ""
        val serials = event.dropped.values.filter { (device, _) -> !device.isWireless }.map { it.first.serial }.toSet()
        val state = UsbHost.read(serials) ?: return ""
        return listOfNotNull(
            state.attached?.let { "computer still sees $it of ${serials.size} on usb" },
            state.power?.let { "power: $it" },
        ).joinToString("") { "; $it" }
    }

    private fun seconds(ms: Long): String = "${(ms + 500) / 1000}s"
}
