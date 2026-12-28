#!/bin/bash
# ART's boot image and Megler's framework compiled for iOS: tools/android9-art-image.sh's, but for where they are to be. A
# 32-bit iOS process has its addresses below 0x40000000, the system's libraries from 0x30000000 or so up; the other
# hosts' image is made for 0x50000000. The core holds the place from its start (MG_ART_IMAGE_AT, bionic/mg_bionic.h).
#
#   tools/ios-art-image.sh          (from Git Bash; after tools/build-framework.sh, tools/build-libcore-overlay.sh and
#                                    tools/build-tests.sh arm --no-run)
#
# Made in build/ios-art, with copies of what it is made from, so that build/android9/image -- which other checkouts
# share -- stays theirs. What the iPad's Android root needs of it: image/arm as framework/arm, image/oat/arm and
# image/extra/framework/oat/arm as framework/oat/arm, image/extra/framework/arm/framework.facts beside boot.id.
#
#   MEGLER_ART_FROM     the folder whose lib-art and root-art are taken (build/android9)
#   MEGLER_WSL_BUILD    where mg_tests was built (~/megler-build); the image's own folder is that with -art after it
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
A9="${MEGLER_ART_FROM:-build/android9}"
OUT=build/ios-art
WB="${MEGLER_WSL_BUILD:-~/megler-build}"
mkdir -p "$OUT/lib-art" "$OUT/root-art/framework" "$OUT/root/framework"
cp "$A9/lib-art/"*.so "$OUT/lib-art/"
cp "$A9/root-art/framework/"*.jar "$OUT/root-art/framework/"
cp build/framework/megler-framework.dex build/framework/megler-framework-classes2.dex build/libcore-overlay/megler-libcore.dex \
      build/android9/root/framework/org.apache.http.legacy.dex "$OUT/root/framework/"
# (wsl.exe hands the command to a shell of its own first: no variables but HOME in it.)
# (ART's libraries and jars put there anew each time: android9-art-image.sh does so only where it makes the boot image, and
# keeps one made from the same files.)
HERE="$(MSYS_NO_PATHCONV=1 wsl.exe -- wslpath -a "$(pwd -W)" | tr -d '\r')"
W="\$HOME${WB#\~}"
MSYS_NO_PATHCONV=1 wsl.exe -- bash -c "set -e
  mkdir -p $W-art/android-root
  cp -u $W/mg_tests $W-art/
  cp -ru $W/android-root/. $W-art/android-root/
  rm -rf $W-art/android-root/lib-art $W-art/android-root/framework/art $W-art/android-root/framework/arm $W-art/android-root/megler-art $W-art/android-root/framework/megler-*
  mkdir -p $W-art/android-root/lib-art $W-art/android-root/framework/art
  cp '$HERE/$OUT/lib-art/'*.so $W-art/android-root/lib-art/
  cp '$HERE/$OUT/root-art/framework/'*.jar $W-art/android-root/framework/art/"
AT="$(sed -n 's/^#define MG_ART_IMAGE_AT_IOS \(0x[0-9a-f]*\)u.*/\1/p' core/src/bionic/mg_bionic.h | head -1)"
[ -n "$AT" ] || { echo "ios-art-image: no MG_ART_IMAGE_AT_IOS in core/src/bionic/mg_bionic.h" >&2; exit 1; }
# (The code for a Cortex-A9: the A4 and the A5, of the iPhone 4 to the iPad mini, have no instruction that divides.)
MEGLER_ANDROID9="$OUT" MEGLER_ART_BASE="$AT" MEGLER_ART_VARIANT=cortex-a9 MEGLER_WSL_BUILD="$WB-art" bash tools/android9-art-image.sh
