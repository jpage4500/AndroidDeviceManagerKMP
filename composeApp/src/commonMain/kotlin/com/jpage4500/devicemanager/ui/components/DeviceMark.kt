package com.jpage4500.devicemanager.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.manager.*
import com.jpage4500.devicemanager.resources.*
import com.jpage4500.devicemanager.ui.theme.*
import org.jetbrains.compose.resources.stringResource

/**
 * a device's mark in front of its name, the same everywhere one is drawn: the device list, the
 * pickers, the Logs and Files tabs and the menu-bar popup.
 *
 * A dot for a device on this machine, the server icon for one read through a Device Manager server,
 * both in the state colour — orange while it's [busy]. Both sit in the same square, so names line up
 * either way.
 *
 * @param hint the server's name on hover; off where the mark sits inside something with a tooltip
 *   of its own, like a tab
 */
@Composable
fun DeviceStateMark(device: Device, busy: Boolean, modifier: Modifier = Modifier, hint: Boolean = true) =
    DeviceStateMark(device.serverName, device.stateColor(busy), modifier, hint)

/** [DeviceStateMark] in a colour picked by the caller — a log tab's live, paused or stopped. */
@Composable
fun DeviceStateMark(server: String?, color: Color, modifier: Modifier = Modifier, hint: Boolean = true) {
    if (server == null) {
        Box(modifier.size(Dimens.stateIcon), contentAlignment = Alignment.Center) {
            Box(Modifier.size(Dimens.stateDot).clip(CircleShape).background(color))
        }
        return
    }
    val icon = @Composable {
        AppIcon(Res.drawable.server_mark, size = Dimens.stateIcon, tint = color, contentDescription = server)
    }
    if (hint) {
        val label = stringResource(Res.string.device_on_server)
        CellTooltip(text = { "$label $server" }, modifier = modifier.size(Dimens.stateIcon)) { icon() }
    } else {
        Box(modifier.size(Dimens.stateIcon), contentAlignment = Alignment.Center) { icon() }
    }
}

/**
 * the device's state as a colour: busy and not-ready both outrank the connection state.
 *
 * Busy is a command running on it, or anything in [DeviceActivity] — see [rememberBusy].
 */
fun Device.stateColor(busy: Boolean): Color = when {
    busy -> Colors.busy
    isOnline && !isBooted -> Colors.unauthorized
    state == DeviceState.DEVICE -> Colors.online
    state == DeviceState.UNAUTHORIZED || state == DeviceState.AUTHORIZING -> Colors.unauthorized
    state == DeviceState.OFFLINE || state == DeviceState.DETACHED -> Colors.offline
    else -> Colors.error
}

/**
 * the devices to draw orange: a command running on them, or a mirror or log stream open on them.
 *
 * One set for a whole list, collected once, rather than a flow per row — 45 rows is the case.
 */
@Composable
fun rememberBusy(): Set<String> {
    val working by DeviceManager.busy.collectAsState()
    val inUse by DeviceActivity.inUse.collectAsState()
    return remember(working, inUse) { working + inUse.keys }
}
