#!/bin/bash
#######################################################################################################################################
# Build the fat jar and copy it, with run-headless.sh, to a Linux box to try the headless server
# before it's released.
#
# Usage: deploy-headless.sh [--skip-build] [--run] [user@host] [dir]
#   user@host     where to copy to (default: $ADM_DEPLOY_HOST, else jpage@192.168.0.160)
#   dir           folder on that host (default: $ADM_DEPLOY_DIR, else android-device-manager in its home)
#   --skip-build  copy the jar already built
#   --run         then start it over ssh in the foreground (ctrl-c stops it); ignored
#                 when the service is running, which is restarted instead
#
# On the host, run it with the jar as copied — --local keeps run-headless.sh from swapping it for
# the GitHub release:
#   ~/android-device-manager/run-headless.sh --local
#   ~/android-device-manager/run-headless.sh --local --install-service
#######################################################################################################################################

set -e

cd "$(dirname "$0")/.."
source scripts/lib/common.sh

HOST="${ADM_DEPLOY_HOST:-jpage@192.168.0.160}"
DIR="${ADM_DEPLOY_DIR:-android-device-manager}"
BUILD=1
RUN=0
POSITIONAL=()

while [ $# -gt 0 ]; do
    case "$1" in
        --skip-build) BUILD=0; shift ;;
        --run)        RUN=1; shift ;;
        -h|--help)    sed -n '3,16p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        -*)           echo "unknown option: $1" >&2; exit 2 ;;
        *)            POSITIONAL+=("$1"); shift ;;
    esac
done
[ "${#POSITIONAL[@]}" -ge 1 ] && HOST="${POSITIONAL[0]}"
[ "${#POSITIONAL[@]}" -ge 2 ] && DIR="${POSITIONAL[1]}"

JAR="composeApp/build/libs/adm-all.jar"

if [ "$BUILD" -eq 1 ]; then
    useJdk21
    ./gradlew :composeApp:buildExecutableJar
fi
[ -f "$JAR" ] || { echo "no jar at $JAR - run without --skip-build" >&2; exit 1; }

SERVICE="android-device-manager"
STAGE="$DIR/.incoming"

echo "copying to $HOST:$DIR/ ..."
# upload beside the live files, then mv over them: a running jvm reads classes from its jar lazily,
# and scp rewriting that same file under it crashes it. a stale .version would make a later run
# without --local think this jar is that release
ssh "$HOST" "mkdir -p $STAGE"
scp "$JAR" scripts/run-headless.sh "$HOST:$STAGE/"
ssh "$HOST" "chmod 755 $STAGE/run-headless.sh && mv -f $STAGE/* $DIR/ && rmdir $STAGE && rm -f $DIR/.version"

echo "✅ deployed in ${SECONDS}s"

# a service keeps running the old jar until it restarts. -t so sudo can ask for a password
UNIT=$(ssh "$HOST" "systemctl cat $SERVICE 2>/dev/null | grep '^ExecStart='" || true)
if [ -n "$UNIT" ]; then
    ABS_DIR=$(ssh "$HOST" "cd $DIR && pwd")
    if [[ "$UNIT" == *"\"$ABS_DIR/run-headless.sh\""* && "$UNIT" == *" --local"* ]]; then
        echo "restarting the $SERVICE service..."
        ssh -t "$HOST" "sudo systemctl restart $SERVICE"
    else
        # installed from a release, or from another folder: a plain restart would check GitHub and
        # download the release over this jar. reinstalling with --local rewrites the unit to run this
        # folder's jar as-is (port and token are saved settings, so they carry over) and restarts it
        echo "the $SERVICE service doesn't run $DIR with --local - reinstalling it that way..."
        echo "(to go back to releases: $DIR/run-headless.sh --install-service)"
        ssh -t "$HOST" "$DIR/run-headless.sh --local --install-service"
    fi
    echo "follow it with: ssh -t $HOST $DIR/run-headless.sh --logs"
    exit 0
fi

if [ "$RUN" -eq 1 ]; then
    # -t so ctrl-c reaches the server
    exec ssh -t "$HOST" "$DIR/run-headless.sh --local"
fi

echo "run it with: ssh -t $HOST $DIR/run-headless.sh --local"
