#!/bin/bash
# Two apps' processes and the channel between them (megler.Ipc, docs/MICROG.md "A process of their own"), under qemu-arm in
# WSL: the test app ipchost started first, with the flag ipc-host-scan (it takes up the channels made for it, which no shell
# asks it to here), then ipcclient, which binds ipchost's service over a channel (the flag ipc-bind-megler.test.ipchost) and
# checks Binder's ways between two processes, the host's end last. Both on one data folder, as two packages of Megler's
# share the publisher's folder. The result is ipcclient's line "IpcClient: PASS", and that ipchost, which ends itself with
# Process.killProcess, ended as a killed process does, the exit handlers of its native code not run.
#
#   tools/ipc-apps.sh [art]     (from Git Bash; after tools/build-tests.sh arm, which builds the apps and mg_tests in WSL)
#
#   MEGLER_WSL_BUILD    where tools/build-tests.sh built (~/megler-build)
#   art                 both apps on ART (the root's lib-art and root-art, as tools/android9-art-app.sh has them)
set -uo pipefail
if [ -z "${WSL_DISTRO_NAME:-}" ]; then
  # (On Windows: this script again, in WSL, with the repository's path and the build folder.)
  ROOT="$(cd "$(dirname "$0")/.." && pwd)"
  w() { echo "/mnt/$(echo "${1:1:1}" | tr A-Z a-z)${1:2}"; }
  WB="${MEGLER_WSL_BUILD:-~/megler-build}"
  OUT="$ROOT/build/ipc-apps${1:+-$1}.log"
  MSYS_NO_PATHCONV=1 wsl.exe -- bash "$(w "$ROOT")/tools/ipc-apps.sh" "$(w "$ROOT")" "$WB" "${1:-}" > "$OUT" 2>&1
  grep -a -E "IpcClient: |IpcHost: |MeglerIpc: |client exit|host exit" "$OUT" | cut -c1-240
  killed=0
  grep -aq "guest: the process ends at once, its exit handlers not run" "$OUT" && killed=1 || echo "the host's killProcess: its exit handlers ran"
  [ $killed = 1 ] && grep -aq "IpcClient: PASS" "$OUT" && { echo "ipc-apps: PASS ($OUT)"; exit 0; }
  echo "ipc-apps: FAIL ($OUT)"
  exit 1
fi
R="$1"
WB="$2"
# (wsl.exe's own shell may have made "~/..." the home's path already)
case "$WB" in "~"*) WB="$HOME${WB#\~}" ;; esac
ART="${3:-}"
# An app of the build brought in: whole, and only where another is there (runs side by side bring the same ones, and one may be running).
bring() {
  local from="$R/build/guest/java/$1.apk" to="$WB/$1.apk"
  cmp -s "$from" "$to" || { cp "$from" "$to.$$" && mv "$to.$$" "$to"; }
}
for a in ipchost ipcclient; do bring $a || exit 1; done
if [ "$ART" = art ]; then
  mkdir -p "$WB/android-root/lib-art" "$WB/android-root/framework/art"
  cp -u "$R/build/android9/lib-art/"*.so "$WB/android-root/lib-art/"
  cp -u "$R/build/android9/root-art/framework/"*.jar "$WB/android-root/framework/art/"
fi
DATA="$WB/java-data-ipc$ART"
rm -rf "$DATA"; mkdir -p "$DATA/flags"
touch "$DATA/flags/ipc-host-scan" "$DATA/flags/ipc-bind-megler.test.ipchost"
[ "$ART" = art ] && touch "$DATA/flags/art"
# The client's run, ended two seconds after it has said how it went (its waiting time is for one that does not say it).
until_said() { # <its process> <its log> <what it says then>
  while kill -0 "$1" 2>/dev/null; do
    if grep -aqE "$3" "$2"; then sleep 2; kill "$1" 2>/dev/null; break; fi
    sleep 0.5
  done
  wait "$1"
}
cd "$WB"
timeout 600 qemu-arm -cpu cortex-a7 -L /usr/arm-linux-gnueabihf "$WB/mg_tests" --java app "$WB/ipchost.apk" "$DATA" "$WB/android-root" - 0 480x800@160 wait:240000 > "$WB/ipc-host$ART.log" 2>&1 &
host=$!
sleep 3
timeout 600 qemu-arm -cpu cortex-a7 -L /usr/arm-linux-gnueabihf "$WB/mg_tests" --java app "$WB/ipcclient.apk" "$DATA" "$WB/android-root" - 0 480x800@160 wait:150000 > "$WB/ipc-client$ART.log" 2>&1 &
until_said $! "$WB/ipc-client$ART.log" "IpcClient: (PASS|FAIL)"
echo "client exit $?"
kill $host 2>/dev/null; wait $host
echo "host exit $?"
echo '==== host'; cat "$WB/ipc-host$ART.log"
echo '==== client'; cat "$WB/ipc-client$ART.log"
rm -rf "$DATA"
