#!/bin/bash
# The code of the apps Megler's package brings, compiled with the package instead of on each phone (docs/ART-PLAN.md, "Ready
# with the package"). The first start of Megler installs Google Play services, Google Play Store and Android's Settings, and
# the phone compiled them, and Google Play services' code for every other app, before anything else could be: 145 s of an HP
# Elite x3 with 0.1.0.967, and again after each Megler. Here Megler's own compile does it, in WSL under qemu-arm (mg_tests),
# for the very APKs of the package, and the package's Android root brings, by content -- each file is of its APK's DEX files,
# the boot image and the framework, and nothing takes it for others (core/src/artvm/mg_artvm.c):
#
#   ready/com.google.android.gms/   Google Play services' own code (code.dex, code.vdex, code.notes, stamp), which its package
#                                   takes at once, as if compiled there (ready_code)
#   ready/gms-<id>/                 its code for every app, as in <shared>/aot (gms_done_dir)
#   ready/verified-<rules>-<id>.vdex  what the verifier found of Settings, 64 KB, whose whole code would be 5 MB of the package
#                                   for the few seconds left to compile it; of Play Store and of microG, whose DEX files are
#                                   deflated in their APKs and come into the vdex: Play Store's whole code would be 49 MB
#
#   tools/android9-art-ready.sh <the package's stage>     (its folders android, bitgapps and platform-apps; from Git Bash;
#                                   tools/build-appx.sh calls it. After tools/build-tests.sh arm --no-run)
#
# What fails is left out, and each phone compiles it, as before; then the exit is 1.
#
#   MEGLER_WSL_BUILD    where mg_tests was built (~/megler-build)
#   MEGLER_QEMU_CPU     cortex-a7
#   MEGLER_READY_FLAGS  flags of the core's for the compile of Google Play services' code for every app: art-app-image has their classes in an image beside
#                       it, which BlackBerry 10 maps where it was made for (artvm/mg_artvm.c, GMS_IMAGE_AT). Which they are: the root's
#                       profiles/<apk_dex_id>.prof (tools/android9-art/profiles), else those their APK's own profile names.
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
die() { echo "android9-art-ready: $*" >&2; exit 1; }
[ $# = 1 ] || die "usage: tools/android9-art-ready.sh <the package's stage>"
STAGE="$(cd "$1" && pwd)"
ANDROID="$STAGE/android"
CPU="${MEGLER_QEMU_CPU:-cortex-a7}"
WB="${MEGLER_WSL_BUILD:-~/megler-build}"
WB="\$HOME${WB#\~}"
CACHE="$HERE/build/android9/ready"
HELLO="$HERE/build/guest/java/hello.apk"
w() { echo "/mnt/$(echo "${1:1:1}" | tr A-Z a-z)${1:2}"; }
[ -f "$ANDROID/framework/arm/boot.id" ] || die "no framework/arm/boot.id in $ANDROID: tools/android9-art-image.sh makes the boot image"
[ -f "$ANDROID/lib-art/libdex2oat.so" ] || die "no lib-art/libdex2oat.so in $ANDROID"
[ -f "$HELLO" ] || die "no $HELLO: tools/build-test-app.sh"
MSYS_NO_PATHCONV=1 wsl.exe -e bash -c "grep -q art-keep-verified $WB/mg_tests" || die "$WB/mg_tests is not of this core: tools/build-tests.sh arm --no-run"

rm -rf "$ANDROID/ready"
mkdir -p "$CACHE"
ROOT_INPUTS=$( (cat "$ANDROID/lib-art/"*.so "$ANDROID/framework/arm/boot.id" "$HERE/core/src/artvm/mg_artvm.c" "$HERE/core/src/artvm/mg_aot.c" "$HERE/core/src/artvm/mg_aot.h"
                sha256sum < "$HERE/tools/android9-art-ready.sh"; echo "$CPU ${MEGLER_READY_FLAGS:-}"
                [ ! -d "$ANDROID/profiles" ] || cat "$ANDROID/profiles/"*.prof) | sha256sum | cut -c1-64)

# The root once, for all (a run of its own shared folder each, its android/now a link to it: the core finds <shared>/aot from
# the name an app's own package has the root by, <shared>/android/<name>).
ROOT_THERE=0
root_there() {
  [ "$ROOT_THERE" = 0 ] || return 0
  MSYS_NO_PATHCONV=1 wsl.exe -e bash -c "mkdir -p $WB/ready/root && rsync -a --delete --exclude /ready --exclude /app --exclude /fonts '$(w "$ANDROID")/' $WB/ready/root/"
  ROOT_THERE=1
}

# made <name> <what it must leave> <APK of the stage>... -- <the runs>: <name>'s files in $CACHE/<name>, made again only when
# what they are made from or by has changed. In the runs' script A is the folder of the APKs, run <name> <APK> [variables]
# compiles one, and what is in the folder out at the end is kept.
made() {
  local name="$1" must="$2" inputs apks=(); shift 2
  while [ "$1" != -- ]; do [ -f "$STAGE/$1" ] || return 0; apks+=("$1"); shift; done; shift
  inputs=$( (echo "$ROOT_INPUTS"; cd "$STAGE" && cat "${apks[@]}") | sha256sum | cut -c1-64)
  if [ "$(cat "$CACHE/$name/.inputs" 2>/dev/null)" = "$inputs" ]; then echo "  $name: up to date, kept"; return 0; fi
  rm -rf "${CACHE:?}/$name"; mkdir -p "$CACHE/$name"
  local copies=""; local a; for a in "${apks[@]}" ; do copies+="cp '$(w "$STAGE")/$a' \$A/; "; done
  MSYS_NO_PATHCONV=1 wsl.exe -e bash -c "set -e
    W=$WB/ready/$name; A=\$W/apks; T0=\$(date +%s); FLAGS=; READY_FLAGS='${MEGLER_READY_FLAGS:-}'
    rm -rf \$W; mkdir -p \$W/android \$A \$W/out; ln -s $WB/ready/root \$W/android/now
    $copies cp '$(w "$HELLO")' \$A/
    run() { # run <folder> <APK> [variables]: the APK's code compiled as its package's process does it
      local D=\$W/\$1 P=\$2; shift 2
      # (Under the emulator the core does not know how much memory there is, and compiles as for the smallest phone: Google Play
      # services' code without their profile, artvm/mg_artvm.c, gms_one.)
      mkdir -p \$D/flags; touch \$D/flags/art \$D/flags/art-compile-only \$D/flags/art-keep-verified \$D/flags/art-aot-memory-4096
      for f in \$FLAGS; do touch \$D/flags/\$f; done
      (cd $WB; env \"\$@\" timeout 1500 qemu-arm -cpu $CPU -L /usr/arm-linux-gnueabihf $WB/mg_tests --java any \$P \$D \$W/android/now - 0 720x1280@320 > \$D.log 2>&1) || true
      grep -a -E 'art: (the app.s code compiled|dex2oat did not|[0-9]+ of [0-9]+ APKs|compiled ahead of time alone)' \$D.log | cut -c1-200 | sed 's/^/    /' || true
    }
    $1
    cp -r \$W/out/. '$(w "$CACHE")/$name/'; echo \"  $name: made in \$((\$(date +%s) - T0)) s\"; rm -rf \$W" || true
  if ls "$CACHE/$name"/$must > /dev/null 2>&1; then echo "$inputs" > "$CACHE/$name/.inputs"
  else rm -rf "${CACHE:?}/$name"; echo "android9-art-ready: $name was not made: each phone compiles it" >&2; return 1; fi
}

GMS=bitgapps/PrebuiltGmsCore.apk GSF=bitgapps/GoogleServicesFramework.apk SETTINGS=platform-apps/AndroidSettings.apk
PLAY=bitgapps/Phonesky.apk MICROG=bitgapps/MicroGGmsCore.apk
echo "=== The code of the package's own apps, by Megler's compile under qemu-arm ($CPU) ==="
root_there
# Google Play services' own code, then its code for every app (any app but itself has that compiled after its own: a small test
# app's), which takes what the verifier found at the first; beside it, what the verifier found of the others.
FAILED=0
made gms 'com.google.android.gms/code.dex' $GMS $GSF -- '
    run own $A/PrebuiltGmsCore.apk
    C=$(find $W/own -name "*base.apk@classes.dex"); mkdir $W/out/com.google.android.gms
    cp $C $W/out/com.google.android.gms/code.dex; cp ${C%.dex}.vdex $W/out/com.google.android.gms/code.vdex
    cp ${C%.dex}.notes $W/out/com.google.android.gms/code.notes; cp $C.megler $W/out/com.google.android.gms/stamp
    grep -q ": compiled in " $C.megler
    FLAGS=$READY_FLAGS
    run every $A/hello.apk MG_JAVA_GMS_APK=$A/PrebuiltGmsCore.apk MG_JAVA_GSF_APK=$A/GoogleServicesFramework.apk
    grep -q -E "^([0-9]+) of \1 APKs " $W/aot/gms-*/done; rm -f $W/aot/gms-*/tries; cp -r $W/aot/gms-* $W/out/' &
A=$!
for part in "settings $SETTINGS" "play $PLAY" "microg $MICROG"; do
  made ${part%% *} 'verified-*.vdex' ${part#* } -- "run own \$A/$(basename ${part#* }); cp \$W/aot/verified-*.vdex \$W/out/" || FAILED=1
done
wait $A || FAILED=1
for part in "gms $GMS" "settings $SETTINGS" "play $PLAY" "microg $MICROG"; do
  d=${part%% *}
  [ -f "$CACHE/$d/.inputs" ] && [ -f "$STAGE/${part#* }" ] || continue
  mkdir -p "$ANDROID/ready"
  (cd "$CACHE/$d" && tar cf - --exclude .inputs .) | (cd "$ANDROID/ready" && tar xf -)
done
[ ! -d "$ANDROID/ready" ] || echo "  android/ready: $(find "$ANDROID/ready" -type f | wc -l) files, $(du -sk "$ANDROID/ready" | cut -f1) KB"
exit $FAILED
