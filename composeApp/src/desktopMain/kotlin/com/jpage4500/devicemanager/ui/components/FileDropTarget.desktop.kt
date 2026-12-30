package com.jpage4500.devicemanager.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.draganddrop.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draganddrop.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.platform.*
import com.jpage4500.devicemanager.util.*
import java.awt.Desktop
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.*
import java.io.File
import javax.swing.SwingUtilities

private val log = LoggerConfig.createLogger("FileDropTarget")

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
actual fun Modifier.fileDropTarget(
    enabled: Boolean,
    onDragChanged: (Boolean) -> Unit,
    onDrop: (List<LocalFile>) -> Unit,
    onMove: (Offset) -> Unit,
): Modifier {
    // read inside the callbacks without re-keying the modifier: `enabled` flips as the selection
    // changes, and re-keying mid-drag would cancel it
    val enabledNow by rememberUpdatedState(enabled)
    val onDropNow by rememberUpdatedState(onDrop)
    val onDragNow by rememberUpdatedState(onDragChanged)
    val onMoveNow by rememberUpdatedState(onMove)
    val density = LocalDensity.current.density

    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                event.rootPosition(density)?.let(onMoveNow)
                onDragNow(true)
            }

            override fun onMoved(event: DragAndDropEvent) {
                event.rootPosition(density)?.let(onMoveNow)
            }
            override fun onExited(event: DragAndDropEvent) = onDragNow(false)
            override fun onEnded(event: DragAndDropEvent) = onDragNow(false)

            override fun onDrop(event: DragAndDropEvent): Boolean {
                onDragNow(false)
                if (!enabledNow) return false
                val files = event.filesOrEmpty()
                if (files.isEmpty()) return false
                log.d("onDrop: ${files.size} file(s): ${files.joinToString { "${it.name} (${Utils.bytesToDisplayString(it.size)})" }}")
                event.bringWindowToFront()
                onDropNow(files)
                return true
            }
        }
    }

    return dragAndDropTarget(
        // only a file drag is ours; text dragged from another app has to fall through
        shouldStartDragAndDrop = { event -> enabledNow && event.hasFiles() },
        target = target,
    )
}

/**
 * where the drag is, in root pixels.
 *
 * Compose's own `positionInRoot` is internal, so this is the same sum it does: the AWT point, which
 * is relative to the window's content and in points, times the window's density.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.rootPosition(density: Float): Offset? {
    val point = when (val native = nativeEvent) {
        is DropTargetDragEvent -> native.location
        is DropTargetDropEvent -> native.location
        else -> return null
    }
    return Offset(point.x * density, point.y * density)
}

/**
 * the window dropped on, in front and focused.
 *
 * a drop doesn't activate the app it lands in: the one dragged from stays in front, and a dialog
 * asking about the files opens behind it. `toFront` alone only orders the window within this app on
 * macOS, so the app is asked forward too — `false` for just this window, not every open mirror.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.bringWindowToFront() {
    val drop = nativeEvent as? DropTargetDropEvent ?: return
    val window = SwingUtilities.getWindowAncestor(drop.dropTargetContext.component)
        ?: drop.dropTargetContext.component as? Window
        ?: return
    // once the drop itself has been answered
    SwingUtilities.invokeLater {
        runCatching {
            window.toFront()
            window.requestFocus()
            if (Desktop.isDesktopSupported()) {
                val desktop = Desktop.getDesktop()
                // macOS only; elsewhere toFront is all there is
                if (desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) desktop.requestForeground(false)
            }
        }.onFailure { log.e("bringWindowToFront: ${it.message}") }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.hasFiles(): Boolean =
    runCatching { awtTransferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) }.getOrDefault(false)

@OptIn(ExperimentalComposeUiApi::class)
@Suppress("UNCHECKED_CAST")
private fun DragAndDropEvent.filesOrEmpty(): List<LocalFile> = runCatching {
    val transferable = awtTransferable
    if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return emptyList()
    (transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>)
        .filter { it.isFile }
        .map { LocalFile(it.absolutePath, it.name, it.length()) }
}.getOrDefault(emptyList())
