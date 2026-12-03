package com.jpage4500.devicemanager

import com.jpage4500.devicemanager.manager.*
import com.jpage4500.devicemanager.util.*

/**
 * everything that has to happen before the first window, in the order it has to happen in.
 *
 * logging first: every `private val log` in the app is built the moment its file is touched, which
 * for `main.kt` is before anything has run. they all reach whatever writer is installed here —
 * see [LoggerConfig].
 *
 * [headless] stops after the services: nobody is there to see an update toast, and [runHeadless]
 * starts the server itself, on the port and token its arguments name. it also turns toasts off,
 * before [LogManager.onAppStart] can raise one — see [ToastManager.headless].
 */
fun initApp(headless: Boolean = false) {
    LoggerConfig.initialize(DesktopLogWriter())
    ToastManager.headless = headless
    installCrashHandler()
    // before the first composable, so nothing has started polling by the time the callbacks are
    // registered — see AppLifecycle
    observeAppLifecycle()
    LogManager.onAppStart()
    if (headless) return
    UpdateManager.startBackgroundChecks()
    // a server left running is started again, so a phone that scanned it once keeps working
    ShareServer.autoStart()
}
