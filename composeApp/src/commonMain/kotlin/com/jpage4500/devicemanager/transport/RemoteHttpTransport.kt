package com.jpage4500.devicemanager.transport

import com.jpage4500.devicemanager.adb.*
import com.jpage4500.devicemanager.data.*
import com.jpage4500.devicemanager.manager.*
import com.jpage4500.devicemanager.util.*
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import kotlin.concurrent.*

/**
 * devices reached through a running Device Manager instance, over its HTTP API.
 *
 * This is the route the phone app should ship first: bearer-token auth, no adb client on the phone
 * at all, and it reaches the desktop's whole USB fleet. Both desktops serve these endpoints on port
 * 8765 — `/api/devices`, `/api/execute`, `/api/files/list`, `/api/screenshot` — the Swing app, and
 * this one's Share Devices ([ShareServer]), so a phone reads either the same way.
 *
 * The device list is polled — `/api/info` is a count the server already holds, and `/api/devices` is
 * re-read only when that count moves. A mirrored screen is the one thing here that is **not** polled:
 * it goes over the `/ws/screen` websocket, frames down and taps up on one connection, which is
 * [screenStream]. See docs/ADB-TRANSPORTS.md.
 */
class RemoteHttpTransport(
    /** `http://host:port`, readable so [com.jpage4500.devicemanager.manager.ServerManager] can say
     *  which saved server the app is currently on. */
    val baseUrl: String,
    private val authToken: String,
) : DeviceTransport {

    private val log = LoggerConfig.createLogger("RemoteHttpTransport")

    // the app's client rather than a bare HttpClient(): it accepts the self-signed certificate a
    // Device Manager instance on the LAN will be serving, and its traffic shows up under the
    // "HttpLog" tag with the token redacted out of the URL. see docs/APP-SERVICES.md
    private val client = createHttpClient(useCookies = false)

    override val id: String get() = idOf(baseUrl)

    /**
     * the same host and port as a websocket address.
     *
     * The scheme is not cosmetic: ktor's HttpTimeout plugin leaves a `ws://` request out of the 20s
     * request timeout it applies to everything else, so a stream held open for an hour is a stream
     * and not a failure. A [baseUrl] typed with no scheme at all is one someone entered in Settings.
     */
    private val wsUrl: String
        get() = when {
            baseUrl.startsWith("https://") -> "wss://" + baseUrl.removePrefix("https://")
            baseUrl.startsWith("http://") -> "ws://" + baseUrl.removePrefix("http://")
            else -> "ws://$baseUrl"
        }

    override val label: String get() = SavedServer.keyOf(baseUrl)

    private fun HttpRequestBuilder.auth() {
        header(HttpHeaders.Authorization, "Bearer $authToken")
        header("x-client-name", clientName ?: Branding.shortName)
    }

    /**
     * ask the server who it is — `/api/info`, which answers `{version, deviceCount, serverName}`.
     *
     * the call to make when someone presses Connect, rather than `/api/devices`: it is the cheapest
     * endpoint, a wrong token comes back as a plain 401 rather than as an empty list, and the name
     * it hands back is what the saved entry should be labelled with instead of an IP address.
     *
     * @param quiet leave it out of the http log — the poll in [devices], which asks every few
     *   seconds and buried everything else a client logged
     */
    suspend fun info(quiet: Boolean = false): Result<ServerInfo> = runCatching {
        // every connection starts here, so the name is known before any other request needs it
        if (clientName == null) clientName = ShareHost.hostName() ?: Branding.shortName
        val response = client.get("$baseUrl/api/info") {
            auth()
            if (quiet) quietLog()
        }
        if (response.status == HttpStatusCode.Unauthorized) {
            throw IllegalStateException("wrong auth token")
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("server answered ${response.status.value}")
        }
        val body = response.bodyAsText()
        JsonUtils.fromJson<ServerInfo>(body)
            ?: throw IllegalStateException("that isn't a Device Manager server")
    }

    override suspend fun probe(): Result<String> = info().map { it.serverName ?: label }

    // the name `/api/info` last gave, which the poll in [devices] keeps current
    @Volatile
    private var infoName: String? = null

    /** what the server calls itself, or its address until it has said. */
    override val serverName: String get() = infoName ?: label

    /** everything a row shows is in `/api/devices` already — see [DeviceTransport.hasDeviceDetails]. */
    override val hasDeviceDetails: Boolean get() = true

    // true to start with: a transport is only attached once its `/api/info` has answered
    private val _responding = MutableStateFlow(true)

    /**
     * whether the server answered the last poll in [devices].
     *
     * attached is not the same as answering: a server that stops, or moves to another port, leaves
     * its transport attached and polling, and the Remote Servers dialog said Connected over a
     * device list that had gone empty.
     */
    val responding: StateFlow<Boolean> = _responding.asStateFlow()

    /**
     * poll `/api/info`, and only re-read the device list when it is worth reading.
     *
     * `/api/info` is a device count the server already has in memory, so asking every few seconds
     * costs nothing and a device plugged in at the desk shows up almost at once. `/api/devices` is
     * the expensive one — the server assembled it by talking to every device — so it is re-read when
     * the **count changes**, and otherwise on the same slow timer that governs battery and disk
     * everywhere else in the app. That is the cadence the server's own client uses, and the reason
     * this app runs no shell commands of its own against a Device Manager server.
     */
    override fun devices(): Flow<List<Device>> = flow {
        var knownCount = -1
        var lastFetchMs = 0L
        while (currentCoroutineContext().isActive) {
            val refreshMs =
                SettingsManager.getInt(AppPref.DETAILS_REFRESH_SECS).coerceAtLeast(5) * 1000L
            val result = info(quiet = true)
            if (result.isSuccess != _responding.value) {
                if (result.isSuccess) log.i("devices: $label is answering again")
                else log.w("devices: $label stopped answering: ${result.exceptionOrNull()?.message}")
                _responding.value = result.isSuccess
            }
            val info = result.getOrNull()
            if (info == null) {
                // no point asking for the list from a server that didn't answer for its count — it
                // was a second failed request every poll. the rows go, and come back with the server
                if (knownCount != 0) emit(emptyList())
                knownCount = 0
                delay(INFO_POLL_MS)
                continue
            }
            info.serverName?.takeIf { it.isNotBlank() }?.let { infoName = it }
            val count = info.deviceCount
            val now = DateUtils.nowMs()
            if (count != knownCount || now - lastFetchMs >= refreshMs) {
                val devices = fetchDevices().getOrElse { emptyList() }
                emit(devices)
                // what was actually read, not what the count said, so a disagreement retries
                knownCount = devices.size
                lastFetchMs = now
            }
            delay(INFO_POLL_MS)
        }
    }

    private suspend fun fetchDevices(): Result<List<Device>> = runCatching {
        val body = client.get("$baseUrl/api/devices") { auth() }.bodyAsText()
        parseDevices(body)
    }

    /**
     * `/api/execute`, whose two arguments go in a **JSON body** and not on the query string.
     *
     * The server reads the post body and nothing else, so query parameters come back as a 400
     * "Missing serial or command" — which was every tap on a mirrored screen. It answers with its
     * own `{isSuccess, resultList}` rather than the command's raw output, and this interface's
     * contract is what the command printed, so [parseShellResult] joins the lines back up.
     */
    // a Swing server splits the command on spaces, so a second line would be glued to the last word
    override val supportsMultilineShell: Boolean get() = false

    override suspend fun exec(serial: String, command: String, timeoutMs: Long): Result<String> = runCatching {
        val body = buildJsonObject {
            put("serial", serial)
            put("command", command)
        }
        val response = client.post("$baseUrl/api/execute") {
            // the server waits on the command, so a slow one needs the wait the caller asked for
            timeout { requestTimeoutMillis = maxOf(timeoutMs, AdbStream.EXEC_MS) }
            auth()
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("$command: server answered ${response.status.value}")
        }
        parseShellResult(response.bodyAsText())
    }

    /**
     * `logcat` over `/ws/logs`, gzipped, with the process map on the same socket — [remoteLogcat].
     *
     * This route has no other way to follow a log: `/api/execute` runs a command and answers when it
     * finishes, and `logcat` never finishes. It is also the reason a log window on a phone costs no
     * shell commands at all, since the names for its App column arrive with the lines.
     */
    // `/ws/logs` takes no start time — the server picks it, as the Swing app's always has
    override fun logcat(serial: String, since: String?, zone: String?): Flow<LogBatch> =
        remoteLogcat(client, wsUrl, serial) { auth() }

    override val canStreamLogs: Boolean get() = true

    /** the log socket sends pid -> name itself — see [DeviceTransport.hasProcessNames]. */
    override val hasProcessNames: Boolean get() = true

    override suspend fun properties(serial: String): Result<Map<String, String>> = runCatching {
        val body = client.get("$baseUrl/api/properties") {
            auth()
            parameter("serial", serial)
        }.bodyAsText()
        val root = Json.parseToJsonElement(body)
        root.jsonObject.mapValues { (_, value) -> value.jsonPrimitive.content }
    }

    override suspend fun screenshot(serial: String): Result<ByteArray> = runCatching {
        client.get("$baseUrl/api/screenshot") {
            auth()
            parameter("serial", serial)
        }.body<ByteArray>()
    }

    /**
     * frames over `/ws/screen`, which is what a mirror on this route should use.
     *
     * [screenshot] above is the same picture asked for one frame at a time: a request, a capture and
     * a full-size PNG, four times a second, with every tap a POST of its own behind them. The
     * websocket is one connection carrying JPEG at an interval the server keeps, and input rides
     * back up it — so a tap costs no round trip at all. See [RemoteScreenStream].
     */
    override fun screenStream(serial: String, intervalMs: Long): ScreenStream =
        RemoteScreenStream(client, wsUrl, serial, intervalMs) { auth() }

    override suspend fun listFiles(serial: String, path: String): Result<List<DeviceFile>> =
        runCatching {
            val body = client.get("$baseUrl/api/files/list") {
                auth()
                parameter("serial", serial)
                parameter("path", path)
            }.bodyAsText()
            parseFiles(path, body)
        }

    /**
     * `/api/files/download`, which takes the folder and the name as two parameters rather than one
     * path — the Swing server's shape.
     *
     * no request timeout: the client's 20s is for a JSON answer, and a server has to pull the file
     * off the device before it sends the first byte of it. the socket timeout still catches a stall.
     *
     * progress is the server-to-here leg only: the server holds the whole file before it answers,
     * so the bar sits at nothing while it pulls from the device, then moves as the bytes arrive.
     */
    override suspend fun pullFile(serial: String, path: String, onProgress: (Long) -> Unit): Result<ByteArray> = runCatching {
        val response = client.get("$baseUrl/api/files/download") {
            auth()
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
            onDownload { received, _ -> onProgress(received) }
            parameter("serial", serial)
            parameter("path", path.substringBeforeLast('/', "").ifEmpty { "/" })
            parameter("file", path.substringAfterLast('/'))
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException(response.bodyAsText().ifBlank { "server answered ${response.status.value}" })
        }
        response.body<ByteArray>()
    }

    /** `/api/files/upload`, as a multipart form with the file in a part named `file`, as the Swing client sends it. */
    override suspend fun pushFile(serial: String, bytes: ByteArray, path: String, mode: Int): Result<Unit> = runCatching {
        val name = path.substringAfterLast('/')
        val response = client.post("$baseUrl/api/files/upload") {
            auth()
            timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
            parameter("serial", serial)
            parameter("path", path.substringBeforeLast('/', "").ifEmpty { "/" })
            parameter("file", name)
            setBody(MultiPartFormDataContent(formData {
                append("file", bytes, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"${name.replace("\"", "")}\"")
                })
            }))
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException(response.bodyAsText().ifBlank { "server answered ${response.status.value}" })
        }
    }

    override fun close() {
        client.close()
    }

    /**
     * the server's own JSON, read defensively.
     *
     * Hand-read rather than `@Serializable`, because the shape belongs to the Swing app: it is Gson
     * writing whatever `Device` happens to hold, and a field appearing or changing type there must
     * not stop the list rendering here.
     */
    private fun parseDevices(body: String): List<Device> {
        val root = Json.parseToJsonElement(body)
        val array = when {
            root is JsonArray -> root
            root is JsonObject && root["devices"] is JsonArray -> root["devices"]!!.jsonArray
            else -> return emptyList()
        }
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val serial = obj.text("serial") ?: return@mapNotNull null
            Device(
                serial = serial,
                state = if (obj.bool("isOnline") != false) DeviceState.DEVICE else DeviceState.OFFLINE,
                model = obj.text("model"),
                nickname = obj.text("nickname"),
                os = obj.text("os"),
                sdk = obj.text("sdk"),
                carrier = obj.text("carrier"),
                timezone = obj.text("timezone"),
                phone = obj.text("phone"),
                imei = obj.text("imei"),
                batteryLevel = obj.text("batteryLevel")?.toIntOrNull(),
                // absent from the Swing server, whose devices are then taken to have one
                hasBattery = obj.bool("hasBattery") != false,
                powerStatus = obj.powerStatus(),
                freeSpace = obj.text("freeSpace")?.toLongOrNull(),
                totalSpace = obj.text("totalSpace")?.toLongOrNull(),
                customProperties = obj.stringMap("customPropertyMap"),
                bootTimeMs = obj.text("bootTimeMs")?.toLongOrNull(),
                isBooted = obj.bool("isBooted") != false,
                lastUpdateMs = obj.text("lastUpdateMs")?.toLongOrNull(),
            )
        }
    }

    /**
     * what a command printed, out of the server's `{isSuccess, resultList}`.
     *
     * `isSuccess` is whether the server could *run* the command, not the command's exit status, so
     * a false is a failure of this call and whatever it did print is the message. A body that isn't
     * that shape is handed back as-is rather than thrown away.
     */
    private fun parseShellResult(body: String): String {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return body
        val output = (root["resultList"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.joinToString("\n")
            .orEmpty()
        if (root.bool("isSuccess") == false) {
            throw IllegalStateException(output.ifEmpty { "the server couldn't run it" })
        }
        return output
    }

    private fun parseFiles(parent: String, body: String): List<DeviceFile> {
        val root = Json.parseToJsonElement(body)
        val array = when {
            root is JsonArray -> root
            root is JsonObject && root["files"] is JsonArray -> root["files"]!!.jsonArray
            else -> return emptyList()
        }
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.text("name") ?: return@mapNotNull null
            DeviceFile(
                name = name,
                path = obj.text("path") ?: "$parent/$name",
                size = obj.text("size")?.toLongOrNull() ?: 0,
                // a Swing server says `dateMs`; this app's own says both
                modifiedMs = (obj.text("date") ?: obj.text("dateMs"))?.toLongOrNull() ?: 0,
                mode = obj.text("mode")?.toIntOrNull() ?: obj.fileType(),
            )
        }
    }

    /**
     * the type a Swing server's `DeviceFile` gives as booleans, as the mode bits this app reads it from.
     * Without it every folder on a Swing server listed as a file and couldn't be opened.
     */
    private fun JsonObject.fileType(): Int = when {
        bool("isDirectory") == true -> AdbFileMode.S_IFDIR
        bool("isSymbolicLink") == true -> AdbFileMode.S_IFLNK
        else -> AdbFileMode.S_IFREG
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.stringMap(key: String): Map<String, String> =
        (this[key] as? JsonObject)
            ?.mapNotNull { (name, value) ->
                (value as? JsonPrimitive)?.contentOrNull?.let { name to it }
            }
            ?.toMap()
            .orEmpty()

    /**
     * the server's `POWER_AC` and friends, which are this app's [PowerStatus] with a prefix.
     *
     * read from `batteryInfo` when the top-level field is missing: both carry it, and Gson omits
     * whichever happens to be null.
     */
    private fun JsonObject.powerStatus(): PowerStatus {
        val name = text("powerStatus")
            ?: (this["batteryInfo"] as? JsonObject)?.text("powerStatus")
            ?: return PowerStatus.NONE
        return runCatching { PowerStatus.valueOf(name.removePrefix("POWER_")) }
            .getOrDefault(PowerStatus.NONE)
    }

    companion object {
        /** the connection id a Device Manager instance at [baseUrl] has, without building one. */
        fun idOf(baseUrl: String): String = SavedServer.connectionIdOf(SavedServer.keyOf(baseUrl))

        /**
         * how often the server is asked how many devices it has.
         *
         * cheap enough to do often — it is an in-memory count — and it is what makes a device
         * plugged in at the desk appear here within a few seconds rather than on the slow timer.
         */
        private const val INFO_POLL_MS = 5_000L

        /**
         * what this app tells a server it is — the `x-client-name` header, which names it in the
         * server's client list. this machine's name, as the Swing client sent; resolved once, since
         * on a Mac it is a `scutil` call.
         */
        @Volatile
        private var clientName: String? = null
    }
}
