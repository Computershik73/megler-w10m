#!/bin/bash
# Makes tools/android9-art/art.profdata: what ran in ART, and how often, when apps were compiled and run. tools/android9-art.sh
# compiles ART by it (clang's -fprofile-use): what runs most is laid out straight, with what it calls inside it, which
# makes an app's compile on the phone quicker without leaving any of it out (docs/ART-PLAN.md).
#
#   tools/android9-art-profile.sh <app.apk>...     (from Git Bash; after tools/android9-art-image.sh, whose folder in WSL
#                                                   it uses, and tools/build-tests.sh arm --no-run)
#
# ART is built to count (MEGLER_ART_PROFILE=generate, into build/android9/lib-art-gen). It compiles each APK named here as
# Megler does an app being installed -- by the app's own baseline profile where it has one, else all of it --, then once more
# by what that compile found and made, as after an update of Megler (docs/ART-PLAN.md), and runs
# Megler's Java test apps, for a running app's half of ART: all under qemu-arm, in WSL. A few large apps of different kinds
# are enough: counts are kept, nothing of the apps. To be made again when ART's compiler or verifier has changed much: a
# function changed since is compiled as without a profile.
#
#   MEGLER_WSL_BUILD          where mg_tests was built (~/megler-build)
#   MEGLER_ART_PROFILE_APPS   the test apps ("hello gc jit natives data scroll demos")
#   MEGLER_DEX2OAT_JOBS       dex2oat's threads (4)
#   MEGLER_ART_PROFILE_KEEP   1: the counts of earlier runs are kept and added to
set -euo pipefail
CPU="${MEGLER_QEMU_CPU:-cortex-a7}"
JOBS="${MEGLER_DEX2OAT_JOBS:-4}"
BOOTCP=/system/framework/megler-libcore.dex:/system/framework/art/megler-art-boot.jar
for j in core-oj core-libart conscrypt okhttp bouncycastle apache-xml; do BOOTCP="$BOOTCP:/system/framework/art/$j.jar"; done

# ------------------------------------------------------------------ in WSL (called from below)
# --wsl WB REPO root | app NAME | apk FILE NUMBER: in $WB/android-root-count, an Android root whose ART counts.
if [ "${1:-}" = --wsl ]; then
  WB="${2/#\~/$HOME}"; A9="$3/build/android9"; WHAT="$4"; ROOT="$WB/android-root-count"
  case "$WHAT" in
    root)
      rm -rf "$ROOT"; cp -al "$WB/android-root" "$ROOT"
      rm -rf "$ROOT/lib-art"; mkdir -p "$ROOT/lib-art" "$ROOT/megler-art"
      cp "$A9/lib-art-gen/"*.so "$ROOT/lib-art/" ;;
    apk)
      D="$WB/art-count"; rm -rf "$D"; mkdir -p "$D/in" "$D/dalvik-cache/arm"; cp "$5" "$D/in/base.apk"
      how="--compiler-filter=speed"
      if python3 -I -c 'import sys,zipfile; open(sys.argv[2],"wb").write(zipfile.ZipFile(sys.argv[1]).read("assets/dexopt/baseline.prof"))' \
          "$D/in/base.apk" "$D/in/primary.prof" 2>/dev/null; then how="--compiler-filter=speed-profile --profile-file=/data/in/primary.prof"; fi
      FWCP=""; for f in "$ROOT/megler-art/"megler-framework*.dex; do FWCP="$FWCP${FWCP:+:}/system/megler-art/$(basename "$f")"; done
      cd "$WB"
      # compiled COUNTS [ARGUMENT...]: one compile, with these arguments of dex2oat's more; its counts kept under that name.
      compiled() {
        local counts="$1"; shift
        time qemu-arm -cpu "$CPU" -L /usr/arm-linux-gnueabihf "$WB/mg_tests" --dex2oat "$ROOT/lib-art" "$ROOT/lib" "$ROOT" "$D" \
          --dex-file=/data/in/base.apk --dex-location=/data/app/counted-1/base.apk \
          --oat-file=/data/dalvik-cache/arm/data@app@counted-1@base.apk@classes.dex --boot-image=/system/framework/boot.art \
          "--class-loader-context=PCL[];PCL[$FWCP]" --instruction-set=arm --instruction-set-variant=cortex-a7 \
          --instruction-set-features=default $how "-j$JOBS" --compact-dex-level=none --no-generate-debug-info \
          --no-generate-mini-debug-info --avoid-storing-invocation --runtime-arg "-Xbootclasspath:$BOOTCP" \
          --runtime-arg "-Xbootclasspath-locations:$BOOTCP" --runtime-arg -Xnorelocate --runtime-arg -Xms64m --runtime-arg -Xmx512m \
          "$@" > "$D/log" 2>&1
        sha256sum "$D/dalvik-cache/arm/"*classes.dex | cut -c1-16
        grep -a "Verified by the earlier compile\|Compiled by the earlier compile\|No earlier code" "$D/log" || true
        for f in "$D/local/tmp/art-profile/"*.profraw; do cp "$f" "$A9/art-counts/compile-$counts-$(basename "$f")"; done
      }
      FACTS=/system/framework/arm/framework.facts   # (tools/android9-art-image.sh's; without it no notes are made)
      NOTES=(); [ ! -f "$ROOT${FACTS#/system}" ] || NOTES=("--megler-framework=$FACTS" --megler-notes=/data/notes)
      compiled "$6" "${NOTES[@]}"
      if [ -s "$D/notes" ]; then
        mv "$D/dalvik-cache/arm/"*classes.dex "$D/in/before.oat"
        mv "$D/dalvik-cache/arm/"*classes.vdex "$D/in/before.vdex"
        mv "$D/notes" "$D/in/before.notes"
        compiled "$6-again" "${NOTES[@]}" --megler-verified-before=/data/in/before.vdex --megler-compiled-before=/data/in/before.oat \
          --megler-notes-before=/data/in/before.notes "--megler-framework-before=$FACTS"
      fi
      rm -rf "$D" ;;
    app)
      D="$WB/java-data-count-$5"; rm -rf "$D"; mkdir -p "$D/flags"; touch "$D/flags/art"
      [ -f "$WB/$5.apk" ] || { echo "no $WB/$5.apk: run tools/build-tests.sh arm"; exit 1; }
      cd "$WB"
      time qemu-arm -cpu "$CPU" -L /usr/arm-linux-gnueabihf "$WB/mg_tests" --java "$5" "$WB/$5.apk" "$D" "$ROOT" - > "$D.log" 2>&1 || echo "(it ended with $?: its counts are taken all the same)"
      tail -1 "$D.log" | cut -c1-160
      find "$D" -name '*.profraw' | while read -r f; do cp "$f" "$A9/art-counts/run-$5-$(basename "$f")"; done
      rm -rf "$D" "$D.log" ;;
  esac
  exit 0
fi

# ------------------------------------------------------------------ on Windows
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
A9=build/android9
APPS="${MEGLER_ART_PROFILE_APPS:-hello gc jit natives data scroll demos}"
NDK="${MEGLER_NDK:-/c/Users/User/Documents/android-ndk-r21e}"
HOST="${MEGLER_NDK_HOST:-windows-x86_64}"
EXE=""; case "$HOST" in windows-*) EXE=".exe" ;; esac
PROFDATA="$NDK/toolchains/llvm/prebuilt/$HOST/bin/llvm-profdata$EXE"
WB="${MEGLER_WSL_BUILD:-~/megler-build}"
COUNTS=$A9/art-counts
die() { echo "android9-art-profile: $*" >&2; exit 1; }
[ $# -ge 1 ] || die "name the APKs to compile"
[ -x "$PROFDATA" ] || die "no $PROFDATA"
w() { echo "/mnt/$(echo "${1:1:1}" | tr A-Z a-z)${1:2}"; }
R="$(w "$ROOT")"
in_wsl() { MSYS_NO_PATHCONV=1 wsl.exe -e bash "$R/tools/android9-art-profile.sh" --wsl "$WB" "$R" "$@"; }

# (Not optimized as it is linked: what is counted is the same, and it is built sooner.)
MEGLER_ART_PROFILE=generate MEGLER_ART_LTO=0 bash tools/android9-art.sh
[ "${MEGLER_ART_PROFILE_KEEP:-0}" = 1 ] || rm -rf "$COUNTS"
mkdir -p "$COUNTS"
in_wsl root
n=0
for apk in "$@"; do
  n=$((n + 1))
  echo "=== compiling $(basename "$apk") ==="
  in_wsl apk "$(w "$(cd "$(dirname "$apk")" && pwd)/$(basename "$apk")")" "$n"
done
for app in $APPS; do
  echo "=== running $app ==="
  in_wsl app "$app"
done
# The compiles count thousands of millions where the test apps, which are short, count thousands: the apps' are weighed up
# to the compiles', or what runs in an app alone would pass for what hardly runs at all. What never ran is left out
# (-sparse), and so compiled as without a profile.
total() { "$PROFDATA" show "$1" 2>/dev/null | tr -d '\r' | sed -n 's/^Maximum function count: //p'; }
"$PROFDATA" merge -sparse -o "$COUNTS/compiles.profdata" "$COUNTS"/compile-*.profraw
if ls "$COUNTS"/run-*.profraw > /dev/null 2>&1; then
  "$PROFDATA" merge -sparse -o "$COUNTS/runs.profdata" "$COUNTS"/run-*.profraw
  c=$(total "$COUNTS/compiles.profdata"); r=$(total "$COUNTS/runs.profdata")
  weight=$(( (c + r - 1) / (r > 0 ? r : 1) )); [ "$weight" -ge 1 ] || weight=1
  "$PROFDATA" merge -sparse -o tools/android9-art/art.profdata "-weighted-input=1,$COUNTS/compiles.profdata" "-weighted-input=$weight,$COUNTS/runs.profdata"
  echo "=== the test apps' counts weighed $weight times ==="
else
  cp "$COUNTS/compiles.profdata" tools/android9-art/art.profdata
fi
"$PROFDATA" show tools/android9-art/art.profdata
ls -la tools/android9-art/art.profdata
