#!/usr/bin/env bash
#
# Install or update scrcpy from its own GitHub release: the self-contained build, which carries its
# own ffmpeg and SDL and so needs nothing from Homebrew. Safe to re-run: it only downloads when the
# installed version is out of date.
#
#   curl -fsSL https://raw.githubusercontent.com/jpage4500/AndroidDeviceManagerKMP/main/scripts/install-scrcpy.sh | bash
#
# Installs to ~/.local/share/scrcpy/<version>, with a `scrcpy` command in ~/.local/bin, which the app
# looks in before Homebrew. macOS (Intel or Apple silicon) and Linux x86_64.
#
set -euo pipefail

REPO="Genymobile/scrcpy"
INSTALL_DIR="$HOME/.local/share/scrcpy"
BIN_DIR="$HOME/.local/bin"
TAG=""
FORCE=0
CHECK=0
KEEP_ADB=0
EDIT_PATH=1
# marks the files this script writes, so a re-run can tell them from someone else's
MARKER="# added by install-scrcpy.sh"

usage() {
    cat <<EOF
Usage: install-scrcpy.sh [options]

  --version TAG   install this release (e.g. v3.3.4) instead of the latest
  --check         say what's installed and what's latest, and change nothing
  --force         reinstall even when up to date, and replace a scrcpy in the bin folder
                  that this script didn't write
  --keep-adb      use the adb inside the release instead of the one already on this machine
  --no-path       don't add the bin folder to PATH in your shell's startup file
  --dir DIR       where releases go (default: $INSTALL_DIR)
  --bin DIR       where the scrcpy command goes (default: $BIN_DIR)
  -h, --help      show this help
EOF
}

while [ $# -gt 0 ]; do
    case "$1" in
        --version)  TAG="${2:?--version needs a tag}"; shift ;;
        --check)    CHECK=1 ;;
        --force)    FORCE=1 ;;
        --keep-adb) KEEP_ADB=1 ;;
        --no-path)  EDIT_PATH=0 ;;
        --dir)      INSTALL_DIR="${2:?--dir needs a folder}"; shift ;;
        --bin)      BIN_DIR="${2:?--bin needs a folder}"; shift ;;
        -h|--help)  usage; exit 0 ;;
        *)          echo "unknown option: $1" >&2; usage >&2; exit 1 ;;
    esac
    shift
done

fail() { echo "❌ $*" >&2; exit 1; }

# the release asset for this machine. a shell under Rosetta reports x86_64 on Apple silicon, so ask
# the hardware rather than uname
OS="$(uname -s)"
case "$OS" in
    Darwin)
        if [ "$(sysctl -n hw.optional.arm64 2>/dev/null || echo 0)" = "1" ]; then
            PLATFORM="macos-aarch64"
        else
            PLATFORM="macos-x86_64"
        fi
        ;;
    Linux)
        [ "$(uname -m)" = "x86_64" ] || fail "scrcpy publishes no Linux build for $(uname -m)"
        PLATFORM="linux-x86_64"
        ;;
    *)
        fail "scrcpy publishes no release build for $OS"
        ;;
esac

sha256() {
    if command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | awk '{print $1}'
    else
        sha256sum "$1" | awk '{print $1}'
    fi
}

# the tag /releases/latest redirects to, so there's no API rate limit and no JSON to parse
latestTag() {
    curl -fsSI "https://github.com/$REPO/releases/latest" | tr -d '\r' \
        | awk 'tolower($1) == "location:" {print $2}' | sed 's|.*/tag/||' | tail -n 1
}

INSTALLED="$(cat "$INSTALL_DIR/VERSION" 2>/dev/null || true)"
if [ -z "$TAG" ]; then
    TAG="$(latestTag)"
    [ -n "$TAG" ] || fail "couldn't find scrcpy's latest release, check the network"
fi
case "$TAG" in v*) ;; *) TAG="v$TAG" ;; esac

if [ "$CHECK" -eq 1 ]; then
    echo "installed: ${INSTALLED:-none}"
    echo "latest:    $TAG"
    exit 0
fi

WRAPPER="$BIN_DIR/scrcpy"
if [ -e "$WRAPPER" ] && ! grep -qF "$MARKER" "$WRAPPER" 2>/dev/null && [ "$FORCE" -eq 0 ]; then
    fail "$WRAPPER exists and this script didn't write it. Move it aside or re-run with --force."
fi

DEST="$INSTALL_DIR/$TAG"
if [ "$INSTALLED" = "$TAG" ] && [ -x "$DEST/scrcpy" ] && [ -x "$WRAPPER" ] && [ "$FORCE" -eq 0 ]; then
    echo "✅ scrcpy $TAG is up to date ($WRAPPER)"
    exit 0
fi

echo "installing scrcpy $TAG ($PLATFORM)${INSTALLED:+, replacing $INSTALLED}"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
NAME="scrcpy-$PLATFORM-$TAG"
BASE="https://github.com/$REPO/releases/download/$TAG"

curl -fL --progress-bar -o "$TMP/$NAME.tar.gz" "$BASE/$NAME.tar.gz" \
    || fail "couldn't download $NAME.tar.gz (is $TAG a scrcpy release with a $PLATFORM build?)"

# checked against the release's own list. releases from before SHA256SUMS.txt existed install
# unchecked, with a warning, since --version can name one
if curl -fsSL -o "$TMP/SHA256SUMS.txt" "$BASE/SHA256SUMS.txt" 2>/dev/null; then
    EXPECTED="$(awk -v f="$NAME.tar.gz" '$2 == f {print $1}' "$TMP/SHA256SUMS.txt")"
    [ -n "$EXPECTED" ] || fail "$NAME.tar.gz isn't listed in the release's SHA256SUMS.txt"
    ACTUAL="$(sha256 "$TMP/$NAME.tar.gz")"
    [ "$EXPECTED" = "$ACTUAL" ] || fail "checksum mismatch for $NAME.tar.gz (expected $EXPECTED, got $ACTUAL)"
    echo "checksum ok"
else
    echo "⚠️  $TAG has no SHA256SUMS.txt, so the download isn't verified"
fi

tar xzf "$TMP/$NAME.tar.gz" -C "$TMP"
[ -x "$TMP/$NAME/scrcpy" ] || fail "the archive doesn't hold $NAME/scrcpy; its layout may have changed"

mkdir -p "$INSTALL_DIR"
rm -rf "$DEST"
mv "$TMP/$NAME" "$DEST"
# the build is unsigned; a curl download isn't quarantined, but a copy made by a browser would be
if [ "$OS" = "Darwin" ]; then
    xattr -dr com.apple.quarantine "$DEST" 2>/dev/null || true
fi

# the adb already on this machine, looked for where the app looks (SDK first, then Homebrew, then
# PATH) and never this script's own folders. the first one, where the app takes the newest — the app
# passes scrcpy its own choice in $ADB, so this one only matters to a scrcpy run from a terminal
findSystemAdb() {
    local dirs="${ANDROID_HOME:+$ANDROID_HOME/platform-tools:}${ANDROID_SDK_ROOT:+$ANDROID_SDK_ROOT/platform-tools:}$HOME/Library/Android/sdk/platform-tools:$HOME/Android/Sdk/platform-tools:/opt/homebrew/bin:/usr/local/bin:$PATH"
    local IFS=: d
    for d in $dirs; do
        case "$d" in "" | "$INSTALL_DIR"* | "$BIN_DIR") continue ;; esac
        if [ -x "$d/adb" ]; then
            echo "$d/adb"
            return 0
        fi
    done
    return 1
}

# the release ships its own adb. one whose version differs from the running adb server's makes that
# server restart, which drops every device for a moment, so it's swapped for the one already here
if [ -e "$DEST/adb" ] && [ "$KEEP_ADB" -eq 0 ]; then
    if SYSTEM_ADB="$(findSystemAdb)"; then
        mv "$DEST/adb" "$DEST/adb.bundled"
        ln -s "$SYSTEM_ADB" "$DEST/adb"
        echo "adb: using $SYSTEM_ADB (the release's own is adb.bundled)"
    else
        echo "adb: none found on this machine, so using the release's own"
    fi
fi

# a wrapper rather than a symlink, so scrcpy finds scrcpy-server and adb next to its real path
mkdir -p "$BIN_DIR"
cat > "$WRAPPER" <<EOF
#!/bin/sh
$MARKER: re-run it to update
exec "$DEST/scrcpy" "\$@"
EOF
chmod +x "$WRAPPER"
echo "$TAG" > "$INSTALL_DIR/VERSION"

# one release kept: an older one is a --version away
for d in "$INSTALL_DIR"/v*; do
    [ -d "$d" ] || continue
    [ "$d" = "$DEST" ] || rm -rf "$d"
done

# the bin folder on PATH for new terminals; the app looks there whatever PATH says
case ":$PATH:" in
    *":$BIN_DIR:"*) ON_PATH=1 ;;
    *) ON_PATH=0 ;;
esac
if [ "$ON_PATH" -eq 0 ] && [ "$EDIT_PATH" -eq 1 ]; then
    case "$(basename "${SHELL:-}")" in
        zsh)  RC="$HOME/.zshrc" ;;
        bash) if [ "$OS" = "Darwin" ]; then RC="$HOME/.bash_profile"; else RC="$HOME/.bashrc"; fi ;;
        *)    RC="$HOME/.profile" ;;
    esac
    if ! grep -qF "$MARKER" "$RC" 2>/dev/null; then
        printf '\n%s\nexport PATH="%s:$PATH"\n' "$MARKER" "$BIN_DIR" >> "$RC"
        echo "PATH: added $BIN_DIR in $RC; open a new terminal to pick it up"
    fi
fi

# Homebrew's scrcpy, wherever it falls on PATH: an app started from the Dock doesn't read the shell's
# startup file, and Device Manager builds before 12/03 look in Homebrew's folder and never in BIN_DIR
for d in /opt/homebrew/bin /usr/local/bin; do
    if [ -e "$d/scrcpy" ] && [ "$d" != "$BIN_DIR" ]; then
        echo "⚠️  Homebrew's scrcpy is still at $d/scrcpy, and apps may pick it over this one: brew uninstall scrcpy"
    fi
done
# any other scrcpy that comes before this one in a terminal
SEARCH_PATH="$PATH"
[ "$ON_PATH" -eq 1 ] || SEARCH_PATH="$BIN_DIR:$PATH"
FIRST="$(PATH="$SEARCH_PATH" type -P scrcpy || true)"
case "$FIRST" in
    "" | "$WRAPPER" | /opt/homebrew/bin/scrcpy | /usr/local/bin/scrcpy) ;;
    *) echo "⚠️  $FIRST comes first on PATH, ahead of $WRAPPER" ;;
esac

if OUT="$("$WRAPPER" --version 2>&1)"; then
    echo "✅ $(echo "$OUT" | head -n 1)"
    echo "   $WRAPPER"
else
    echo "$OUT"
    fail "scrcpy $TAG installed but doesn't run on this machine"
fi
