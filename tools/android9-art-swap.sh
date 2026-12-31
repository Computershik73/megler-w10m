#!/bin/bash
# Whether an app with a string given as another (a flag string-swap-<old>=<new>, a compatibility profile's) lives on after ART has written down what its code looked up at the start. It did not from 88656699a to
# ebbddb8fd: the thread that writes it went round in a loop without an end, no collection could end after that, and TikTok Lite stood still for good on 0.1.0.86 for BlackBerry 10.
#
#   tools/android9-art-swap.sh <mg_tests, for 32-bit ARM> <jit.apk> <the Android root> [a folder to work in]     (in Linux or WSL, with qemu-arm)
#
# The JIT's test app is run twice at a time, with such a swap and without, a start noted after two seconds. Each has to end by itself with nothing failed, and its log has to say "what the code looked up is kept for the
# next start". The root needs the images of the framework's classes beside its code (oat/arm/megler-framework.art; MEGLER_SWAP_LIB: where the libraries of 32-bit ARM's glibc are): in one that has boot.art alone nothing is
# written down, both runs are fine whatever the runtime does, and this says so and fails.
set -u
[ $# -ge 3 ] || { sed -n 2,12p "$0"; exit 2; }
TESTS=$1 APK=$2 ROOT=$3 IN=${4:-$(mktemp -d)} LIB=${MEGLER_SWAP_LIB:-/usr/arm-linux-gnueabihf} SWAP="string-swap-megler-swap-before=megler-swap-after"
[ -n "$(find -L "$ROOT/lib-art" "$ROOT/framework" -name 'megler-framework.art' -print -quit 2>/dev/null)" ] || { echo "the root has no image of the framework's classes: this would show nothing"; exit 2; }
run() {
  local d="$IN/$1" e
  rm -rf "$d"; mkdir -p "$d/flags"
  touch "$d/flags/art" "$d/flags/art-app-image" "$d/flags/art-images-high" "$d/flags/art-note-after-2000"
  [ "$1" = with ] && touch "$d/flags/$SWAP"
  timeout 100 qemu-arm -cpu cortex-a15 -L "$LIB" "$TESTS" --java jit "$APK" "$d" "$ROOT" - > "$d.log" 2>&1; e=$?
  echo "$1 a swap: exit $e$([ $e = 124 ] && echo " (it did not end in 100 s)"), $(grep -a 'checks, ' "$d.log" | tail -1), said to be kept $(grep -a -c 'what the code looked up is kept for the next start' "$d.log") times"
  [ $e = 0 ] && grep -a -q 'checks, 0 failed' "$d.log" && grep -a -q 'what the code looked up is kept for the next start' "$d.log"
}
run without & a=$!
run with & b=$!
wait $a; ok=$?
wait $b || ok=1
[ $ok = 0 ] && echo "ok" || echo "FAILED (the logs: $IN)"
exit $ok
