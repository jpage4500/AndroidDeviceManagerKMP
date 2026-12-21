package com.jpage4500.devicemanager.data

import kotlinx.serialization.*

/**
 * what this app last knew about a device, kept on disk so a device that drops out of `adb devices`
 * — or was already unauthorized when the app started — still has a name.
 *
 * adb says nothing but the serial for a device that isn't connected: no model, nothing a getprop
 * would give. Without this, a phone on a 45-device bench that went unauthorized overnight is a bare
 * serial in the morning. See [com.jpage4500.devicemanager.manager.DeviceCache].
 */
@Serializable
data class SavedDevice(
    /** [Device.id] — the connection and the serial, since a serial alone isn't unique. */
    val id: String,
    /** the last time this device was heard from while connected. */
    val lastSeenMs: Long,
    val model: String? = null,
    val product: String? = null,
    val deviceName: String? = null,
    val nickname: String? = null,
    val os: String? = null,
    val sdk: String? = null,
    val carrier: String? = null,
    val timezone: String? = null,
    val phone: String? = null,
    val imei: String? = null,
    val batteryLevel: Int? = null,
    val hasBattery: Boolean = true,
    val freeSpace: Long? = null,
    val totalSpace: Long? = null,
    val customProperties: Map<String, String> = emptyMap(),
    val customValues: Map<String, String> = emptyMap(),
) {
    /**
     * [device] — a row adb listed without its details — with what was saved filled in behind it.
     *
     * Only the gaps: anything the list itself said wins. No power status or boot time, since a
     * charging icon or an uptime on a device nobody can reach would read as current.
     */
    fun fill(device: Device): Device = device.copy(
        model = device.model ?: model,
        product = device.product ?: product,
        deviceName = device.deviceName ?: deviceName,
        nickname = device.nickname ?: nickname,
        os = device.os ?: os,
        sdk = device.sdk ?: sdk,
        carrier = device.carrier ?: carrier,
        timezone = device.timezone ?: timezone,
        phone = device.phone ?: phone,
        imei = device.imei ?: imei,
        batteryLevel = device.batteryLevel ?: batteryLevel?.takeIf { hasBattery },
        hasBattery = hasBattery,
        freeSpace = device.freeSpace ?: freeSpace,
        totalSpace = device.totalSpace ?: totalSpace,
        customProperties = device.customProperties.ifEmpty { customProperties },
        customValues = device.customValues.ifEmpty { customValues },
        lastConnectedMs = device.lastConnectedMs ?: lastSeenMs,
    )

    companion object {
        /**
         * [device] as it should be saved, or [existing] unchanged when there is nothing new.
         *
         * a connected device's fixed half is only taken once it has been read ([Device.os] set):
         * the list's first frame carries a model and nothing else, and saving that would blank
         * what an earlier session learned the moment the device was plugged in again.
         */
        fun from(device: Device, existing: SavedDevice?, nowMs: Long): SavedDevice? {
            val seenMs = when {
                device.isOnline -> device.lastUpdateMs ?: existing?.lastSeenMs ?: nowMs
                // never seen connected, by this session or an earlier one: nothing worth keeping
                else -> device.lastConnectedMs ?: return existing
            }
            val fixed = device.os != null || existing == null
            return SavedDevice(
                id = device.id,
                lastSeenMs = seenMs,
                model = device.model ?: existing?.model,
                product = device.product ?: existing?.product,
                deviceName = device.deviceName ?: existing?.deviceName,
                nickname = if (fixed) device.nickname else existing?.nickname,
                os = if (fixed) device.os else existing?.os,
                sdk = if (fixed) device.sdk else existing?.sdk,
                carrier = if (fixed) device.carrier else existing?.carrier,
                timezone = if (fixed) device.timezone else existing?.timezone,
                phone = if (fixed) device.phone else existing?.phone,
                imei = if (fixed) device.imei else existing?.imei,
                batteryLevel = device.batteryLevel ?: existing?.batteryLevel,
                hasBattery = device.hasBattery,
                freeSpace = device.freeSpace ?: existing?.freeSpace,
                totalSpace = device.totalSpace ?: existing?.totalSpace,
                customProperties = if (fixed) device.customProperties else existing?.customProperties.orEmpty(),
                customValues = if (fixed) device.customValues else existing?.customValues.orEmpty(),
            )
        }
    }
}
