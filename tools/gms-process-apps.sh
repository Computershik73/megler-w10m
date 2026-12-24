#!/bin/bash
# Google Play services in a process of their own (the flag gms-process, docs/MICROG.md "A process of their own"), under
# qemu-arm in WSL: their package started first as the app it is, out of sight (as the shell starts it for a client's
# channel: MG_JAVA_START_ACTIVITY "megler.background:megler.Ipc:...", and the flag ipc-host-scan, which has it find the
# channel), then a client app with gms-process, whose bindings, starts, broadcasts and provider calls go there.
#
#   tools/gms-process-apps.sh [art]                    their stand-in (gmsstand) and its client gmsuser: "GmsUser: PASS",
#                                                      its main-thread query at its start answered (their process asked for
#                                                      as the app starts)
#   tools/gms-process-apps.sh late [art]               the same with their process 15 s late: the main-thread query not
#                                                      waited for longer than 5 s, the rest answered once it is there
#   tools/gms-process-apps.sh real <GmsCore.apk> [art] Google's own Play services, and gmsclient (their advertising ID),
#                                                      with how many threads the client has (a census), against the same run
#                                                      with them hosted in it
#   MEGLER_WSL_BUILD    where tools/build-tests.sh built (~/megler-build)
# In both, the client's log must not say "I/MicroG: bound" (a service of theirs made in the client) or carry their
# stand-in's own lines: none of their code ran there.
set -uo pipefail
if [ -z "${WSL_DISTRO_NAME:-}" ]; then
  ROOT="$(cd "$(dirname "$0")/.." && pwd)"
  w() { echo "/mnt/$(echo "${1:1:1}" | tr A-Z a-z)${1:2}"; }
  WB="${MEGLER_WSL_BUILD:-~/megler-build}"
  MODE="${1:-}"; GMS=""; ART=""
  if [ "$MODE" = real ]; then GMS="$(w "$(cd "$(dirname "$2")" && pwd)/$(basename "$2")")"; ART="${3:-}"
  elif [ "$MODE" = late ]; then ART="${2:-}"
  else ART="$MODE"; MODE=stand; fi
  OUT="$ROOT/build/gms-process-$MODE${ART:+-$ART}.log"
  MSYS_NO_PATHCONV=1 wsl.exe -- bash "$(w "$ROOT")/tools/gms-process-apps.sh" "$(w "$ROOT")" "$WB" "$MODE" "$GMS" "$ART" > "$OUT" 2>&1
  grep -a -E "GmsUser: |GmsStand: |asked for at the app's start|not waited for longer|GmsClientTest: (bound|getId|bindService|isLimit)|MeglerIpc: |client exit|host exit|I/MicroG: bound |the busiest threads of|^RESULT" "$OUT" | cut -c1-240
  grep -aq "^RESULT PASS" "$OUT" && { echo "gms-process-apps: PASS ($OUT)"; exit 0; }
  echo "gms-process-apps: FAIL ($OUT)"
  exit 1
fi
R="$1"; WB="$2"; MODE="$3"; GMS="$4"; ART="${5:-}"
case "$WB" in "~"*) WB="$HOME${WB#\~}" ;; esac
Q="qemu-arm -cpu cortex-a7 -L /usr/arm-linux-gnueabihf $WB/mg_tests --java app"
if [ "$MODE" = stand ] || [ "$MODE" = late ]; then
  for a in gmsstand gmsuser; do cp -u "$R/build/guest/java/$a.apk" "$WB/" || exit 1; done
  HOST_APK="$WB/gmsstand.apk"; CLIENT_APK="$WB/gmsuser.apk"; CLIENT_WAIT=120000
else
  cp -u "$R/build/guest/java/gmsclient.apk" "$WB/" || exit 1
  HOST_APK="$GMS"; CLIENT_APK="$WB/gmsclient.apk"; CLIENT_WAIT=360000
fi
if [ "$ART" = art ]; then
  mkdir -p "$WB/android-root/lib-art" "$WB/android-root/framework/art"
  cp -u "$R/build/android9/lib-art/"*.so "$WB/android-root/lib-art/"
  cp -u "$R/build/android9/root-art/framework/"*.jar "$WB/android-root/framework/art/"
fi
DATA="$WB/java-data-gmsproc-$MODE$ART"
LOG="$WB/gmsproc-client-$MODE$ART.log" HOSTLOG="$WB/gmsproc-host-$MODE$ART.log"
rm -rf "$DATA"; mkdir -p "$DATA/flags"
touch "$DATA/flags/ipc-host-scan" "$DATA/flags/gms-process"
[ "$ART" = art ] && touch "$DATA/flags/art"
# The client's run, ended two seconds after it has said how it went (its waiting time is for one that does not say it).
until_said() { # <its process> <its log> <what it says then>
  while kill -0 "$1" 2>/dev/null; do
    if grep -aqE "$3" "$2"; then sleep 2; kill "$1" 2>/dev/null; break; fi
    sleep 0.5
  done
  wait "$1"
}
SAID="GmsUser: (PASS|FAIL)"
[ "$MODE" = real ] && SAID="never said: the whole time is wanted, for the census"
cd "$WB"
start_host() {
  MG_JAVA_START_ACTIVITY="megler.background:megler.Ipc:none.chan" timeout 900 $Q "$HOST_APK" "$DATA" "$WB/android-root" - 0 480x800@160 wait:$((CLIENT_WAIT + 120000)) > "$HOSTLOG" 2>&1 &
  host=$!
}
if [ "$MODE" = late ]; then
  # (the client first; their process 15 s after it)
  MG_JAVA_GMS_APK="$HOST_APK" timeout 900 $Q "$CLIENT_APK" "$DATA" "$WB/android-root" - 0 480x800@160 wait:$CLIENT_WAIT > "$LOG" 2>&1 &
  client=$!
  sleep 15
  start_host
  until_said $client "$LOG" "$SAID"
  echo "client exit $?"
else
  start_host
  sleep 5
  MG_JAVA_GMS_APK="$HOST_APK" timeout 900 $Q "$CLIENT_APK" "$DATA" "$WB/android-root" - 0 480x800@160 wait:$CLIENT_WAIT > "$LOG" 2>&1 &
  until_said $! "$LOG" "$SAID"
  echo "client exit $?"
fi
kill $host 2>/dev/null; wait $host
echo "host exit $?"
echo '==== host'; cat "$HOSTLOG"
echo '==== client'; cat "$LOG"
ran_here=$(grep -a -c -E "I/MicroG: bound |GmsStand: " "$LOG")
if [ "$MODE" = stand ]; then
  grep -aq "GmsUser: PASS" "$LOG" && grep -aq "GmsUser: main-thread query: 2 rows" "$LOG" && [ "$ran_here" = 0 ] \
    && echo "RESULT PASS" || echo "RESULT FAIL (their code ran in the client: $ran_here)"
elif [ "$MODE" = late ]; then
  ms=$(grep -a -o "GmsUser: main-thread query: null in [0-9]*" "$LOG" | grep -o '[0-9]*$')
  grep -aq "GmsUser: PASS" "$LOG" && [ -n "$ms" ] && [ "$ms" -lt 6500 ] && [ "$ran_here" = 0 ] \
    && echo "RESULT PASS (the main thread waited $ms ms)" || echo "RESULT FAIL (the main thread: ${ms:-not null} ms; their code ran in the client: $ran_here)"
else
  grep -aq "GmsClientTest: getId" "$LOG" && [ "$ran_here" = 0 ] && echo "RESULT PASS" || echo "RESULT FAIL (their code ran in the client: $ran_here)"
fi
rm -rf "$DATA"
