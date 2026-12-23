package com.jpage4500.devicemanager.manager

import com.jpage4500.devicemanager.adb.*
import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.resources.*
import com.jpage4500.devicemanager.transport.*
import com.jpage4500.devicemanager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private val log = LoggerConfig.createLogger("StuckWatch")

/**
 * notices a device that has stopped answering adb, and reconnects it.
 *
 * A USB device can wedge while adb still lists it as `device`: every command sent to it waits
 * forever, `adb shell echo` included, until `adb reconnect`. Seen on one Pixel 8a of 40 on hubs,
 * partway through a 23-device install: its install failed, scrcpy gave a dock icon and never a
 * window, and its details stopped updating. Reconnecting it fixed all three.
 *
 * A timeout alone doesn't mean stuck, because a `find` over a big folder is just slow. So a timeout
 * is followed by `echo`, which a working device answers at once, and only when that gets nothing
 * too is the device reconnected.
 */
object StuckWatch {
    private const val PROBE_MS = 5_000L

    /** a device that wedges again straight away isn't helped by reconnecting it every few seconds. */
    private const val COOLDOWN_MS = 2 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** devices being checked now. a stuck device times out every command sent to it, so one check each. */
    private val checking = MutableStateFlow<Set<String>>(emptySet())

    /** device id -> when it was last reconnected. */
    private val reconnected = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** pass [result], a command sent to [deviceId], through; a timeout starts a check. */
    fun <T> note(deviceId: String, result: Result<T>): Result<T> {
        if (result.isTimeout()) check(deviceId)
        return result
    }

    private fun check(deviceId: String) {
        if (deviceId in checking.getAndUpdate { it + deviceId }) return
        scope.launch {
            try {
                probe(deviceId)
            } finally {
                checking.update { it - deviceId }
            }
        }
    }

    private suspend fun probe(deviceId: String) {
        val transport = DeviceManager.connectionFor(deviceId) ?: return
        val serial = Device.serialOf(deviceId)
        val name = DeviceManager.nameOf(deviceId)
        // straight to the transport, not through DeviceManager, which would bring this back here
        val answer = transport.exec(serial, "echo ok", PROBE_MS)
        if (!answer.isTimeout()) {
            log.d("probe: $name ($serial): answered, slow rather than stuck")
            return
        }
        val now = DateUtils.nowMs()
        val last = reconnected.value[deviceId]
        if (last != null && now - last < COOLDOWN_MS) {
            log.w("probe: $name ($serial): stuck again ${(now - last) / 1000}s after a reconnect")
            ToastManager.showToast(Res.string.device_stuck, name, success = false)
            return
        }
        reconnected.update { it + (deviceId to now) }
        log.w("probe: $name ($serial): not answering adb, reconnecting")
        transport.reconnect(serial)
            .onSuccess {
                log.i("probe: $name ($serial): reconnected: $it")
                ToastManager.showToast(Res.string.device_stuck_reconnected, name)
            }
            .onFailure {
                log.w("probe: $name ($serial): couldn't reconnect: ${it.message}")
                ToastManager.showToast(Res.string.device_stuck, name, success = false)
            }
    }

    private fun Result<*>.isTimeout(): Boolean =
        (exceptionOrNull() as? AdbException)?.reason == AdbError.TIMEOUT
}
