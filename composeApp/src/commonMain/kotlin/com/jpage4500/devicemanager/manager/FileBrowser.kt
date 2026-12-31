package com.jpage4500.devicemanager.manager

import androidx.compose.ui.unit.*
import com.jpage4500.devicemanager.adb.*
import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.util.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** which column the file list is sorted on. */
enum class FileColumn(val label: String, val defaultWidth: Int) {
    NAME("Name", 320),
    SIZE("Size", 90),
    DATE("Modified", 150),
    ;

    fun text(file: DeviceFile): String? = when (this) {
        NAME -> file.name
        SIZE -> if (file.isDirectory) file.treeSize?.let { Utils.bytesToDisplayString(it) } ?: "—"
        else Utils.bytesToDisplayString(file.size)
        DATE -> file.modifiedMs.takeIf { it > 0 }?.let { modified(it) }
    }

    /** `Oct 27, 10:42 AM` this year; `Jan 1, 2009` for anything older, where the time says nothing. */
    private fun modified(ms: Long): String {
        val date = DateUtils.timeToDate(ms)
        val pattern = if (date.year == DateUtils.getNow().year) "MMM d, h:mm a" else "MMM d, yyyy"
        return DateUtils.formatDate(date, pattern)
    }

    fun sortKey(file: DeviceFile): Comparable<*>? = when (this) {
        NAME -> file.name.lowercase()
        // a folder Folder sizes hasn't measured sorts as the smallest
        SIZE -> if (file.isDirectory) file.treeSize ?: -1L else file.size
        DATE -> file.modifiedMs
    }
}

/** what a Files tab shows: a folder, or one of the two storage views Places opens. */
enum class FilesView { FOLDER, STORAGE, APPS }

/**
 * one device's filesystem, as a browser sees it.
 *
 * Held per window, like [LogsSource]: two explorers on two devices are two of these. Ported from the
 * Swing app's `ExploreScreen`, minus the root toggle — `adb root` only works on a userdebug build
 * and the Swing app's own handling of it is one of the parts worth re-deciding rather than copying.
 *
 * **Directories sort before files**, always, whichever column is sorted — that is what makes a deep
 * tree navigable, and no file manager does it any other way.
 */
class FileBrowser(private val deviceId: String) {
    private val log = LoggerConfig.createLogger("FileBrowser")

    private val _path = MutableStateFlow(START_PATH)
    val path: StateFlow<String> = _path.asStateFlow()

    private val _files = MutableStateFlow<List<DeviceFile>>(emptyList())
    val files: StateFlow<List<DeviceFile>> = _files.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _missing = MutableStateFlow(false)

    /** the open folder isn't on the device — a bookmark made on another one, or a mistyped path. */
    val missing: StateFlow<Boolean> = _missing.asStateFlow()

    private val _denied = MutableStateFlow(false)

    /** the open folder is there but the shell can't list it — `/data/data`, say, without root. */
    val denied: StateFlow<Boolean> = _denied.asStateFlow()

    private val _query = MutableStateFlow("")

    /** "Filter this folder" — kept here, with the folder, so a tab switch doesn't lose it. */
    val query: StateFlow<String> = _query.asStateFlow()

    private val _sort = MutableStateFlow(FileColumn.NAME to true)
    val sort: StateFlow<Pair<FileColumn, Boolean>> = _sort.asStateFlow()

    private val _view = MutableStateFlow(FilesView.FOLDER)
    val view: StateFlow<FilesView> = _view.asStateFlow()

    /** the Storage and Apps views' data — kept here, with the tab, so a tab switch doesn't rescan. */
    val storage = StorageAnalyzer(deviceId)

    private val _sizing = MutableStateFlow<Pair<Int, Int>?>(null)

    /** Folder sizes at work: how many of the open folder's folders are measured, of how many. */
    val sizing: StateFlow<Pair<Int, Int>?> = _sizing.asStateFlow()

    // what `du` said of each folder this session, so going back Up is instant. Refresh measures again.
    // a path and a number per folder opened — a session's browsing doesn't make that big
    private val treeSizes = HashMap<String, Long>()

    private var job: Job? = null

    /** who the device's shell runs as — null until [start] has asked, or if it couldn't. */
    private var shell: ShellId? = null

    // whether the first folder has been picked — a browser kept by a Files tab comes back to where
    // it was, not to Download again
    private var started = false

    /**
     * the first open: Download if the device has one, which is where anything worth pulling off a
     * phone usually is, and [START_PATH] if not. After that, the folder it was left in.
     */
    fun start(scope: CoroutineScope) {
        if (started) return open(scope)
        started = true
        job?.cancel()
        job = scope.launch {
            _loading.value = true
            // a sync LIST of a missing folder answers with nothing rather than an error, so ask —
            // and who the shell is in the same round trip, for [listable]
            val probe = DeviceManager.exec(
                deviceId,
                "[ -d $DOWNLOAD_PATH ] && echo yes; echo \"$ID_PREFIX$(id -u) $(id -G)\"",
            ).getOrNull()
            shell = probe?.lineSequence()?.firstOrNull { it.startsWith(ID_PREFIX) }?.let { line ->
                val ids = line.removePrefix(ID_PREFIX).trim().split(' ').mapNotNull { it.toIntOrNull() }
                ids.firstOrNull()?.let { ShellId(it, ids.drop(1).toSet()) }
            }
            load(if (probe?.contains("yes") == true) DOWNLOAD_PATH else START_PATH)
        }
    }

    fun open(scope: CoroutineScope, to: String = _path.value) {
        job?.cancel()
        job = scope.launch { load(to) }
    }

    /** a folder, leaving the Storage or Apps view if that's what's showing. */
    fun go(scope: CoroutineScope, to: String) {
        _view.value = FilesView.FOLDER
        open(scope, to)
    }

    fun show(view: FilesView) {
        _view.value = view
    }

    /** the open folder again, and its folders measured again rather than taken from [treeSizes]. */
    fun refresh(scope: CoroutineScope) {
        val prefix = _path.value.trimEnd('/') + "/"
        treeSizes.keys.removeAll { it.startsWith(prefix) }
        open(scope)
    }

    /** Folder sizes on or off — on measures the open folder's folders now. */
    fun setFolderSizes(scope: CoroutineScope, on: Boolean) {
        SettingsManager.setBoolean(AppPref.FILES_FOLDER_SIZES, on)
        // a listing still loading measures when it lands; cancelling it would lose the folder
        if (_loading.value) return
        if (on) {
            job?.cancel()
            job = scope.launch { measure(_path.value) }
        } else {
            if (_sizing.value != null) job?.cancel()
            _sizing.value = null
            _files.update { files -> files.map { it.copy(treeSize = null) } }
        }
    }

    /**
     * each folder in [folder] through `du -sk`, one at a time, so the sizes fill in as they're found
     * — one `du` of the whole folder answers nothing until the slowest child is done, and in
     * `/sdcard` that's DCIM. Runs on the listing's job, so opening another folder stops it.
     */
    private suspend fun measure(folder: String) {
        val dirs = _files.value.filter { it.isDirectory && !it.isSymlink }
        if (dirs.isEmpty()) return
        fun fill(path: String, bytes: Long) {
            _files.update { files -> files.map { if (it.path == path) it.copy(treeSize = bytes) else it } }
        }
        dirs.forEach { dir -> treeSizes[dir.path]?.let { fill(dir.path, it) } }
        val todo = dirs.filter { treeSizes[it.path] == null }
        val timer = Timer()
        todo.forEachIndexed { index, dir ->
            _sizing.value = (dirs.size - todo.size + index) to dirs.size
            // a folder the shell can't read part of still gets a total for the part it can
            val kb = DeviceManager.exec(deviceId, "du -sk ${Utils.shellQuote(dir.path)} 2>/dev/null").getOrNull()
                ?.trim()?.lineSequence()?.lastOrNull()
                ?.split('\t', ' ')?.firstOrNull()?.toLongOrNull()
            if (_path.value != folder) return
            if (kb != null) {
                treeSizes[dir.path] = kb * 1024
                fill(dir.path, kb * 1024)
            }
        }
        _sizing.value = null
        if (todo.isNotEmpty()) log.d("measure: $folder: ${todo.size} folders in ${timer.elapsedTimeMs()}ms")
    }

    private suspend fun load(to: String) {
        _loading.value = true
        _error.value = null
        val target = normalise(to)
        DeviceManager.listFiles(deviceId, target)
            .onSuccess {
                // "." and ".." come back as ordinary entries; nothing wants to see them
                val listed = it.filterNot { file -> file.name == "." || file.name == ".." }
                // a sync LIST of a folder that isn't there, or one the shell can't read, answers
                // with nothing, the same as an empty one — so only an empty answer costs the extra
                // round trip to tell them apart
                val check = if (listed.isEmpty()) check(target) else FolderCheck.READABLE
                _missing.value = check == FolderCheck.MISSING
                _denied.value = check == FolderCheck.DENIED
                // a filter typed for one folder means nothing in the next
                if (target != _path.value) _query.value = ""
                // moved to even when missing, so Up and the crumbs lead somewhere real
                _path.value = target
                _files.value = listed
                _sizing.value = null
                log.d("load: $target: ${listed.size} files${if (check != FolderCheck.READABLE) ", $check" else ""}")
            }
            .onFailure {
                _error.value = it.message
                log.w("load: $target: ${it.message}")
            }
        _loading.value = false
        if (_error.value == null && SettingsManager.getBoolean(AppPref.FILES_FOLDER_SIZES)) measure(target)
    }

    /**
     * whether the shell may list [dir], from its mode bits and owner — false only when they say no.
     * SELinux can still refuse a folder they allow; opening it then says No permission. Anything
     * that isn't a folder, or whose owner the listing didn't carry (no `stat_v2`), counts as yes.
     */
    fun listable(dir: DeviceFile): Boolean {
        val id = shell ?: return true
        if (!dir.isDirectory || !dir.ownerKnown || id.uid == 0) return true
        val bits = when {
            dir.uid == id.uid -> dir.mode shr 6
            dir.gid in id.groups -> dir.mode shr 3
            else -> dir.mode
        }
        // listing a folder takes both read and search
        return bits and 0b101 == 0b101
    }

    private data class ShellId(val uid: Int, val groups: Set<Int>)

    private enum class FolderCheck { READABLE, MISSING, DENIED }

    /**
     * whether a folder that listed as empty is there, and readable. `ls` rather than `[ -r ]`: the
     * mode bits can allow a read SELinux then refuses, and `ls` is refused the same way the listing was.
     */
    private suspend fun check(path: String): FolderCheck {
        val quoted = Utils.shellQuote(path)
        val answer = DeviceManager.exec(
            deviceId,
            "if [ -d $quoted ]; then ls $quoted >/dev/null 2>&1 && echo yes || echo denied; else echo no; fi",
        ).getOrNull()
        return when {
            answer == null -> FolderCheck.READABLE // no answer isn't proof of anything; say empty rather than wrong
            answer.contains("denied") -> FolderCheck.DENIED
            answer.contains("yes") -> FolderCheck.READABLE
            answer.contains("no") -> FolderCheck.MISSING
            else -> FolderCheck.READABLE
        }
    }

    /**
     * the folders in [parent], by name — what the path bar offers while a path is typed. A symlink
     * counts, since `/sdcard` is one; nothing at all if [parent] can't be listed.
     */
    suspend fun folders(parent: String): List<String> =
        DeviceManager.listFiles(deviceId, normalise(parent)).getOrNull().orEmpty()
            .filter { (it.isDirectory || it.isSymlink) && it.name != "." && it.name != ".." }
            .map { it.name }
            .sortedBy { it.lowercase() }

    fun up(scope: CoroutineScope) {
        val parent = _path.value.trimEnd('/').substringBeforeLast('/', "")
        open(scope, parent.ifEmpty { "/" })
    }

    fun setQuery(text: String) {
        _query.value = text
    }

    /** what the table shows: dot-files only when asked for, and the folder filter applied. */
    fun visible(files: List<DeviceFile>, showHidden: Boolean, query: String): List<DeviceFile> =
        files.filter { file ->
            (showHidden || !file.name.startsWith('.')) &&
                (query.isBlank() || file.name.containsIgnoreCase(query.trim()))
        }

    fun sortBy(column: FileColumn) {
        val (current, ascending) = _sort.value
        _sort.value = if (current == column) column to !ascending else column to true
    }

    /** the rows in the order the table draws them: folders first, then whatever the sort says. */
    fun sorted(files: List<DeviceFile>): List<DeviceFile> {
        val (column, ascending) = _sort.value
        @Suppress("UNCHECKED_CAST")
        val byColumn = compareBy<DeviceFile, Comparable<Any>?>(nullsLast()) {
            column.sortKey(it) as Comparable<Any>?
        }
        val ordered = if (ascending) byColumn else byColumn.reversed()
        return files.sortedWith(compareByDescending<DeviceFile> { it.isDirectory }.then(ordered))
    }

    /**
     * save a file into the download folder (Settings › Files; app storage on a phone).
     * @return the path it was saved to
     */
    suspend fun download(file: DeviceFile): Result<String> =
        download(listOf(file)).firstOrNull()?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("couldn't download ${file.name}"))

    /**
     * save files into the download folder, one after another, as one transfer.
     *
     * the running label is a count, not a name: a file name is often too long for the corner of the
     * status bar it shows in. failures are said once at the end — posted as they happened, each was
     * overwritten by the next file's progress before anyone could read it.
     *
     * progress is bytes against the sizes the listing gave, across every file in the batch, and
     * moves the bar only when the whole percent changes. a listing with no sizes at all — nothing
     * to measure against — steps a file at a time instead.
     *
     * @return where each file that made it was saved
     */
    suspend fun download(files: List<DeviceFile>): List<String> {
        if (files.isEmpty()) return emptyList()
        val label = "Downloading ${fileCount(files.size)}…"
        val saved = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val total = files.sumOf { it.size.coerceAtLeast(0) }
        val timer = Timer()
        log.i("download: ${fileCount(files.size)} (${Utils.bytesToDisplayString(total)}) from ${describeDevice()}: ${describe(files.map { it.path })}")
        var before = 0L
        var shown = 0
        StatusManager.post(label, progress = 0, transfer = true)
        files.forEachIndexed { index, file ->
            if (total <= 0) StatusManager.progress(label, index * 100 / files.size, transfer = true)
            val onProgress: (Long) -> Unit = { received ->
                val percent = if (total <= 0) shown else ((before + received) * 100 / total).toInt()
                if (percent != shown) {
                    shown = percent
                    StatusManager.progress(label, percent, transfer = true)
                }
            }
            DeviceManager.pullFile(deviceId, file.path, onProgress)
                .mapCatching { bytes ->
                    SaveFolders.save(SaveFolders.downloads(), PATH_DOWNLOADS, file.name, bytes)
                        ?: throw IllegalStateException("couldn't write ${file.name}")
                }
                .onSuccess { saved += it }
                .onFailure {
                    log.w("download: ${file.path}: ${it.message}")
                    failed += "${file.name}: ${it.message}"
                }
            before += file.size.coerceAtLeast(0)
        }
        log.i("download: ${saved.size} of ${fileCount(files.size)} from ${describeDevice()} in ${timer.desc()}")
        when {
            failed.isEmpty() && saved.size == 1 ->
                StatusManager.post("Downloaded ${saved[0].substringAfterLast('/').substringAfterLast('\\')}", progress = 100)
            failed.isEmpty() -> StatusManager.post("Downloaded ${fileCount(saved.size)}", progress = 100)
            files.size == 1 -> StatusManager.post(failed[0], isError = true)
            else -> StatusManager.post(
                "Downloaded ${saved.size} of ${fileCount(files.size)}",
                isError = true,
                detail = failed.joinToString("\n"),
            )
        }
        return saved
    }

    suspend fun delete(files: List<DeviceFile>): Result<Unit> {
        val quoted = files.joinToString(" ") { Utils.shellQuote(it.path) }
        return logged("delete", describe(files.map { it.path })) {
            DeviceManager.runCommand(deviceId, "rm -rf $quoted", "Deleting on").map { }
        }
    }

    suspend fun newFolder(name: String): Result<Unit> {
        val target = "${_path.value.trimEnd('/')}/$name"
        return logged("newFolder", target) {
            DeviceManager.runCommand(deviceId, "mkdir -p ${Utils.shellQuote(target)}", "Creating folder on").map { }
        }
    }

    suspend fun rename(file: DeviceFile, name: String): Result<Unit> {
        val parent = file.path.substringBeforeLast('/', "").ifEmpty { "" }
        val target = Utils.shellQuote("$parent/$name")
        return logged("rename", "${file.path} to $name") {
            DeviceManager.runCommand(deviceId, "mv ${Utils.shellQuote(file.path)} $target", "Renaming on").map { }
        }
    }

    /**
     * install an APK that's already on the device.
     *
     * copied to the scratch folder first, as [InstallManager] pushes there: `pm` runs as the system
     * and on recent Android can't read shared storage, where a downloaded APK usually sits.
     */
    suspend fun install(file: DeviceFile): Result<Unit> =
        logged("install", "${file.path} (${Utils.bytesToDisplayString(file.size)})") { installOnDevice(file) }

    private suspend fun installOnDevice(file: DeviceFile): Result<Unit> {
        val scratch = Utils.shellQuote("$SCRATCH/${file.name}")
        val name = DeviceManager.nameOf(deviceId)
        StatusManager.post("Installing ${file.name} on $name", progress = 0)
        // exec, not runCommand: that posts a result of its own, and pm's answer is the one that counts
        val output = DeviceManager.whileBusy(deviceId) {
            DeviceManager.exec(
                deviceId = deviceId,
                command = "cp ${Utils.shellQuote(file.path)} $scratch && pm install -r -d $scratch; rm -f $scratch",
                // pm doesn't answer until dexopt is done, which a big APK can take past the usual 15s
                timeoutMs = AdbStream.INSTALL_MS,
            )
        }.getOrElse {
            StatusManager.post("${file.name} on $name: ${it.message}", isError = true)
            return Result.failure(it)
        }
        // pm prints "Success" or "Failure [REASON]"; exec doesn't carry the exit code
        return if (output.contains("Success", ignoreCase = true)) {
            StatusManager.post("Installed ${file.name} on $name", progress = 100)
            Result.success(Unit)
        } else {
            val reason = output.trim().lineSequence().lastOrNull().orEmpty()
            StatusManager.post("${file.name} on $name: $reason", isError = true)
            Result.failure(IllegalStateException(reason))
        }
    }

    /** copy files from this machine into the open folder. @return how many arrived */
    suspend fun upload(files: List<LocalFile>): Int {
        val folder = _path.value.trimEnd('/')
        var sent = 0
        val timer = Timer()
        val size = Utils.bytesToDisplayString(files.sumOf { it.size })
        log.i("upload: ${fileCount(files.size)} ($size) to ${describeDevice()} $folder: ${describe(files.map { it.name })}")
        files.forEachIndexed { index, file ->
            StatusManager.post("Uploading ${fileCount(files.size)}…", progress = index * 100 / files.size, transfer = true)
            val bytes = readLocalFile(file.path)
            if (bytes == null) {
                log.w("upload: couldn't read ${file.path}")
                StatusManager.post("Couldn't read ${file.name}", isError = true)
                return@forEachIndexed
            }
            DeviceManager.pushFile(deviceId, bytes, "$folder/${file.name}")
                .onSuccess { sent++ }
                .onFailure {
                    log.w("upload: ${file.name}: ${it.message}")
                    StatusManager.post("${file.name}: ${it.message}", isError = true)
                }
        }
        log.i("upload: $sent of ${fileCount(files.size)} to ${describeDevice()} $folder in ${timer.desc()}")
        if (sent > 0) StatusManager.post("Uploaded $sent of ${files.size} to $folder", progress = 100)
        return sent
    }

    /**
     * save a folder and everything under it into the download folder, as a folder of the same name.
     *
     * `find` lists the files rather than walking the tree a sync LIST at a time: one round trip for
     * the whole tree instead of one per folder. An empty folder has no file to carry it, so one
     * doesn't come across.
     *
     * @return the local folder it was saved as
     */
    suspend fun downloadFolder(dir: DeviceFile): Result<String> {
        val root = dir.path.trimEnd('/')
        val timer = Timer()
        log.i("downloadFolder: $root from ${describeDevice()}")
        StatusManager.post("Downloading…", progress = 0, transfer = true)
        val listing = DeviceManager.exec(deviceId, "find ${Utils.shellQuote(root)} -type f")
            .getOrElse {
                log.w("downloadFolder: $root failed after ${timer.desc()}: ${it.message}")
                StatusManager.post("${dir.name}: ${it.message}", isError = true)
                return Result.failure(it)
            }
        val remote = listing.lineSequence().map { it.trim() }.filter { it.startsWith("$root/") }.toList()
        if (remote.isEmpty()) {
            log.w("downloadFolder: $root: no files, ${timer.desc()}")
            StatusManager.post("${dir.name}: nothing to download", isError = true)
            return Result.failure(IllegalStateException("no files in ${dir.name}"))
        }
        // never into a folder already there: a second download of DCIM lands as "DCIM (2)"
        val base = SaveFolders.downloads()?.trimEnd('/', '\\')
        val name = if (base == null) dir.name else generateSequence(1) { it + 1 }
            .map { n -> if (n == 1) dir.name else "${dir.name} ($n)" }
            .first { localFileInfo("$base/$it") == null }
        var saved = 0
        remote.forEachIndexed { index, path ->
            StatusManager.post("Downloading ${fileCount(remote.size)}…", progress = index * 100 / remote.size, transfer = true)
            val relative = path.removePrefix("$root/")
            val bytes = DeviceManager.pullFile(deviceId, path).getOrElse {
                log.w("downloadFolder: $path: ${it.message}")
                return@forEachIndexed
            }
            val ok = if (base == null) {
                val sub = relative.substringBeforeLast('/', "")
                val folder = listOf(PATH_DOWNLOADS, name, sub).filter { it.isNotEmpty() }.joinToString("/")
                StorageManager.writeBytes(folder, relative.substringAfterLast('/'), bytes)
            } else {
                writeLocalFile("$base/$name/$relative", bytes)
            }
            if (ok) saved++ else log.w("downloadFolder: couldn't write $relative")
        }
        val local = if (base == null) StorageManager.getAbsolutePath(PATH_DOWNLOADS, name) ?: name else "$base/$name"
        log.i("downloadFolder: $root: $saved of ${fileCount(remote.size)} to $local in ${timer.desc()}")
        if (saved == remote.size) {
            StatusManager.post("Downloaded ${dir.name}: $saved files", progress = 100)
        } else {
            StatusManager.post("Downloaded $saved of ${remote.size} files from ${dir.name}", isError = true)
        }
        return Result.success(local)
    }

    /** a line before [block] saying what it's about to do and where, and one after with how it went. */
    private suspend fun logged(action: String, what: String, block: suspend () -> Result<Unit>): Result<Unit> {
        val timer = Timer()
        log.i("$action: $what on ${describeDevice()}")
        return block()
            .onSuccess { log.i("$action: done in ${timer.desc()}") }
            .onFailure { log.w("$action: $what failed after ${timer.desc()}: ${it.message}") }
    }

    private fun describeDevice(): String = "${DeviceManager.nameOf(deviceId)} (${Device.serialOf(deviceId)})"

    /** names for a log line, cut short — a select-all in DCIM is thousands of them. */
    private fun describe(names: List<String>): String = names.joinToString(limit = MAX_LOGGED)

    /** what a path is once the slashes are tidy — `/sdcard/` and `//sdcard` are the same folder. */
    private fun normalise(path: String): String {
        val trimmed = path.trim().ifEmpty { "/" }
        val collapsed = trimmed.replace(Regex("/+"), "/")
        return if (collapsed.length > 1) collapsed.trimEnd('/') else collapsed
    }

    companion object {
        /** how many files a log line names before it stops. */
        private const val MAX_LOGGED = 10

        /** "1 file", "3 files" — the count a transfer's running label gives instead of a name. */
        fun fileCount(n: Int): String = if (n == 1) "1 file" else "$n files"

        /** where a browser opens when the device has no [DOWNLOAD_PATH]. */
        const val START_PATH = "/sdcard"

        /** where a browser opens: what's been downloaded on the phone is what gets pulled off it. */
        const val DOWNLOAD_PATH = "/sdcard/Download"
        const val PATH_DOWNLOADS = "downloads"

        /** marks the `id` line in [start]'s probe. */
        private const val ID_PREFIX = "id:"

        /** somewhere every Android version lets the shell write and `pm` read. */
        private const val SCRATCH = "/data/local/tmp"
    }
}

/** folders kept to one click away in Places, across every device — a path, not a device's folder. */
object FileBookmarks {
    private val _paths = MutableStateFlow(load())
    val paths: StateFlow<List<String>> = _paths.asStateFlow()

    fun contains(path: String): Boolean = path in _paths.value

    fun toggle(path: String) {
        _paths.value = if (contains(path)) _paths.value - path else _paths.value + path
        SettingsManager.setString(AppPref.FILES_BOOKMARKS, _paths.value.joinToString("\n"))
    }

    private fun load(): List<String> =
        SettingsManager.getString(AppPref.FILES_BOOKMARKS).orEmpty().lines().filter { it.isNotBlank() }
}

/** which columns the file table shows, and how wide — persisted, like the other two tables. */
object FileTableState {
    private val _widths = MutableStateFlow(load())
    val widths: StateFlow<Map<FileColumn, Dp>> = _widths.asStateFlow()

    // a resize arrives once per pixel of the drag; the file it lands in doesn't need to
    private val widthWrite = Debouncer()

    fun resize(column: FileColumn, width: Dp) {
        _widths.value = _widths.value + (column to width)
        widthWrite.submit {
            val asMap = _widths.value.entries.associate { (key, dp) -> key.name to dp.value.toInt() }
            SettingsManager.setString(AppPref.FILES_COLUMN_WIDTHS, JsonUtils.toJson(asMap) ?: "")
        }
    }

    private fun load(): Map<FileColumn, Dp> =
        JsonUtils.stringToMap<Int>(SettingsManager.getString(AppPref.FILES_COLUMN_WIDTHS))
            .mapNotNull { (name, px) -> Utils.enumFromName<FileColumn>(name)?.let { it to px.dp } }
            .toMap()
}
