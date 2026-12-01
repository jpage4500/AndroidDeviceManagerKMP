# Share Devices

The desktop serving its devices to other copies of the app — a phone on the same Wi-Fi, a laptop on
the VPN, a Swing app at another desk. The KMP port of the Swing app's `RemoteServerManager` /
`RemoteHttpServer` and its Share Devices dialog. **Desktop only**: the phone is this server's
client ([`RemoteHttpTransport`](../composeApp/src/commonMain/kotlin/com/jpage4500/devicemanager/transport/RemoteHttpTransport.kt)),
not a host.

## The protocol is the Swing app's

Endpoint for endpoint, message for message:
`AndroidDeviceManager/docs/SERVER_API.md` is the reference, and anything that reads a Swing server
reads this one — this app's phone, a Swing app's Connect Remote Server, `curl`. The default port is
**8765**, the token is 16 letters and digits, and a client finds it through the same
`adm://<base64 of {"host","port","token","name"}>` string, as text or as a QR code.

| | |
|---|---|
| `/api/info` `/api/devices` | name and count; every device this machine reaches itself |
| `/api/properties` `/api/setproperty` | `getprop`, and the app's own custom properties |
| `/api/execute` `/api/install` | a shell command as `{isSuccess, resultList}`; one APK on several devices |
| `/api/files/list` `/download` `/upload` | the file explorer; uploads raw or `multipart/form-data` |
| `/api/screenshot` | one PNG, after waking the screen |
| `/ws/logs` | logcat, gzipped JSON batches every 500ms, plus the pid → name map |
| `/ws/screen` | stills (PNG, or JPEG with `compress=true`) with input back up the same socket |

Where `SERVER_API.md` lists a Swing quirk under "Gotchas", this follows the documented contract
instead: `/api/install`'s ✅/❌ are per device, and **every** device-scoped endpoint refuses a serial
this machine reached through another server.

`/api/files/list` answers in both shapes at once — the Swing `DeviceFile` fields (`dateMs`,
`permissions`, `isDirectory`) and the `path`/`date`/`mode` this app's client reads. Gson ignores
what it doesn't know, so one list serves both. The client now also reads the Swing names, so this
app's phone lists folders correctly on a **Swing** server too, which it didn't before.

## Headless

The Swing app's `--server` mode, same arguments — for a Linux box under a desk of USB hubs:

```
java -jar adm-all.jar --server --port 8765 --token "my-secret-token"
```

- No window, no tray: `main()` hands off to `runHeadless` in `HeadlessServer.kt` before Compose
  starts. A machine with no display (`GraphicsEnvironment.isHeadless()`, Linux over ssh) goes there
  without `--server`.
- `--port` and `--token` are optional and saved on a successful start, as the dialog saves them;
  without them it uses the saved ones, and a token is generated if none was ever set.
- The log prints the name, token, port and one `adm://` string per network — on stdout and in the
  log file.
- It skips the background update check and `autoStart`, so a saved port never wins over `--port`.
- Toasts are off (`ToastManager.headless`), string lookup included: resolving a `Res.string` loads
  skiko's native library for the system theme, which needs `libGL.so.1`, and a server usually
  lacks it. Code that runs headless must not call `getString(Res.string…)` itself — pass the
  resource to `ToastManager.showToast` instead.
- `--log-level verbose|debug|info|warn|error` sets the log file's level for that run, over the
  debug-mode setting. Not saved — the service passes it again every start.

### On a Linux server: `scripts/run-headless.sh`

The Swing app's script, pointed at this repo: it downloads `adm-all.jar` from the Latest release
(`build-desktop.sh` uploads it beside jDeploy's installers) and runs it with `--server`.

```
curl -fsSL https://raw.githubusercontent.com/jpage4500/AndroidDeviceManagerKMP/main/scripts/run-headless.sh \
    | bash -s -- --port 8765 --install-service
```

- `--install-service` installs a systemd service that starts at boot, and a nightly timer that
  restarts it when a newer release is out. `--uninstall-service` removes both; `--logs` follows the
  journal, or `~/.android-device-manager/logs/device-manager.log` when it isn't a service.
- The service name (`android-device-manager`) and install folder (`~/android-device-manager`) are
  the Swing script's, so running this on a Swing headless box replaces that server in place. The
  token doesn't carry over — the Swing app keeps its settings elsewhere — so pass the old one with
  `--token` to keep its clients connected.
- Needs Java 17+ and `adb` on `PATH`.
- `--local` runs the jar already in the install folder and never touches GitHub; a service
  installed with it carries it and gets no update timer.
- `--tz America/New_York` runs the server in that zone without changing the machine's, so its log
  times read in local time on a box left on UTC for its other services. A service carries it. The
  zone is checked against `/usr/share/zoneinfo` first: java takes a misspelled one as GMT silently.

### Trying a dev build: `scripts/deploy-headless.sh`

Builds `adm-all.jar` and copies it with `run-headless.sh` to `jpage@192.168.0.160:~/android-device-manager/`
(override with `user@host [dir]`, or `ADM_DEPLOY_HOST` / `ADM_DEPLOY_DIR`). It deletes the folder's
`.version`, so a later run without `--local` downloads the release rather than taking this jar for
it. `--run` starts it over ssh; otherwise run `~/android-device-manager/run-headless.sh --local` there.
`--skip-build` copies the jar already built. Files go up to a staging folder and are moved over the
live ones, since rewriting the jar under a running JVM crashes it; when the `android-device-manager`
service is installed it then restarts it (asking for sudo), which is how a service install is
updated. A service that doesn't run that folder with `--local` — one installed from a release — is
reinstalled with `--local` instead, since a plain restart would download the release over the jar;
`run-headless.sh --install-service` puts it back on releases.

## Where the code is

| File | Source set | What |
|---|---|---|
| `manager/ShareServer.kt` | commonMain | State, settings, the token check, which devices are shared, the client list |
| `util/ShareHost.kt` | commonMain `expect` | start / stop / networks / host name; `supported` is false off the desktop |
| `ui/screen/ShareDialog.kt` | commonMain | The dialog and its QR window; the sidebar's **Share** row opens it |
| `server/ShareHttp.kt` | desktopMain | HTTP/1.1 + websocket over ktor-network |
| `server/ShareApi.kt` | desktopMain | The endpoints, answered from `DeviceManager` |
| `server/ShareLogStream.kt` | desktopMain | `/ws/logs` |
| `server/ShareScreenStream.kt` | desktopMain | `/ws/screen`, frame encoding (ImageIO), and the stay-awake hold |
| `util/ShareHost.desktop.kt` | desktopMain | The listener's lifecycle, and the network list with its Wi-Fi/VPN labels |
| `HeadlessServer.kt` | desktopMain | `--server`: the server with no window, and the connection info it logs |

Everything answers from **`DeviceManager`**: the device list the table shows, `exec`, `logcat`,
`screenshot`, `listFiles`. So nothing about a shared device is fetched twice, and a remote client's
`/api/devices` is the desk's table, battery and all, without one extra shell command.

## Why not ktor-server

It was the obvious choice and it measured **4.5 MB of new jar** on the desktop: ktor-server-core
(0.95 MB), Typesafe Config (0.3 MB), CIO and websockets (0.17 MB) — and **kotlin-reflect (3.1 MB)**,
which nothing else in the app pulls in. That is more than the adb libraries this project turned
down for their weight.

Everything a server needs is already shipped for the client: **ktor-network**'s sockets,
**ktor-http-cio**'s `parseRequest` and `parseHttpBody`, and **ktor-websockets**' `RawWebSocket`
frame codec. `ShareHttp.kt` is the glue — accept, parse, answer, upgrade — at no jar cost, and it
is coroutines throughout, so 45 open log sockets are 45 suspended coroutines rather than 45 threads.

Two things it does itself that a framework would have:

- **Ping, pong and close.** `RawWebSocket` hands every frame up; `DefaultWebSocketSession` would
  answer the control ones, but starting it is `@InternalAPI`. So `ShareHttp` answers pings, sends
  its own every 30s, and does the close handshake — and handlers see only text messages.
- **Multipart.** Just enough to take the `file` part out of a form, which is how the Swing client
  uploads.

NanoHTTPD, which the Swing app uses, was the other candidate: small, but thread-per-connection,
Java, and unmaintained since 2016.

## Behaviours worth knowing

- **Only this machine's devices are shared.** Devices this desktop reads through another server are
  left out, so two desks sharing with each other don't advertise each other's devices back.
- **It comes back at launch.** Started once, it starts again next time with the same port and token
  (`SHARE_ENABLED`, `SHARE_PORT`, `SHARE_TOKEN`), so a phone that scanned the code keeps working.
  Stop Server is what turns that off.
- **The address is picked in the dialog**, not in a prompt per click as in Swing. Addresses are
  listed LAN-first, and the first LAN one is chosen — the only kind a phone on the same Wi-Fi can
  reach. VPN, Wi-Fi and Ethernet labels come from the interface name, and on a Mac from
  `networksetup -listallhardwareports`. Container bridges — docker's `docker0`, `br-…` and `veth…`,
  libvirt, LXC, podman, kubernetes CNI — aren't listed: nothing off the machine can reach them.
- **The server's name** is what was typed, or else the computer's own: `scutil --get ComputerName`
  on a Mac, `COMPUTERNAME` on Windows, the host name elsewhere.
- **A client names itself the same way** in its `x-client-name` header, which is what the server's
  client list shows — as the Swing client did. A phone sends its device name: Android's
  `device_name` setting or else the model, and on iOS `UIDevice.name`, which is just "iPhone" since
  iOS 16. Clients are keyed by IP and the latest name wins. The log gets an info line when a client
  is new, changes its name, or comes back after 2 minutes of silence — never for routine polls.
- **A screen stream wakes the device and keeps it awake** (`stay_on_while_plugged_in` = 7), and
  puts the old value back when the last stream of that device closes — counted, since two clients
  can watch one device.
- **A refused websocket opens first, then closes.** A bad token or unknown device completes the
  upgrade, sends `{"type":"error"}` and closes with 1008 — the Swing behaviour its clients expect.
- **A log stream ends when the device's logcat does**, with an `error` message, rather than sitting
  open and silent. The pid → name map is re-read every 10s and sent only when it changed.
  The log has an info line when a log or screen stream opens and another when it closes, with how
  long it ran and the lines or frames sent.
- **Anything that changes a device is logged at info**, with the client's IP: every `/api/execute`
  command in full (a client's deletes, renames and uninstalls arrive as shell commands), each
  `/api/install`, and each file download and upload with its path and size. Reads — the device
  list, properties, a folder listing — are verbose-only.
- **No TLS.** As with the Swing server, the token is the only protection: a LAN/VPN service.
