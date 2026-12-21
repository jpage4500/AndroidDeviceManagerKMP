package com.jpage4500.devicemanager.ui.screen

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.manager.*
import com.jpage4500.devicemanager.resources.*
import com.jpage4500.devicemanager.ui.components.*
import com.jpage4500.devicemanager.ui.theme.*
import com.jpage4500.devicemanager.util.*
import kotlinx.coroutines.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * one device's filesystem: the Files page's tab.
 *
 * Ported from the Swing app's `ExploreScreen`, on the same [DataTable] the device list and the log
 * viewer use — which is the whole reason that component is generic. Laid out as docs/REDESIGN.md
 * draws it: the path row joined to the tab, places down the left, a selection bar over the table.
 *
 * Downloads land in the app's own `downloads` folder rather than behind a native save dialog: a file
 * chooser is an `expect`/`actual` per platform, and every download here is one someone is about to
 * look at anyway. The status bar links to the folder.
 */
@Composable
fun ExploreScreen(
    deviceId: String,
    modifier: Modifier = Modifier,
    /** a browser someone else keeps — a Files tab, so its folder survives another tab being opened. */
    owned: FileBrowser? = null,
) {
    val browser = owned ?: remember(deviceId) { FileBrowser(deviceId) }
    val scope = rememberCoroutineScope()
    val path by browser.path.collectAsState()
    val files by browser.files.collectAsState()
    val loading by browser.loading.collectAsState()
    val error by browser.error.collectAsState()
    val missing by browser.missing.collectAsState()
    val denied by browser.denied.collectAsState()
    val sort by browser.sort.collectAsState()
    val query by browser.query.collectAsState()
    val widths by FileTableState.widths.collectAsState()
    val bookmarks by FileBookmarks.paths.collectAsState()
    val showHidden by SettingsManager.getBoolAsState(AppPref.FILES_SHOW_HIDDEN)
    val folderSizes by SettingsManager.getBoolAsState(AppPref.FILES_FOLDER_SIZES)
    val sizing by browser.sizing.collectAsState()
    val view by browser.view.collectAsState()
    val analyzer = browser.storage
    val report by analyzer.report.collectAsState()
    val apps = remember(deviceId) { AppsViewState() }
    // the Storage view's Review and Free up space…: which kinds of cleanup the dialog lists
    var cleanup by remember { mutableStateOf<Set<Cleanup>?>(null) }
    val copyToClipboard = rememberClipboardCopy()
    val cellTooltip: (DeviceFile, FileColumn, Boolean) -> String? = { file, column, clipped ->
        column.text(file)?.takeIf { clipped }
    }

    var selection by remember { mutableStateOf(TableSelection<Any?>()) }
    val filterFocus = remember { FocusRequester() }
    var input by remember { mutableStateOf<InputRequest?>(null) }
    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    var dropping by remember { mutableStateOf(false) }
    val devices by DeviceManager.devices.collectAsState()
    val deviceName = devices.firstOrNull { it.id == deviceId }?.displayName ?: deviceId
    // `pm archive` is Android 15's
    val canArchive = (devices.firstOrNull { it.id == deviceId }?.sdk?.toIntOrNull() ?: 0) >= ARCHIVE_SDK

    // dialog titles are resolved here rather than in the click handlers: a string resource can only
    // be read while composing
    val newFolderTitle = stringResource(Res.string.files_new_folder)
    val deleteTitle = stringResource(Res.string.files_delete_title)
    val renameTitle = stringResource(Res.string.files_rename)
    val uploadTitle = stringResource(Res.string.files_upload_title)
    val trashTitle = stringResource(Res.string.cleanup_trash_title)
    val trashFiles = analyzer.found.collectAsState().value[Cleanup.TRASH].orEmpty()
    val trashMessage = stringResource(Res.string.cleanup_trash_msg, trashFiles.size, Utils.bytesToDisplayString(trashFiles.sumOf { it.bytes }))
    val cachesTitle = stringResource(Res.string.cleanup_caches_title)
    val cachesMessage = stringResource(Res.string.cleanup_caches_msg)
    val uninstallTitle = stringResource(Res.string.apps_uninstall_title)
    val uninstallSystem = stringResource(Res.string.apps_uninstall_system)
    val clearDataTitle = stringResource(Res.string.apps_clear_data_title)
    val clearDataMessage = stringResource(Res.string.apps_clear_data_msg, APP_PLACEHOLDER)

    val sorted = remember(files, sort, showHidden, query) { browser.sorted(browser.visible(files, showHidden, query)) }
    val selected = remember(selection, files) { files.filter { it.path in selection.keys } }

    // the path bar while a path is typed into it, and the folders that could finish what's typed
    val edit = remember(deviceId) { PathEdit() }
    val suggestions = edit.suggestions(showHidden)

    LaunchedEffect(deviceId) { browser.start(scope) }
    // a selection belongs to the folder it was made in, and a path half-typed to the one it began in
    LaunchedEffect(path) {
        selection = TableSelection()
        edit.end()
    }
    // the first look at Storage or Apps reads them; after that they're kept until Rescan
    LaunchedEffect(view) {
        edit.end()
        if (view != FilesView.FOLDER) analyzer.start(scope)
    }
    // the parent only changes when a `/` is typed or deleted, so this lists once per folder, not per key
    val typedParent = edit.parent
    LaunchedEffect(edit.editing, typedParent) {
        if (edit.editing) edit.list(typedParent, browser::folders)
    }

    fun refresh() = browser.refresh(scope)

    /** a folder, from Places, the crumbs or the Storage view — leaving Storage or Apps if they're up. */
    fun goTo(target: String) = browser.go(scope, target)

    /** what was typed into the path bar — taken from the root, since there's nothing else it could be relative to. */
    fun goToTyped(typed: String) {
        edit.end()
        val target = typed.trim()
        if (target.isNotEmpty()) goTo(if (target.startsWith('/')) target else "/$target")
    }

    val appActions = remember(analyzer, scope) { AppActions(analyzer, scope) { apps.selection = TableSelection() } }
    val selectedApps = remember(apps.selection, report) { report?.apps.orEmpty().filter { it.packageName in apps.selection.keys } }

    fun emptyTrash() {
        confirm = ConfirmRequest(trashTitle, trashMessage) {
            scope.launch {
                analyzer.emptyTrash(analyzer.found.value[Cleanup.TRASH].orEmpty())
                analyzer.refreshSpace()
            }
        }
    }

    fun trimCaches() {
        confirm = ConfirmRequest(cachesTitle, cachesMessage) {
            scope.launch {
                analyzer.trimCaches().onSuccess { analyzer.cachesTrimmed() }
                analyzer.refreshSpace()
            }
        }
    }

    fun uninstall(targets: List<AppStorage>) {
        if (targets.isEmpty()) return
        val names = targets.joinToString("\n") { it.packageName }
        val message = if (targets.any { it.system }) "$names\n\n$uninstallSystem" else names
        confirm = ConfirmRequest(uninstallTitle, message) { appActions.uninstall(targets) }
    }

    fun clearData(app: AppStorage) {
        confirm = ConfirmRequest(clearDataTitle, clearDataMessage.replace(APP_PLACEHOLDER, app.packageName)) { appActions.clearData(app) }
    }

    fun openFolder(file: DeviceFile) {
        if (file.isDirectory || file.isSymlink) browser.open(scope, file.path)
    }

    /** a folder opens in place; a file is pulled and handed to whatever this machine opens it with. */
    fun activate(file: DeviceFile) {
        if (file.isDirectory || file.isSymlink) {
            openFolder(file)
        } else {
            scope.launch { browser.download(file).onSuccess { openLocalFile(it) } }
        }
    }

    /** the files as one transfer, then each folder with everything in it. */
    fun download(targets: List<DeviceFile>) {
        scope.launch {
            val (folders, files) = targets.partition { it.isDirectory }
            browser.download(files)
            folders.forEach { browser.downloadFolder(it) }
        }
    }

    fun upload(local: List<LocalFile>) {
        if (local.isEmpty()) return
        scope.launch {
            if (browser.upload(local) > 0) refresh()
        }
    }

    fun rename(file: DeviceFile) {
        input = InputRequest(renameTitle, file.name) { name ->
            if (name.isNotBlank() && name != file.name) scope.launch { browser.rename(file, name.trim()); refresh() }
        }
    }

    fun delete(targets: List<DeviceFile>) {
        confirm = ConfirmRequest(deleteTitle, targets.joinToString("\n") { it.name }) {
            scope.launch { browser.delete(targets); refresh() }
        }
    }

    Column(
        modifier
            .fillMaxSize()
            // previewed, so the table's own key handling doesn't claim them
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !(event.isMetaPressed || event.isCtrlPressed)) {
                    return@onPreviewKeyEvent false
                }
                when {
                    // ⌘F: into the filter box
                    event.key == Key.F -> runCatching { filterFocus.requestFocus() }
                    // ⌘L, as a browser's address bar has it, and ⇧⌘G, as Finder's Go to Folder
                    view == FilesView.FOLDER && (event.key == Key.L || (event.key == Key.G && event.isShiftPressed)) ->
                        edit.begin(path)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
    ) {
        // the folder's toolbar and the selection bar are one card, hanging off the open tab
        Column(
            Modifier
                .padding(horizontal = Dimens.pageGutter)
                .fillMaxWidth()
                .joinedCard(Colors.toolbarBg, Colors.sidebarBorder, Dimens.cardCorner, Dimens.hairline)
                .padding(start = Dimens.gap, end = Dimens.gap, top = Dimens.gap, bottom = Dimens.gap),
            verticalArrangement = Arrangement.spacedBy(Dimens.gap),
        ) {
            when (view) {
                FilesView.STORAGE -> StorageRow(analyzer, onRescan = { analyzer.rescan(scope) }, onFreeUp = { cleanup = Cleanup.entries.toSet() })
                FilesView.APPS -> {
                    AppsRow(analyzer, apps, onTrimCaches = ::trimCaches)
                    AppsSelectionBar(selectedApps, canArchive, appActions, onUninstall = ::uninstall) { apps.selection = TableSelection() }
                }
                FilesView.FOLDER -> {
                    FolderToolbar(
                        loading = loading,
                        query = query,
                        showHidden = showHidden,
                        folderSizes = folderSizes,
                        onFolderSizes = { browser.setFolderSizes(scope, !folderSizes) },
                        onQuery = browser::setQuery,
                        filterFocus = filterFocus,
                        onHidden = { SettingsManager.setBoolean(AppPref.FILES_SHOW_HIDDEN, !showHidden) },
                        onRefresh = ::refresh,
                        onNewFolder = {
                            input = InputRequest(newFolderTitle, "") { name ->
                                if (name.isNotBlank()) scope.launch { browser.newFolder(name); refresh() }
                            }
                        },
                        onUpload = { scope.launch { upload(pickLocalFiles(uploadTitle)) } },
                    )

                    val one = selected.singleOrNull()
                    val plain = selected.filterNot { it.isDirectory }
                    val apks = selected.filter { it.isApk }
                    SelectionBarFrame(
                        count = selected.size,
                        hint = stringResource(Res.string.files_hint),
                        onClear = { selection = TableSelection() },
                        // a folder counts only once Folder sizes has measured it — what `ls` says of
                        // a folder is the folder itself, not what's in it
                        label = stringResource(
                            Res.string.files_selected_size,
                            selected.size,
                            Utils.bytesToDisplayString(plain.sumOf { it.size } + selected.sumOf { if (it.isDirectory) it.treeSize ?: 0 else 0 }),
                        ),
                        outlined = false,
                        modifier = Modifier.height(Dimens.controlHeight + Dimens.hairline * 4),
                    ) {
                        BarAction(Res.drawable.download, stringResource(Res.string.files_download), selected.isNotEmpty()) {
                            download(selected)
                        }
                        if (apks.isNotEmpty()) {
                            // one after another: each is a copy and a `pm install` on the same device
                            BarAction(Res.drawable.file_apk, stringResource(Res.string.files_install), true) {
                                scope.launch { apks.forEach { browser.install(it) } }
                            }
                        }
                        if (one != null) {
                            BarAction(Res.drawable.edit, stringResource(Res.string.files_rename), true) { rename(one) }
                        }
                        BarAction(Res.drawable.copy, stringResource(Res.string.files_copy_path), true) {
                            copyToClipboard(selected.joinToString("\n") { it.path })
                        }
                        BarAction(Res.drawable.delete, stringResource(Res.string.files_delete), true, danger = true) { delete(selected) }
                    }
                }
            }
        }

        Row(
            Modifier.weight(1f).padding(start = Dimens.pageGutter, end = Dimens.pageGutter, top = Dimens.rowPadding),
            horizontalArrangement = Arrangement.spacedBy(Dimens.rowPadding),
        ) {
            Places(
                deviceId = deviceId,
                path = path,
                view = view,
                bookmarks = bookmarks,
                onOpen = ::goTo,
                onView = browser::show,
                onRemoveBookmark = FileBookmarks::toggle,
            )

            if (view == FilesView.STORAGE) {
                StoragePane(
                    analyzer = analyzer,
                    onOpenFolder = ::goTo,
                    onApps = { filter ->
                        apps.filter = filter
                        apps.selection = TableSelection()
                        browser.show(FilesView.APPS)
                    },
                    onReview = { cleanup = it },
                    onEmptyTrash = ::emptyTrash,
                    onTrimCaches = ::trimCaches,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            } else {
                val cardShape = RoundedCornerShape(Dimens.cardCorner)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(cardShape)
                        .background(Colors.listBg)
                        .border(Dimens.hairline, Colors.sidebarBorder, cardShape)
                        // anything dropped here goes into the folder on screen — an APK included;
                        // installing one is a button once it's there
                        .fileDropTarget(
                            enabled = view == FilesView.FOLDER && error == null && !denied,
                            onDragChanged = { dropping = it },
                            onDrop = ::upload,
                        )
                ) {
                    // a folder's path heads the table, as a file manager's does; Apps has none
                    val pathBar = view == FilesView.FOLDER
                    Box(Modifier.fillMaxSize().padding(top = if (pathBar) Dimens.pathBarHeight + Dimens.hairline else 0.dp)) {
                        if (view == FilesView.APPS) {
                            AppsPane(
                                analyzer = analyzer,
                                state = apps,
                                canArchive = canArchive,
                                actions = appActions,
                                onUninstall = ::uninstall,
                                onClearData = ::clearData,
                                onShowFiles = ::goTo,
                            )
                        } else {
                            when {
                                error != null -> EmptyState(stringResource(Res.string.files_error), error.orEmpty())
                                missing -> EmptyState(
                                    stringResource(Res.string.files_missing),
                                    stringResource(Res.string.files_missing_msg, path, deviceName),
                                    // the usual way here is a bookmark from another device, so offer to drop it
                                    action = if (path in bookmarks) ({
                                        OutlinedAction(
                                            stringResource(Res.string.files_bookmark_remove),
                                            icon = Res.drawable.bookmark,
                                            onClick = { FileBookmarks.toggle(path) },
                                        )
                                    }) else null,
                                )
                                denied -> EmptyState(
                                    stringResource(Res.string.files_denied),
                                    stringResource(Res.string.files_denied_msg, path, deviceName),
                                )
                                sorted.isEmpty() && !loading ->
                                    EmptyState(stringResource(Res.string.files_empty), stringResource(Res.string.files_empty_msg))
                                else -> DataTable(
                                    // ⌘⌫ (Ctrl+Backspace) or Delete asks to delete the selection, as Finder does.
                                    // caught here as it bubbles up: the table lets command keys it doesn't claim
                                    // through, and Delete has no character for its type-ahead
                                    modifier = Modifier.onKeyEvent { event ->
                                        val meta = event.isMetaPressed || event.isCtrlPressed
                                        val asks = event.type == KeyEventType.KeyDown && selected.isNotEmpty() &&
                                            ((event.key == Key.Backspace && meta) || event.key == Key.Delete)
                                        if (asks) delete(selected)
                                        asks
                                    },
                                    rows = sorted,
                                    columns = FileColumn.entries,
                                    widths = FileColumn.entries.associateWith { widths[it] ?: it.defaultWidth.dp },
                                    sortedBy = sort.first,
                                    sortAscending = sort.second,
                                    selection = selection,
                                    rowKey = { it.path },
                                    header = { it.label },
                                    rowHeight = Dimens.tableRowHeight,
                                    // the columns always span the pane: a file list wider than its window hides
                                    // Size and Modified off to the right, behind a scroll nobody thinks to try
                                    fitColumns = true,
                                    typeAheadText = { it.name },
                                    onSelectionChange = { selection = it },
                                    onSort = { browser.sortBy(it) },
                                    onResize = { column, width -> FileTableState.resize(column, width) },
                                    // a folder is never downloaded by a double-click: it could be the whole of DCIM
                                    onActivate = ::activate,
                                    // a path is the value most likely not to fit here, and the only thing worth
                                    // saying about a cell that does fit is nothing
                                    tooltip = cellTooltip,
                                    rowMenu = { file, _ ->
                                        if (file.isDirectory) {
                                            Item(stringResource(Res.string.files_open)) { openFolder(file) }
                                            Item(stringResource(Res.string.files_download)) { download(listOf(file)) }
                                            Item(
                                                stringResource(
                                                    if (file.path in bookmarks) Res.string.files_bookmark_remove else Res.string.files_bookmark
                                                )
                                            ) { FileBookmarks.toggle(file.path) }
                                            Separator()
                                        } else {
                                            Item(stringResource(Res.string.files_download)) {
                                                scope.launch { browser.download(file) }
                                            }
                                            if (file.isApk) {
                                                Item(stringResource(Res.string.files_install)) { scope.launch { browser.install(file) } }
                                            }
                                        }
                                        Item(stringResource(Res.string.files_copy_name)) { copyToClipboard(file.name) }
                                        Item(stringResource(Res.string.files_copy_path)) { copyToClipboard(file.path) }
                                        Item(stringResource(Res.string.files_rename)) { rename(file) }
                                        Separator()
                                        Item(stringResource(Res.string.files_delete)) { delete(listOf(file)) }
                                    },
                                ) { file, column ->
                                    FileCell(file, column, listable = browser.listable(file))
                                }
                            }
                            if (loading) {
                                LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                            }
                            if (dropping) {
                                DropOverlay(path = path, device = deviceName, modifier = Modifier.matchParentSize())
                            }
                        }
                    }
                    if (pathBar) {
                        Column(Modifier.fillMaxWidth()) {
                            PathBar(
                                path = path,
                                edit = edit,
                                suggestions = suggestions,
                                bookmarked = path in bookmarks,
                                onOpen = ::goTo,
                                onGo = ::goToTyped,
                                onUp = { browser.up(scope) },
                                onCopyPath = { copyToClipboard(path) },
                                onBookmark = { FileBookmarks.toggle(path) },
                            )
                            Box(Modifier.fillMaxWidth().height(Dimens.hairline).background(Colors.sidebarBorder))
                        }
                        // last, so it lies over the table rather than under it
                        if (edit.editing && suggestions.isNotEmpty()) {
                            PathSuggestions(
                                edit = edit,
                                suggestions = suggestions,
                                onGo = ::goToTyped,
                                // under the field: past Up on the left, short of Copy Path and the bookmark on the right
                                modifier = Modifier.padding(
                                    top = Dimens.pathBarHeight - Dimens.liveDot + Dimens.hairline * 2,
                                    start = Dimens.liveDot * 2 + Dimens.pathFieldHeight,
                                    end = Dimens.liveDot * 3 + Dimens.pathFieldHeight * 2,
                                ),
                            )
                        }
                    }
                }
            }
        }

        val appRows = remember(report, apps.filter, apps.query) { apps.visible(analyzer, report).size }
        val summary = when (view) {
            FilesView.FOLDER -> {
                val count = if (selected.isNotEmpty()) stringResource(Res.string.files_count_selected, sorted.size, selected.size)
                else stringResource(Res.string.files_count, sorted.size)
                val measuring = sizing?.let { (done, of) -> stringResource(Res.string.files_sizing, done, of) }
                listOfNotNull(count, measuring).joinToString("  ·  ")
            }
            FilesView.APPS -> if (selectedApps.isNotEmpty()) stringResource(Res.string.apps_count_selected, appRows, selectedApps.size)
            else stringResource(Res.string.apps_count, appRows)
            FilesView.STORAGE -> ""
        }
        ExploreStatusBar(summary = summary)
    }

    InputDialog(input) { input = null }
    ConfirmDialog(confirm) { confirm = null }
    cleanup?.let { kinds ->
        CleanupDialog(analyzer, kinds, deviceName, scope, onDismiss = { cleanup = null })
    }
}

// `pm archive` arrived in Android 15
private const val ARCHIVE_SDK = 35

// the slot in a formatted string filled with a package name outside composition
private const val APP_PLACEHOLDER = "\u0000app\u0000"

private val DeviceFile.isApk: Boolean get() = !isDirectory && name.endsWith(".apk", ignoreCase = true)

private val DeviceFile.extension: String get() = name.substringAfterLast('.', "").lowercase()

private val IMAGES = setOf("png", "jpg", "jpeg", "webp", "gif", "heic")
private val VIDEOS = setOf("mp4", "mkv", "webm", "3gp", "mov")

/** the name cell carries the icon; everything else is text. */
@Composable
private fun FileCell(file: DeviceFile, column: FileColumn, listable: Boolean) {
    if (column != FileColumn.NAME) {
        TableText(column.text(file))
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(
            res = when {
                file.isSymlink && file.isDirectory -> Res.drawable.folder_link_outline
                file.isDirectory && !listable -> Res.drawable.folder_readonly_outline
                file.isDirectory -> Res.drawable.folder_outline
                file.isSymlink -> Res.drawable.file_link
                file.isApk -> Res.drawable.file_apk
                file.extension in IMAGES -> Res.drawable.screenshot
                file.extension in VIDEOS -> Res.drawable.screen_record
                file.extension == "json" -> Res.drawable.file_json
                file.extension == "xml" -> Res.drawable.file_xml
                else -> Res.drawable.file
            },
            size = Dimens.icon,
            tint = when {
                file.isDirectory && !listable -> Colors.secondaryText
                file.isDirectory -> Colors.accent
                file.isApk -> Colors.tabAccent
                else -> Colors.secondaryText
            },
        )
        Spacer(Modifier.width(Dimens.gap / 2))
        // a folder reads as somewhere to go; a dot-file as one that's usually hidden
        val weight = if (file.isDirectory) FontWeight.SemiBold else FontWeight.Normal
        TableText(
            AnnotatedString(file.name, SpanStyle(fontWeight = weight)),
            color = if (file.name.startsWith('.')) Colors.secondaryText else Color.Unspecified,
        )
    }
}

/**
 * the row joined to the tab: the folder filter, then what acts on the open folder. The folder's path
 * is the table's own first row — [PathBar].
 */
@Composable
private fun FolderToolbar(
    loading: Boolean,
    query: String,
    showHidden: Boolean,
    folderSizes: Boolean,
    onFolderSizes: () -> Unit,
    onQuery: (String) -> Unit,
    filterFocus: FocusRequester,
    onHidden: () -> Unit,
    onRefresh: () -> Unit,
    onNewFolder: () -> Unit,
    onUpload: () -> Unit,
) {
    val shape = RoundedCornerShape(Dimens.navCorner)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.liveDot),
    ) {
        Row(
            Modifier
                .width(Dimens.folderFilterWidth)
                .height(Dimens.controlHeight)
                .clip(shape)
                .background(Colors.listBg)
                .border(Dimens.hairline, Colors.divider, shape)
                .padding(horizontal = Dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterField(
                value = query,
                onValueChange = onQuery,
                hint = stringResource(Res.string.files_filter),
                focusRequester = filterFocus,
                modifier = Modifier.weight(1f),
            )
        }

        AppSwitch(checked = showHidden, label = stringResource(Res.string.files_hidden)) { onHidden() }
        AppSwitch(checked = folderSizes, label = stringResource(Res.string.files_folder_sizes)) { onFolderSizes() }
        Spacer(Modifier.weight(1f))
        IconBox(Res.drawable.refresh, stringResource(Res.string.action_refresh)) { if (!loading) onRefresh() }
        OutlinedAction(stringResource(Res.string.files_new_folder), onClick = onNewFolder)
        OutlinedAction(stringResource(Res.string.files_upload), onClick = onUpload)
    }
}

/**
 * the path bar while a path is typed into it: the text, which suggestion the arrow keys have picked,
 * and the folders listed so far — kept per parent until the field closes, so deleting back over a
 * `/` doesn't list that folder again.
 */
@Stable
private class PathEdit {
    var editing by mutableStateOf(false)
        private set

    var text by mutableStateOf(TextFieldValue())
        private set

    /** the suggestion ↑↓ has picked, or -1 for none — and then ↵ opens what's typed. */
    var highlight by mutableStateOf(-1)
        private set

    private var listed by mutableStateOf<Map<String, List<String>>>(emptyMap())

    /** the folder whose children are on offer: everything before the last `/`. */
    val parent: String get() = text.text.substringBeforeLast('/', "").ifEmpty { "/" }

    /** what's typed of the next folder's name. */
    val prefix: String get() = text.text.substringAfterLast('/')

    /** the field, holding [path] selected — typing replaces it, an arrow key edits it. */
    fun begin(path: String) {
        text = TextFieldValue(path, TextRange(0, path.length))
        highlight = -1
        editing = true
    }

    fun end() {
        editing = false
        listed = emptyMap()
    }

    fun type(value: TextFieldValue) {
        if (value.text != text.text) highlight = -1
        text = value
    }

    suspend fun list(parent: String, read: suspend (String) -> List<String>) {
        if (parent in listed) return
        val found = read(parent)
        listed = listed + (parent to found)
    }

    /** the folders in [parent] starting with [prefix] — dot-folders when they're shown, or once a `.` is typed. */
    fun suggestions(showHidden: Boolean): List<String> {
        val typed = prefix
        return listed[parent].orEmpty()
            .filter { it.startsWith(typed, ignoreCase = true) && (showHidden || typed.startsWith('.') || !it.startsWith('.')) }
            .take(MAX_SUGGESTIONS)
    }

    fun pathOf(name: String): String = parent.trimEnd('/') + "/" + name

    /** ↑↓ pick a suggestion, Tab completes one, ↵ opens the pick or what's typed, Escape gives up. */
    fun onKey(event: KeyEvent, suggestions: List<String>, onGo: (String) -> Unit): Boolean {
        // Tab never leaves the field, which would close it, whether or not there's anything to complete
        if (event.key == Key.Tab) {
            if (event.type == KeyEventType.KeyDown) {
                suggestions.getOrNull(highlight.coerceAtLeast(0))?.let { name ->
                    val done = pathOf(name) + "/"
                    text = TextFieldValue(done, TextRange(done.length))
                    highlight = -1
                }
            }
            return true
        }
        if (event.type != KeyEventType.KeyDown) return false
        when (event.key) {
            Key.Escape -> end()
            Key.Enter, Key.NumPadEnter -> onGo(suggestions.getOrNull(highlight)?.let(::pathOf) ?: text.text)
            Key.DirectionDown -> highlight = (highlight + 1).coerceAtMost(suggestions.lastIndex)
            Key.DirectionUp -> highlight = (highlight - 1).coerceAtLeast(-1)
            else -> return false
        }
        return true
    }
}

// the folders offered under a typed path — `/sdcard/Android/data` holds hundreds, and typing narrows them
private const val MAX_SUGGESTIONS = 10

/**
 * the row heading the file table, as a file manager has it: Up, the open folder as crumbs, Copy Path
 * and the bookmark toggle. The pencil, a click on the crumbs' empty end, or ⌘L (⇧⌘G) swaps the crumbs
 * for a field to type a path into.
 */
@Composable
private fun PathBar(
    path: String,
    edit: PathEdit,
    suggestions: List<String>,
    bookmarked: Boolean,
    onOpen: (String) -> Unit,
    onGo: (String) -> Unit,
    onUp: () -> Unit,
    onCopyPath: () -> Unit,
    onBookmark: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(Dimens.pathBarHeight).padding(horizontal = Dimens.liveDot),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.liveDot),
    ) {
        PathBarButton(Res.drawable.folder_up_outline, stringResource(Res.string.files_up), enabled = path != "/", onClick = onUp)
        Box(Modifier.weight(1f)) {
            if (edit.editing) {
                PathField(edit, suggestions, onGo)
            } else {
                Crumbs(path, onOpen, onEdit = { edit.begin(path) })
            }
        }
        PathBarButton(Res.drawable.copy, stringResource(Res.string.files_copy_path), onClick = onCopyPath)
        // lit while the open folder is one — a second click takes it off again
        PathBarButton(
            Res.drawable.bookmark,
            stringResource(if (bookmarked) Res.string.files_bookmark_remove else Res.string.files_bookmark_folder),
            on = bookmarked,
            onClick = onBookmark,
        )
    }
}

/** the open folder as clickable crumbs, then the pencil that types a path instead — as does a click past the last crumb. */
@Composable
private fun Crumbs(path: String, onOpen: (String) -> Unit, onEdit: () -> Unit) {
    val shape = RoundedCornerShape(Dimens.corner)
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dimens.pathFieldHeight)
            .clip(shape)
            .background(Colors.rowStripe)
            .border(Dimens.hairline, Colors.divider, shape)
            .padding(horizontal = Dimens.hairline * 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the crumbs sit over the click-to-type area rather than beside it: two weighted siblings
        // split the bar evenly, which cut a long path off at half the width
        Box(
            Modifier.weight(1f).fillMaxHeight().pointerHoverIcon(PointerIcon.Text).plainClickable(onClick = onEdit),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState(), reverseScrolling = true),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                crumbs(path).forEachIndexed { index, (label, target) ->
                    if (index > 1) Text("›", color = Colors.secondaryText, style = MaterialTheme.typography.bodySmall)
                    val last = target == path
                    Text(
                        label,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (last) Colors.primaryText else Colors.secondaryText,
                        maxLines = 1,
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon.Default)
                            .clip(RoundedCornerShape(Dimens.checkboxCorner))
                            .clickable { onOpen(target) }
                            .padding(horizontal = Dimens.liveDot, vertical = Dimens.hairline * 2),
                    )
                }
            }
        }
        val typePath = stringResource(Res.string.files_type_path)
        CellTooltip(text = { typePath }) {
            AppIcon(
                Res.drawable.edit,
                size = Dimens.icon - Dimens.hairline * 2,
                tint = Colors.secondaryText,
                contentDescription = typePath,
                modifier = Modifier
                    .clip(RoundedCornerShape(Dimens.checkboxCorner))
                    .clickable(onClick = onEdit)
                    .padding(Dimens.hairline * 4),
            )
        }
    }
}

/** the path bar's field while a path is typed: the whole path, then Go. Losing the keyboard gives the path up. */
@Composable
private fun PathField(edit: PathEdit, suggestions: List<String>, onGo: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    // the field exists only while a path is typed, so arriving is the moment to take the keyboard
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shape = RoundedCornerShape(Dimens.corner)
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dimens.pathFieldHeight)
            .clip(shape)
            .background(Colors.listBg)
            .border(Dimens.hairline * 2, Colors.accent, shape)
            .padding(start = Dimens.gap, end = Dimens.hairline * 3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.liveDot),
    ) {
        AppIcon(Res.drawable.folder_outline, size = Dimens.icon, tint = Colors.accent)
        BasicTextField(
            value = edit.text,
            onValueChange = edit::type,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(color = Colors.primaryText, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(Colors.primaryText),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus)
                // a click anywhere else gives the path up, as Escape does
                .onFocusChanged { state ->
                    if (focused && !state.isFocused) edit.end()
                    focused = state.isFocused
                }
                .onPreviewKeyEvent { edit.onKey(it, suggestions, onGo) },
        )
        Box(
            Modifier
                .fillMaxHeight()
                .padding(vertical = Dimens.hairline * 3)
                .clip(RoundedCornerShape(Dimens.checkboxCorner))
                .background(Colors.primaryButton)
                // never takes focus, which would close the field before the click landed
                .plainClickable { onGo(edit.text.text) }
                .padding(horizontal = Dimens.gap),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(Res.string.files_go),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = Colors.onPrimaryButton,
            )
        }
    }
}

/** the folders that could finish the path being typed, hanging under the field — a click opens one. */
@Composable
private fun PathSuggestions(edit: PathEdit, suggestions: List<String>, onGo: (String) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Dimens.menuCorner)
    val typed = edit.prefix.length
    Column(
        modifier
            .widthIn(max = Dimens.pathSuggestionsWidth)
            .fillMaxWidth()
            .shadow(Dimens.menuShadow, shape)
            .clip(shape)
            .background(Colors.menuBg)
            .border(Dp.Hairline, Colors.menuBorder, shape)
            .padding(vertical = Dimens.menuVerticalPadding),
    ) {
        suggestions.forEachIndexed { index, name ->
            key(name) {
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val on = hovered || index == edit.highlight
                Row(
                    Modifier
                        .padding(horizontal = Dimens.menuItemInset)
                        .fillMaxWidth()
                        .height(Dimens.menuItemHeight)
                        .clip(RoundedCornerShape(Dimens.corner))
                        .background(if (on) Colors.menuHighlight else Color.Transparent)
                        .hoverable(interaction)
                        // never takes focus: the field keeps the keyboard, and losing it would close the list
                        .plainClickable { onGo(edit.pathOf(name)) }
                        .padding(horizontal = Dimens.menuTextPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(Res.drawable.folder_outline, size = Dimens.icon, tint = if (on) Colors.menuHighlightText else Colors.accent)
                    Spacer(Modifier.width(Dimens.gap))
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(name.take(typed)) }
                            append(name.drop(typed))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (on) Colors.menuHighlightText else Colors.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Box(
            Modifier
                .padding(vertical = Dimens.menuVerticalPadding)
                .fillMaxWidth()
                .height(Dimens.hairline)
                .background(Colors.menuSeparator)
        )
        Text(
            stringResource(Res.string.files_path_keys),
            style = MaterialTheme.typography.labelSmall,
            color = Colors.secondaryText,
            modifier = Modifier.padding(horizontal = Dimens.menuItemInset + Dimens.menuTextPadding),
        )
    }
}

/** a borderless icon button in the path bar, its [label] as the tooltip — lit when [on]. */
@Composable
private fun PathBarButton(
    icon: DrawableResource,
    label: String,
    on: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    CellTooltip(text = { label }) {
        Box(
            Modifier
                .size(Dimens.pathFieldHeight)
                .clip(RoundedCornerShape(Dimens.corner))
                .background(if (on) Colors.navSelected else Color.Transparent)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (on) Colors.accent else Colors.toolbarIcon
            AppIcon(icon, size = Dimens.icon, tint = tint.copy(alpha = if (enabled) 1f else 0.4f), contentDescription = label)
        }
    }
}

/** `/sdcard/DCIM` as `/`, `sdcard`, `DCIM` — each with the path it opens. */
private fun crumbs(path: String): List<Pair<String, String>> {
    val parts = path.split('/').filter { it.isNotEmpty() }
    return listOf("/" to "/") + parts.mapIndexed { index, part -> part to "/" + parts.take(index + 1).joinToString("/") }
}

/** a folder worth one click, as Places lists it. */
private data class Place(val label: StringResource, val icon: DrawableResource, val path: String)

private val PLACES = listOf(
    Place(Res.string.files_place_internal, Res.drawable.home, "/sdcard"),
    Place(Res.string.files_place_download, Res.drawable.download, "/sdcard/Download"),
    Place(Res.string.files_place_camera, Res.drawable.screenshot, "/sdcard/DCIM/Camera"),
    Place(Res.string.files_place_screenshots, Res.drawable.screenshot, "/sdcard/Pictures/Screenshots"),
    Place(Res.string.files_place_pictures, Res.drawable.folder_outline, "/sdcard/Pictures"),
    Place(Res.string.files_place_app_data, Res.drawable.android, "/sdcard/Android/data"),
)

/**
 * the folders people go to, down the left, then the bookmarked ones, and the device's free space
 * under them.
 *
 * the one marked is the deepest place the open folder is inside — `/sdcard/Pictures/Screenshots`
 * marks Screenshots, not Pictures or Internal storage. A bookmark is marked only when it's the
 * folder that's open, so a bookmark inside a place doesn't light both.
 */
@Composable
private fun Places(
    deviceId: String,
    path: String,
    view: FilesView,
    bookmarks: List<String>,
    onOpen: (String) -> Unit,
    onView: (FilesView) -> Unit,
    onRemoveBookmark: (String) -> Unit,
) {
    val devices by DeviceManager.devices.collectAsState()
    val device = devices.firstOrNull { it.id == deviceId }
    val here = if (view != FilesView.FOLDER) null else PLACES
        .filter { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }
        .maxByOrNull { it.path.length }
    val shape = RoundedCornerShape(Dimens.cardCorner)
    Column(
        Modifier
            .width(Dimens.placesWidth)
            .fillMaxHeight()
            .clip(shape)
            .background(Colors.listBg)
            .border(Dimens.hairline, Colors.sidebarBorder, shape)
            .padding(Dimens.gap),
    ) {
        Text(
            stringResource(Res.string.files_places),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Colors.secondaryText,
            modifier = Modifier.padding(start = Dimens.liveDot, top = Dimens.liveDot, bottom = Dimens.liveDot),
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            PLACES.forEach { place ->
                PlaceRow(place.icon, stringResource(place.label), on = place == here) { onOpen(place.path) }
            }
            Box(Modifier.padding(vertical = Dimens.liveDot).fillMaxWidth().height(Dimens.hairline).background(Colors.sidebarBorder))
            PlaceRow(Res.drawable.chart_pie, stringResource(Res.string.files_place_storage), on = view == FilesView.STORAGE) {
                onView(FilesView.STORAGE)
            }
            PlaceRow(Res.drawable.android, stringResource(Res.string.files_place_apps), on = view == FilesView.APPS) {
                onView(FilesView.APPS)
            }
            if (bookmarks.isNotEmpty()) {
                Text(
                    stringResource(Res.string.files_bookmarks),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Colors.secondaryText,
                    modifier = Modifier.padding(start = Dimens.liveDot, top = Dimens.gap, bottom = Dimens.liveDot),
                )
                bookmarks.forEach { bookmark ->
                    BookmarkRow(bookmark, on = view == FilesView.FOLDER && bookmark == path, onOpen = onOpen, onRemove = onRemoveBookmark)
                }
            }
        }
        if (device != null) {
            Box(Modifier.padding(Dimens.liveDot)) { StorageBar(device.freeSpace, device.totalSpace) }
        }
    }
}

/** one row in Places: a folder, or the Storage and Apps views. */
@Composable
private fun PlaceRow(icon: DrawableResource, label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dimens.placeRowHeight)
            .clip(RoundedCornerShape(Dimens.navCorner))
            .background(if (on) Colors.navSelected else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.liveDot),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, size = Dimens.icon, tint = if (on) Colors.tabAccent else Colors.toolbarIcon)
        Spacer(Modifier.width(Dimens.gap))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            color = Colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** a bookmarked folder in Places: its last part as the name, the whole path on hover, Remove on a right-click. */
@Composable
private fun BookmarkRow(path: String, on: Boolean, onOpen: (String) -> Unit, onRemove: (String) -> Unit) {
    val density = LocalDensity.current
    var menuAt by remember { mutableStateOf<DpOffset?>(null) }
    Box {
        CellTooltip(text = { path }) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(Dimens.placeRowHeight)
                    .clip(RoundedCornerShape(Dimens.navCorner))
                    .background(if (on) Colors.navSelected else Color.Transparent)
                    .contextClickable { at -> menuAt = with(density) { DpOffset(at.x.toDp(), at.y.toDp()) } }
                    .clickable { onOpen(path) }
                    .padding(horizontal = Dimens.liveDot),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(Res.drawable.bookmark, size = Dimens.icon, tint = if (on) Colors.tabAccent else Colors.toolbarIcon)
                Spacer(Modifier.width(Dimens.gap))
                Text(
                    path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = Colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AppPopupMenu(
            expanded = menuAt != null,
            onDismissRequest = { menuAt = null },
            offset = menuAt ?: DpOffset.Zero,
        ) {
            Item(stringResource(Res.string.files_bookmark_remove)) { onRemove(path) }
        }
    }
}

/**
 * three slots: what the table is showing on the left; whatever the app is saying in the middle — a
 * toast, or the latest [StatusManager] event — laid over the other two rather than pushing them
 * aside; and on the right where downloads go, or the transfer that's running while one is.
 *
 * the download folder is said here until the Transfers panel has a row to say it in.
 */
@Composable
private fun ExploreStatusBar(summary: String) {
    val status by StatusManager.current.collectAsState()
    // a transfer still running belongs to the right-hand slot; anything else the app says, the middle
    val transfer = status?.takeIf { it.isTransfer && !it.isTerminal }
    val message = status?.takeIf { transfer == null }
    Box(
        Modifier
            .fillMaxWidth()
            .height(Dimens.statusBarHeight + Dimens.gap)
            .padding(horizontal = Dimens.pageGutter),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.gapLarge),
        ) {
            Text(
                text = summary,
                style = MaterialTheme.typography.labelSmall,
                color = Colors.secondaryText,
                maxLines = 1,
            )
            // the rest of the row, with its content against the right edge. not a weighted Spacer
            // beside a weighted item: two weights split the row in half, and the right-hand item
            // then sat at the start of its half, mid-bar
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (transfer != null) {
                    StatusBarButton(onClick = null, progress = transfer.progress) {
                        Text(
                            text = transfer.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = Colors.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    // the folder Settings › Files names, or app storage's on a phone
                    SettingsManager.observePref(AppPref.DOWNLOAD_FOLDER)
                    val folder = SaveFolders.downloads()
                    // a chip on hover, since clicking it opens the folder
                    StatusBarButton(onClick = {
                        (folder ?: StorageManager.getAbsolutePath(FileBrowser.PATH_DOWNLOADS, ""))
                            ?.let { PlatformUtils.openUrl(it) }
                    }) {
                        Text(
                            text = stringResource(Res.string.files_saved_to, folder ?: FileBrowser.PATH_DOWNLOADS),
                            style = MaterialTheme.typography.labelSmall,
                            color = Colors.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        // a toast wins over a status event while it's up
        StatusToastSlot {
            if (message != null) {
                // on the page's own colour, so the count or folder underneath doesn't show through
                StatusBarButton(
                    onClick = null,
                    progress = message.progress,
                    isError = message.isError,
                    background = Colors.listBg,
                    modifier = Modifier.widthIn(max = Dimens.statusToastMaxWidth),
                ) {
                    Text(
                        text = message.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (message.isError) Colors.error else Colors.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** what a drop will do, over the whole table while files are dragged across it. */
@Composable
private fun DropOverlay(path: String, device: String, modifier: Modifier = Modifier) {
    val accent = Colors.tabAccent
    Column(
        modifier
            .padding(Dimens.gap)
            .clip(RoundedCornerShape(Dimens.cardCorner))
            .background(Colors.rowSelectedBg)
            .drawBehind {
                val width = (Dimens.hairline * 2).toPx()
                val corner = Dimens.cardCorner.toPx()
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(width / 2, width / 2),
                    size = Size(size.width - width, size.height - width),
                    cornerRadius = CornerRadius(corner),
                    style = Stroke(width = width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(width * 4, width * 3))),
                )
            },
        verticalArrangement = Arrangement.spacedBy(Dimens.gap, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppIcon(Res.drawable.download, size = Dimens.navIcon * 2, tint = accent, modifier = Modifier.rotate(180f))
        Text(
            stringResource(Res.string.files_drop_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Colors.primaryText,
        )
        Text(
            stringResource(Res.string.files_drop_here, path, device),
            style = MaterialTheme.typography.bodyMedium,
            color = Colors.secondaryText,
        )
    }
}
