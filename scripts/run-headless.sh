#!/usr/bin/env bash
#
# Download the latest adm-all.jar from GitHub releases and run it
# in headless server mode. Safe to re-run - it only downloads when the installed
# version is out of date.
#
#   curl -fsSL https://raw.githubusercontent.com/jpage4500/AndroidDeviceManagerKMP/main/scripts/run-headless.sh | bash -s -- --port 8765
#
# Add --install-service to run it as a systemd service that starts at boot.
#
set -euo pipefail

REPO="jpage4500/AndroidDeviceManagerKMP"
ASSET="adm-all.jar"
SELF="run-headless.sh"
INSTALL_DIR=""
TAG=""
FORCE=0
DOWNLOAD_ONLY=0
CHECK_UPDATE=0
INSTALL_SERVICE=0
UNINSTALL_SERVICE=0
SHOW_LOGS=0
LOCAL=0
# the Swing app's service name and install folder: installing this over a Swing headless server
# replaces it in place rather than leaving two servers fighting over one port
SERVICE="android-device-manager"
UNIT_DIR="/etc/systemd/system"
PORT=""
TOKEN=""
LOG_LEVEL=""
TIME_ZONE=""
APP_ARGS=()

usage() {
    cat <<EOF
Usage: $SELF [options] [-- extra app args]

  -d, --dir DIR        install into DIR (default: the folder the jar is already in,
                       else \$ADM_HOME, else \$HOME/android-device-manager)
      --port PORT      port to serve on (default: 8765, or whatever was used last)
      --token TOKEN    shared secret clients authenticate with (generated if never set)
      --tag TAG        install a specific release tag (default: latest)
      --local          run the jar already in the install folder, never touching GitHub
                       (a dev build copied in by deploy-headless.sh)
      --log-level LVL  log file detail: verbose, debug, info (default), warn, error
      --tz ZONE        time zone for the server alone, e.g. America/New_York - its log
                       times read in ZONE without changing the machine's (default: the system's)
  -f, --force          re-download even if that version is already installed
      --download-only  install the jar but don't start it
      --check-update   exit 0 if a newer release than the installed one is out, else 1
      --install-service    run as a systemd service that starts at boot and picks up
                           new releases nightly (keeps the other options given)
      --uninstall-service  stop and remove the systemd service
      --logs           follow the server's log (ctrl-c to stop)
  -h, --help          show this help

Set GITHUB_TOKEN to raise the API rate limit or reach a private repo.
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        -d|--dir)        INSTALL_DIR="${2:?--dir needs a directory}"; shift 2 ;;
        --port)          PORT="${2:?--port needs a port}"; shift 2 ;;
        --token)         TOKEN="${2:?--token needs a token}"; shift 2 ;;
        --tag)           TAG="${2:?--tag needs a tag}"; shift 2 ;;
        --local)         LOCAL=1; shift ;;
        --log-level)     LOG_LEVEL="${2:?--log-level needs a level}"; shift 2 ;;
        --tz)            TIME_ZONE="${2:?--tz needs a zone, e.g. America/New_York}"; shift 2 ;;
        -f|--force)      FORCE=1; shift ;;
        --download-only) DOWNLOAD_ONLY=1; shift ;;
        --check-update)  CHECK_UPDATE=1; shift ;;
        --install-service)   INSTALL_SERVICE=1; shift ;;
        --uninstall-service) UNINSTALL_SERVICE=1; shift ;;
        --logs)          SHOW_LOGS=1; shift ;;
        -h|--help)       usage; exit 0 ;;
        --)              shift; APP_ARGS+=("$@"); break ;;
        *)               echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
    esac
done

PINNED_TAG="$TAG"

# a typo'd zone isn't an error to java - it silently runs on UTC - so catch it here
if [ -n "$TIME_ZONE" ] && [ -d /usr/share/zoneinfo ] && [ ! -f "/usr/share/zoneinfo/$TIME_ZONE" ]; then
    echo "--tz: unknown time zone '$TIME_ZONE' (see timedatectl list-timezones)" >&2
    exit 2
fi

if [ "$SHOW_LOGS" -eq 1 ]; then
    if [ -f "$UNIT_DIR/$SERVICE.service" ] && command -v journalctl >/dev/null; then
        exec journalctl -u "$SERVICE" -n 200 -f
    fi
    # not a service - the app's own log file
    LOG_FILE="$HOME/.android-device-manager/logs/device-manager.log"
    [ -f "$LOG_FILE" ] || { echo "no log yet: $LOG_FILE" >&2; exit 1; }
    exec tail -n 200 -F "$LOG_FILE"
fi

if [ "$INSTALL_SERVICE" -eq 1 ] || [ "$UNINSTALL_SERVICE" -eq 1 ]; then
    command -v systemctl >/dev/null || { echo "systemd is required to install a service" >&2; exit 1; }
    if [ "$(id -u)" -eq 0 ] && [ -n "${SUDO_USER:-}" ]; then
        echo "run this without sudo - it asks for sudo when it needs it" >&2
        exit 1
    fi
    if [ "$(id -u)" -eq 0 ]; then SUDO=""; else SUDO="sudo"; fi
fi

if [ "$UNINSTALL_SERVICE" -eq 1 ]; then
    $SUDO systemctl disable --now "$SERVICE-update.timer" "$SERVICE.service" 2>/dev/null || true
    $SUDO rm -f "$UNIT_DIR/$SERVICE.service" "$UNIT_DIR/$SERVICE-update.service" "$UNIT_DIR/$SERVICE-update.timer"
    $SUDO systemctl daemon-reload
    echo "removed the $SERVICE service (the installed jar was left in place)"
    exit 0
fi

# install next to an existing jar so updates land where the app already runs from
if [ -z "$INSTALL_DIR" ]; then
    if [ -n "${ADM_HOME:-}" ]; then
        INSTALL_DIR="$ADM_HOME"
    else
        # piped from curl - there's no script file, so use the current directory
        if [ -n "${BASH_SOURCE[0]:-}" ] && [ -f "${BASH_SOURCE[0]}" ]; then
            SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
        else
            SCRIPT_DIR="$PWD"
        fi
        if [ -f "$SCRIPT_DIR/$ASSET" ]; then
            INSTALL_DIR="$SCRIPT_DIR"
            echo "found an existing install in $INSTALL_DIR"
        else
            INSTALL_DIR="$HOME/android-device-manager"
        fi
    fi
fi

command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }

api() {
    if [ -n "${GITHUB_TOKEN:-}" ]; then
        curl -fsSL -H "Authorization: Bearer $GITHUB_TOKEN" "$@"
    else
        curl -fsSL "$@"
    fi
}

JAR="$INSTALL_DIR/$ASSET"
STAMP="$INSTALL_DIR/.version"

# resolve the release tag - a local jar has none, and must not be replaced by a download
if [ "$LOCAL" -eq 1 ]; then
    [ -f "$JAR" ] || { echo "--local: no jar at $JAR" >&2; exit 1; }
    if [ "$CHECK_UPDATE" -eq 1 ]; then echo "up to date"; exit 1; fi
    echo "running the local jar $JAR"
elif [ -z "$TAG" ]; then
    echo "looking up latest release of $REPO..."
    if JSON=$(api "https://api.github.com/repos/$REPO/releases/latest"); then
        if command -v jq >/dev/null; then
            TAG=$(printf '%s' "$JSON" | jq -r '.tag_name')
        else
            TAG=$(printf '%s' "$JSON" | grep -o '"tag_name"[[:space:]]*:[[:space:]]*"[^"]*"' | head -1 | sed 's/.*"\([^"]*\)"$/\1/')
        fi
    elif [ -f "$JAR" ]; then
        # offline at boot - keep running whatever is already installed
        echo "WARNING: couldn't reach GitHub, staying on the installed version"
    else
        echo "failed to reach the GitHub API and nothing is installed yet" >&2
        exit 1
    fi
fi

if [ "$CHECK_UPDATE" -eq 1 ]; then
    if [ -n "$TAG" ] && [ "$TAG" != "null" ] && [ "$TAG" != "$(cat "$STAMP" 2>/dev/null)" ]; then
        echo "update available: $TAG"
        exit 0
    fi
    echo "up to date"
    exit 1
fi

if [ "$LOCAL" -eq 1 ]; then
    :
elif [ -n "$TAG" ] && [ "$TAG" != "null" ]; then
    if [ "$FORCE" -eq 0 ] && [ -f "$JAR" ] && [ -f "$STAMP" ] && [ "$(cat "$STAMP")" = "$TAG" ]; then
        echo "$TAG is already installed at $JAR"
    else
        mkdir -p "$INSTALL_DIR"
        URL="https://github.com/$REPO/releases/download/$TAG/$ASSET"
        TMP=$(mktemp "$INSTALL_DIR/.$ASSET.XXXXXX")
        trap 'rm -f "$TMP"' EXIT

        echo "downloading $TAG..."
        api -o "$TMP" "$URL" || { echo "download failed: $URL" >&2; exit 1; }

        # a jar is a zip - anything else means we got an error page
        [ "$(head -c 2 "$TMP")" = "PK" ] || { echo "downloaded file is not a jar" >&2; exit 1; }

        mv -f "$TMP" "$JAR"
        chmod 644 "$JAR"
        trap - EXIT
        printf '%s\n' "$TAG" > "$STAMP"
        echo "installed $TAG -> $JAR"
    fi
elif [ ! -f "$JAR" ]; then
    echo "could not determine the release tag" >&2
    exit 1
fi

command -v adb >/dev/null || echo "WARNING: adb not found on PATH - install android-tools-adb"

if [ "$DOWNLOAD_ONLY" -eq 1 ]; then
    echo "run it with: java -Djava.awt.headless=true -jar $JAR --server"
    exit 0
fi

# java 17+ is required to run the jar
command -v java >/dev/null || { echo "java not found on PATH - install openjdk-17-jre-headless or newer" >&2; exit 1; }
JAVA_VER=$(java -version 2>&1 | head -1 | sed 's/.*version "\([0-9]*\).*/\1/')
case "$JAVA_VER" in
    ''|*[!0-9]*) echo "WARNING: could not determine the java version" ;;
    *) [ "$JAVA_VER" -ge 17 ] || { echo "java $JAVA_VER found - 17 or newer is required" >&2; exit 1; } ;;
esac

[ -n "$LOG_LEVEL" ] && APP_ARGS=(--log-level "$LOG_LEVEL" "${APP_ARGS[@]+"${APP_ARGS[@]}"}")
[ -n "$PORT" ] && APP_ARGS=(--port "$PORT" "${APP_ARGS[@]+"${APP_ARGS[@]}"}")
[ -n "$TOKEN" ] && APP_ARGS=(--token "$TOKEN" "${APP_ARGS[@]+"${APP_ARGS[@]}"}")

if [ "$INSTALL_SERVICE" -eq 1 ]; then
    # quote a value for a unit file; ExecStart lines also need $ doubled
    unit_quote() {
        local v="$1" b='\' q='"' p='%' d='$'
        v=${v//"$b"/"$b$b"}
        v=${v//"$q"/"$b$q"}
        v=${v//"$p"/"$p$p"}
        if [ "${2:-}" = "exec" ]; then v=${v//"$d"/"$d$d"}; fi
        printf '"%s"' "$v"
    }

    # the service runs a copy of this script kept next to the jar
    SCRIPT="$INSTALL_DIR/$SELF"
    if [ -n "${BASH_SOURCE[0]:-}" ] && [ -f "${BASH_SOURCE[0]}" ]; then
        [ "${BASH_SOURCE[0]}" -ef "$SCRIPT" ] || cp -f "${BASH_SOURCE[0]}" "$SCRIPT"
    else
        api -o "$SCRIPT" "https://raw.githubusercontent.com/$REPO/main/scripts/$SELF"
    fi
    chmod 755 "$SCRIPT"

    EXEC="$(unit_quote "$SCRIPT" exec) --dir $(unit_quote "$INSTALL_DIR" exec)"
    RUN_ARGS=""
    [ -n "$PINNED_TAG" ] && RUN_ARGS=" --tag $(unit_quote "$PINNED_TAG" exec)"
    [ "$LOCAL" -eq 1 ] && RUN_ARGS="$RUN_ARGS --local"
    [ -n "$TIME_ZONE" ] && RUN_ARGS="$RUN_ARGS --tz $(unit_quote "$TIME_ZONE" exec)"
    RUN_ARGS="$RUN_ARGS --"
    for a in "${APP_ARGS[@]+"${APP_ARGS[@]}"}"; do RUN_ARGS="$RUN_ARGS $(unit_quote "$a" exec)"; done
    SVC_USER=$(id -un)
    # systemd's default PATH won't find adb/java installed via brew, sdkmanager, etc
    SVC_ENV="Environment=$(unit_quote "PATH=$PATH")"
    SYSTEMCTL=$(command -v systemctl)

    $SUDO tee "$UNIT_DIR/$SERVICE.service" >/dev/null <<EOF
[Unit]
Description=Android Device Manager headless server
Wants=network-online.target
After=network-online.target
StartLimitIntervalSec=0

[Service]
User=$SVC_USER
$SVC_ENV
ExecStart=$EXEC$RUN_ARGS
Restart=always
RestartSec=10
SuccessExitStatus=143

[Install]
WantedBy=multi-user.target
EOF

    $SUDO tee "$UNIT_DIR/$SERVICE-update.service" >/dev/null <<EOF
[Unit]
Description=Restart Android Device Manager when a new release is out

[Service]
Type=oneshot
User=$SVC_USER
$SVC_ENV
ExecCondition=$EXEC --check-update
ExecStart=+$SYSTEMCTL try-restart $SERVICE.service
EOF

    $SUDO tee "$UNIT_DIR/$SERVICE-update.timer" >/dev/null <<EOF
[Unit]
Description=Nightly Android Device Manager update check

[Timer]
OnCalendar=*-*-* 04:00:00
RandomizedDelaySec=30min
Persistent=true

[Install]
WantedBy=timers.target
EOF

    $SUDO systemctl daemon-reload
    $SUDO systemctl enable "$SERVICE.service"
    $SUDO systemctl restart "$SERVICE.service"
    if [ -z "$PINNED_TAG" ] && [ "$LOCAL" -eq 0 ]; then
        $SUDO systemctl enable --now "$SERVICE-update.timer"
    else
        # pinned to a tag or a local jar - nothing to update to
        $SUDO systemctl disable --now "$SERVICE-update.timer" 2>/dev/null || true
    fi

    echo
    echo "installed the $SERVICE service (runs as $SVC_USER, starts at boot)"
    echo "  status: systemctl status $SERVICE"
    echo "  logs:   $SCRIPT --logs   (connection string and token print at startup)"
    echo "  remove: $SCRIPT --uninstall-service"
    exit 0
fi

# a property rather than TZ in the environment: the JVM reads that one the same way everywhere
JAVA_OPTS=(-Djava.awt.headless=true)
[ -n "$TIME_ZONE" ] && JAVA_OPTS+=("-Duser.timezone=$TIME_ZONE")

echo "starting server (ctrl-c to stop)..."
exec java "${JAVA_OPTS[@]}" -jar "$JAR" --server "${APP_ARGS[@]+"${APP_ARGS[@]}"}"
