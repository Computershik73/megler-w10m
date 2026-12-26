#!/bin/bash
# Which classes a running app's ART would refuse (VerifyError), without running it: every class of a class path, or of an
# app over it, through ART's verifier as in a running app (dex2oat's --megler-verify-as-running, tools/android9-art/
# patch-art.py), in WSL under qemu-arm. Seconds for the framework, up to a minute for a large app.
#
#   tools/android9-art-verify.sh                    Megler's framework, as every app has it
#   tools/android9-art-verify.sh platform           and Android 9's own under it, as an app of the platform's has them
#   tools/android9-art-verify.sh <app.apk>          the app's classes over Megler's framework
#   tools/android9-art-verify.sh platform <app.apk> the app's over both (Android's Settings)
#
# (from Git Bash; after tools/android9-art.sh, tools/android9-art-image.sh and tools/build-tests.sh arm --no-run)
#
# Prints each refused class with what is wrong in it; exits 1 if there are any but the known ones below. A class of an app's
# can be refused on a phone too (code of its own for another version of Android, never reached here either). The whole log,
# with what throws only when it runs (a method or a field nobody has): build/android9/art-verify.log.
#
#   MEGLER_WSL_BUILD    where mg_tests was built (~/megler-build)
#   MEGLER_FRAMEWORK    the folder of the framework's DEX files (build/android9/root/framework)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
A9=build/android9
WB="${MEGLER_WSL_BUILD:-~/megler-build}"
WB="\$HOME${WB#\~}"
FW="${MEGLER_FRAMEWORK:-$A9/root/framework}"
PLATFORM=0
[ "${1:-}" = platform ] && { PLATFORM=1; shift; }
APK="${1:-}"
die() { echo "android9-art-verify: $*" >&2; exit 2; }
[ -f "$A9/lib-art/libdex2oat.so" ] || die "no $A9/lib-art/libdex2oat.so: run tools/android9-art.sh"
[ -f "$FW/megler-framework.dex" ] || die "no $FW/megler-framework.dex: run tools/build-framework.sh and tools/dvm-android-root.sh"
[ -z "$APK" ] || [ -f "$APK" ] || die "no $APK"
# (Android's own code that nothing here reaches, over classes of Megler's of another make: Megler's Canvas is no BaseCanvas,
# which Android 9's display list canvas gives itself out as; Megler's own render nodes draw.)
KNOWN='android\.view\.RecordingCanvas'
w() { (cd "$(dirname "$1")" && printf '/mnt/%s/%s' "$(pwd -W | sed -E 's|^([A-Za-z]):/?|\1/|; s|^.|\L&|')" "$(basename "$1")"); }
DEX=()
for f in "$FW"/megler-framework*.dex; do DEX+=("$(basename "$f")"); done
if [ "$PLATFORM" = 1 ]; then
  for f in platform-framework platform-framework-classes2 platform-framework-classes3 platform-telephony-common platform-ims-common; do
    [ -f "$FW/$f.dex" ] && DEX+=("$f.dex")
  done
fi
BOOT=/system/framework/megler-libcore.dex:/system/framework/art/megler-art-boot.jar
for j in core-oj core-libart conscrypt okhttp bouncycastle apache-xml; do BOOT="$BOOT:/system/framework/art/$j.jar"; done
COPY=""; CP=""; ARGS=""
for f in "${DEX[@]}"; do
  COPY="$COPY cp '$(w "$FW/$f")' \$O/in/;"
  CP="$CP${CP:+:}/data/in/$f"
  ARGS="$ARGS --dex-file=/data/in/$f --dex-location=/data/in/$f"
done
CONTEXT="PCL[]"
if [ -n "$APK" ]; then
  COPY="$COPY cp '$(w "$APK")' \$O/in/app.apk;"
  ARGS="--dex-file=/data/in/app.apk --dex-location=/data/in/app.apk"
  CONTEXT="PCL[];PCL[$CP]"
fi
ARGS="$ARGS --megler-verify-as-running --boot-image=/system/framework/boot.art '--class-loader-context=$CONTEXT'"
[ "$PLATFORM" = 0 ] || ARGS="$ARGS --megler-fill-standins"
ARGS="$ARGS --instruction-set=arm --instruction-set-variant=cortex-a7 --instruction-set-features=default --compiler-filter=verify -j4"
ARGS="$ARGS --compact-dex-level=none --no-generate-debug-info --no-generate-mini-debug-info --avoid-storing-invocation"
ARGS="$ARGS --runtime-arg -Xbootclasspath:$BOOT --runtime-arg -Xbootclasspath-locations:$BOOT --runtime-arg -Xnorelocate"
ARGS="$ARGS --runtime-arg -Xms64m --runtime-arg -Xmx512m --runtime-arg -verbose:verifier"
echo "=== ${APK:-the framework}$([ "$PLATFORM" = 0 ] || echo ", with Android 9's own"), judged as in a running app ==="
STATUS=0
# (-e: with -- wsl.exe hands the command to a shell of its own first, which would take $O for one of its variables, empty.)
MSYS_NO_PATHCONV=1 wsl.exe -e bash -c "O=\$(mktemp -d /dev/shm/art-verify.XXXXXX); trap 'rm -rf \$O' EXIT
  mkdir -p \$O/in \$O/out \$O/lib-art; $COPY cp '$(w "$A9/lib-art/libart.so" | sed 's|/libart.so$||')/'*.so \$O/lib-art/
  cd \$O && qemu-arm -cpu cortex-a7 -L /usr/arm-linux-gnueabihf $WB/mg_tests --dex2oat \$O/lib-art $WB/android-root/lib $WB/android-root \$O \
      $ARGS --oat-file=/data/out/verified.oat 2>&1" > "$A9/art-verify.log" || STATUS=$?
[ "$STATUS" = 0 ] || { tail -5 "$A9/art-verify.log"; die "dex2oat ended with status $STATUS ($A9/art-verify.log)"; }
grep -a "^W/.* failed to verify: " "$A9/art-verify.log" | sed -E 's/^W\/[a-z0-9]*: .* failed to verify: //' | sort -u > "$A9/art-verify.txt" || true
KNOWN_ONES="$(grep -c "$KNOWN" "$A9/art-verify.txt" || true)"
grep -v "$KNOWN" "$A9/art-verify.txt" && { echo "classes a running app's ART refuses (VerifyError)"; exit 1; }
echo "no class refused$([ "$KNOWN_ONES" = 0 ] || echo " but those known ($KNOWN)")"
