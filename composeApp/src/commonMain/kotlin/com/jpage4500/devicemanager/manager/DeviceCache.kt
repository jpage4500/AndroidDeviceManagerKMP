package com.jpage4500.devicemanager.manager

import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * the last details read off every device, saved so they outlive the device dropping and the app
 * restarting — see [SavedDevice].
 *
 * Fed from [DeviceManager.devices] and read back by its merge, for a device that turns up already
 * not connected. Keyed by [Device.id], so two desks' `emulator-5554` stay apart.
 */
object DeviceCache {
    private val log = LoggerConfig.createLogger("DeviceCache")

    private const val FOLDER = "devices"
    private const val FILE = "devices.json"

    // a device unseen this long is forgotten, so a bench that turns over doesn't grow the file forever
    private const val KEEP_MS = 30 * 24 * 60 * 60 * 1000L

    // the battery and free space change on every refresh, so every refresh would rewrite the file;
    // waiting this long gathers a fleet's 45 answers, which land over a second or two, into one write
    private const val SAVE_DELAY_MS = 10_000L

    // read where the object is first touched — DeviceManager.start, before any tracker — so the first
    // device list can already be filled in. A few KB, as WirelessManager reads its own
    private val saved = MutableStateFlow(load())
    private var saveJob: Job? = null
    private var watching = false

    /** what was last saved for [deviceId], or null if it has never been seen connected. */
    fun lookup(deviceId: String): SavedDevice? = saved.value[deviceId]

    /**
     * keep the saved copies up to date with [devices], for the rows [include] accepts.
     *
     * collected on [scope] — one collector, so the saves it schedules never overlap.
     */
    fun watch(scope: CoroutineScope, devices: Flow<List<Device>>, include: (Device) -> Boolean) {
        if (watching) return
        watching = true
        scope.launch {
            devices.collect { list -> record(scope, list.filter(include)) }
        }
    }

    private fun record(scope: CoroutineScope, devices: List<Device>) {
        if (devices.isEmpty()) return
        val now = DateUtils.nowMs()
        var changed = false
        saved.update { old ->
            changed = false
            val next = old.toMutableMap()
            devices.forEach { device ->
                val existing = old[device.id]
                val entry = SavedDevice.from(device, existing, now) ?: return@forEach
                if (entry != existing) {
                    next[device.id] = entry
                    changed = true
                }
            }
            if (changed) next else old
        }
        if (changed && saveJob?.isActive != true) {
            saveJob = scope.launch {
                delay(SAVE_DELAY_MS)
                save()
            }
        }
    }

    private fun save() {
        val json = JsonUtils.toJson(saved.value.values.toList()) ?: return
        StorageManager.writeFile(FOLDER, FILE, json)
    }

    private fun load(): Map<String, SavedDevice> {
        val cutoff = DateUtils.nowMs() - KEEP_MS
        val all = JsonUtils.fromJson<List<SavedDevice>>(StorageManager.readFile(FOLDER, FILE)).orEmpty()
        val kept = all.filter { it.lastSeenMs >= cutoff }
        log.d("load: ${kept.size} devices, ${all.size - kept.size} expired")
        return kept.associateBy { it.id }
    }
}
