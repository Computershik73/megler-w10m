#!/bin/bash
# Builds Megler.app and its Cydia package, inside WSL:
#   bash tools/build-ios.sh [--install] [--version X.Y.Z.N] [--bitgapps ZIP [--gms APK] [--play-store APK] [--microg APK]]
#
# The core (core/src, to AAPCS) and the shell (app/ios, Objective-C, the way
# iOS expects) are compiled here (tools/ios-env.sh says how each, docs/IOS-ABI.md
# why), linked into one armv7 program for iOS 6, signed with ldid with
# tools/ios.entitlements, and put with the guest libraries of the
# self-test into packages/megler_<version>_iphoneos-arm.deb. --install puts the
# package on the device on USB (tools/ios-device.sh) and installs it with dpkg.
# Megler's words in every language it has go in too (app/Megler/strings, with the
# iOS shell's own over them: app/ios/strings; app/ios/MGStrings.h).
#
# --bitgapps ZIP: Google's apps in the package, as tools/build-appx.sh puts them
# in the W10M package: Google Play services, the Google Services Framework and
# Google Play Store out of a BiTGApps archive for 32-bit ARM (or, instead of its
# Google Play services and Play Store, --gms and --play-store), and microG
# (--microg), in Megler.app/bundled under the names the library looks for
# (PrebuiltGmsCore.apk, GoogleServicesFramework.apk, Phonesky.apk,
# MicroGGmsCore.apk). The library asks at its first start whether to install
# Google Play (app/ios/MGGoogle.h); apps run with microG meanwhile. Android's own
# Settings (build/android9/apps/android-settings.apk) go in Megler.app/platform-apps.
#
# --version: the release's version (0.1.0.903), which Megler's updates compare
# with the releases on GitHub (app/ios/MGOta.h): the package to publish is then
# Megler_<version>_iOS.deb. Without it the package is a development build,
# 0.1.0.0, which asks GitHub for updates only when asked (Info.plist MeglerDevBuild).
#
# The build number (app/ios/build-number.txt) grows with each package, so that
# dpkg and SpringBoard take every package for a new one.
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${MEGLER_IOS_BUILD:-$HOME/megler-ios-build}/app"
INSTALL=0
BITGAPPS="" GMS_APK="" PLAY_STORE_APK="" MICROG_APK="" VERSION=""
while [ $# -gt 0 ]; do
  case "$1" in
    --install) INSTALL=1 ;;
    --version) VERSION="$2"; shift ;;
    --bitgapps) BITGAPPS="$2"; shift ;;
    --gms) GMS_APK="$2"; shift ;;
    --play-store) PLAY_STORE_APK="$2"; shift ;;
    --microg) MICROG_APK="$2"; shift ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done
if [ -n "$BITGAPPS" ]; then
  [ -f "$BITGAPPS" ] || { echo "--bitgapps archive not found: $BITGAPPS" >&2; exit 2; }
  for f in "$GMS_APK" "$PLAY_STORE_APK" "$MICROG_APK"; do [ -z "$f" ] || [ -f "$f" ] || { echo "not found: $f" >&2; exit 2; }; done
elif [ -n "$GMS_APK$PLAY_STORE_APK$MICROG_APK" ]; then
  echo "--gms, --play-store and --microg go with --bitgapps (whose Google Services Framework is used)" >&2; exit 2
fi
DEV=0
if [ -z "$VERSION" ]; then VERSION=0.1.0.0; DEV=1; fi
echo "$VERSION" | grep -qE '^[0-9]+(\.[0-9]+){3}$' || { echo "--version: X.Y.Z.N, as a release names it (0.1.0.903)" >&2; exit 2; }
cd "$ROOT"
. tools/ios-env.sh
mkdir -p "$OUT/obj" "$ROOT/packages"
SQL=""
[ -f build/sqlite/sqlite3.c ] && SQL="-DMG_HAVE_SQLITE=1 -Ibuild/sqlite"
WEBP=""
[ -f build/webp/src/dec/webp_dec.c ] && WEBP="-DMG_HAVE_WEBP=1 -Ibuild/webp"
FLAGS_NOW="$CORE_CFLAGS $SQL $WEBP"
[ "$(cat "$OUT/flags" 2>/dev/null)" = "$FLAGS_NOW" ] || rm -f "$OUT"/obj/*.o
echo "$FLAGS_NOW" > "$OUT/flags"

SHELL_CFLAGS="-target armv7-apple-ios6.0 -isysroot $SDK $ARMV7 -fobjc-arc -Icore/include -Wall -Wno-unused-parameter -Wno-deprecated-declarations -D_FORTIFY_SOURCE=0 -O1 -g"

compile() {
  local src="$1" kind="$2" obj="$OUT/obj/$(echo "$1" | tr '/' '_').o"
  if [ ! -f "$obj" ] || [ "$src" -nt "$obj" ] \
     || [ -n "$(find core/include core/src app/ios \( -name '*.h' -o -name '*.inc' \) -newer "$obj" -print -quit)" ]; then
    case "$kind" in
      asm) "$CC" $ASM_FLAGS -c "$src" -o "$obj" 2> "$obj.log" || { cat "$obj.log"; return 1; } ;;
      sys) "$CC" $SYS_CFLAGS -O1 -g -c "$src" -o "$obj" 2> "$obj.log" || { cat "$obj.log"; return 1; } ;;
      shell) "$CC" $SHELL_CFLAGS -c "$src" -o "$obj" 2> "$obj.log" || { cat "$obj.log"; return 1; } ;;
      *) "$CC" $CORE_CFLAGS $SQL $WEBP -O2 -g -Icore/third_party/zlib -Icore/third_party/libxaac -Icore/third_party/libvpx $3 -c "$src" -o "$obj" 2> "$obj.log" || { cat "$obj.log"; return 1; } ;;
    esac
    grep -v -e "unused function 'load_class_desc'" -e 'load_class_desc(const char' "$obj.log" | grep -q 'warning\|error' && cat "$obj.log" || true
  fi
  return 0
}
export -f compile
export OUT CC CORE_CFLAGS SYS_CFLAGS ASM_FLAGS SHELL_CFLAGS SQL WEBP

SRCS_CORE=$(find core/src -maxdepth 3 -name '*.c' ! -path 'core/src/host/darwin/*' | sort)
# The tests megler_selftest runs; mg_tests_main.c is the command-line program's main.
SRCS_TESTS=$(find core/tests -maxdepth 1 -name '*.c' ! -name 'mg_tests_main.c' | sort)
SRCS_Z=$(find core/third_party/zlib -maxdepth 1 -name '*.c' ! -name 'gz*.c' | sort)
# (malloc's packing is a library of its own, loaded before iOS's: below.)
SRCS_SYS=$(find core/src/host/darwin -name '*.c' ! -name 'mg_darwin_malloc.c' | sort)
SRCS_ASM=$(find core/src/host/darwin app/ios -name '*.S' | sort)
SRCS_SHELL=$(find app/ios -name '*.m' | sort)
FAIL=0
printf '%s\n' $SRCS_CORE $SRCS_TESTS | xargs -P "$JOBS" -I{} bash -c 'compile {} core ""' || FAIL=1
printf '%s\n' $SRCS_Z | xargs -P "$JOBS" -I{} bash -c 'compile {} core "-w"' || FAIL=1
printf '%s\n' $SRCS_SYS | xargs -P "$JOBS" -I{} bash -c 'compile {} sys ""' || FAIL=1
printf '%s\n' $SRCS_ASM | xargs -P "$JOBS" -I{} bash -c 'compile {} asm ""' || FAIL=1
printf '%s\n' $SRCS_SHELL | xargs -P "$JOBS" -I{} bash -c 'compile {} shell ""' || FAIL=1
[ "$FAIL" = 0 ] || { echo "compile failed"; exit 1; }
# Only the objects of this build's sources: one left by a file since removed would be linked in too.
OBJS=()
for src in $SRCS_CORE $SRCS_TESTS $SRCS_Z $SRCS_SYS $SRCS_ASM $SRCS_SHELL; do OBJS+=("$OUT/obj/$(echo "$src" | tr '/' '_').o"); done

BUILD=$(( $(cat app/ios/build-number.txt 2>/dev/null || echo 0) + 1 ))
APP="$OUT/stage/Applications/Megler.app"
rm -rf "$OUT/stage"
mkdir -p "$APP/selftest/runtime" "$OUT/stage/DEBIAN"
rm -f "$APP/Megler"
# iOS's malloc packed (core/src/host/darwin/mg_darwin_malloc.c) as a library, the first the program loads: its constructor
# runs once libSystem is there and before UIKit's and the rest, whose first blocks would have iOS's malloc take its regions.
# By its full name: an app of its own is a link to this program in another folder (MGSeparateApps.h).
MALLOC_LIB=libmgmalloc.dylib
if [ ! -f "$OUT/$MALLOC_LIB" ] || [ core/src/host/darwin/mg_darwin_malloc.c -nt "$OUT/$MALLOC_LIB" ] || [ tools/build-ios.sh -nt "$OUT/$MALLOC_LIB" ]; then
  "$CC" $SYS_CFLAGS -O2 -g -DMG_MALLOC_LIBRARY=1 -dynamiclib -Wl,-dead_strip -install_name "/Applications/Megler.app/$MALLOC_LIB" \
    -o "$OUT/$MALLOC_LIB" core/src/host/darwin/mg_darwin_malloc.c 2> "$OUT/$MALLOC_LIB.log" || { cat "$OUT/$MALLOC_LIB.log"; exit 1; }
fi
cp "$OUT/$MALLOC_LIB" "$APP/"
"$CC" $LD_FLAGS -o "$APP/Megler" "$OUT/$MALLOC_LIB" "${OBJS[@]}" \
  -framework UIKit -framework Foundation -framework QuartzCore -framework CoreGraphics -framework OpenGLES \
  -framework AudioToolbox -framework AVFoundation -framework CoreText -framework ImageIO -framework MobileCoreServices -framework CoreLocation -framework MediaPlayer \
  -framework CoreMedia -framework CoreVideo -framework CoreMotion \
  -Wl,-U,'_OBJC_CLASS_$_NSObject' -Wl,-U,'_OBJC_METACLASS_$_NSObject' 2>&1 | sed 's/ld: warning/\nld: warning/g' \
  | grep -v -e 'built for newer iOS version' -e 'built for iOS Simulator' -e 'building for iOS 6.0.0 is deprecated' -e '^ld: warning: *$' -e '^\s*$' || true
[ -f "$APP/Megler" ] || { echo "link failed"; exit 1; }
python3 tools/ios-check-imports.py "$APP/Megler" "$TC/nm"
python3 tools/ios-check-imports.py "$APP/$MALLOC_LIB" "$TC/nm"
"$LDID" -S "$APP/$MALLOC_LIB"
"$LDID" -S"$ROOT/tools/ios.entitlements" "$APP/Megler"
# The setuid helper that puts the apps Megler makes of APKs in /Applications (app/ios-helper/megler-helper.c).
"$CC" $LD_FLAGS $ARMV7 -O1 -Wall -framework CoreFoundation -o "$APP/megler-helper" app/ios-helper/megler-helper.c 2>&1 | sed 's/ld: warning/\nld: warning/g' \
  | grep -v -e 'built for newer iOS version' -e 'built for iOS Simulator' -e 'building for iOS 6.0.0 is deprecated' -e '^ld: warning: *$' -e '^\s*$' || true
[ -f "$APP/megler-helper" ] || { echo "the helper did not link"; exit 1; }
"$LDID" -S"$ROOT/tools/ios-helper.entitlements" "$APP/megler-helper"

sed -e "s/@BUILD@/$BUILD/" -e "s/@VERSION@/$VERSION/" app/ios/Info.plist > "$APP/Info.plist"
# (A development build says so: its updates are asked for only by Check Now.)
[ "$DEV" = 1 ] && sed -i 's|^</dict>|\t<key>MeglerDevBuild</key>\n\t<true/>\n</dict>|' "$APP/Info.plist"
mkdir -p "$APP/strings"
cp app/Megler/strings/*.json "$APP/strings/"
[ -d app/ios/strings ] && cp app/ios/strings/*.json "$APP/strings/"
# Android's own Settings (AOSP 9's: tools/android9-unpack.sh settings), which the library puts in once (app/ios/MGPlatformApps.h).
if [ -f build/android9/apps/android-settings.apk ]; then
  mkdir -p "$APP/platform-apps"
  cp build/android9/apps/android-settings.apk "$APP/platform-apps/AndroidSettings.apk"
else
  echo "    (no build/android9/apps/android-settings.apk -- tools/android9-unpack.sh settings: no Android Settings in the package)"
fi
if [ -n "$BITGAPPS" ]; then
  mkdir -p "$APP/bundled"
  python3 tools/bitgapps-extract.py "$BITGAPPS" "$APP/bundled"
  [ -n "$GMS_APK" ] && cp "$GMS_APK" "$APP/bundled/PrebuiltGmsCore.apk" && echo "    instead: PrebuiltGmsCore.apk is $(basename "$GMS_APK")"
  [ -n "$PLAY_STORE_APK" ] && cp "$PLAY_STORE_APK" "$APP/bundled/Phonesky.apk" && echo "    instead: Phonesky.apk is $(basename "$PLAY_STORE_APK")"
  [ -n "$MICROG_APK" ] && cp "$MICROG_APK" "$APP/bundled/MicroGGmsCore.apk" && echo "    microG: $(basename "$MICROG_APK")"
  # (Google's apps of 32-bit ARM only: Megler for iOS runs no other code -- tools/bitgapps-check.py, as for the W10M package.)
  python3 tools/bitgapps-check.py armeabi-v7a "$APP/bundled" || { echo "--bitgapps: an APK above is not for armeabi-v7a" >&2; exit 1; }
fi
python3 tools/ios-make-icons.py "$APP"
cp build/guest/armeabi-v7a/*.so "$APP/selftest/" 2>/dev/null || echo "(no guest libraries: the self-test in the app will say so; tools/build-guest.sh makes them)"
cp build/guest/armeabi-v7a/runtime/*.so "$APP/selftest/runtime/" 2>/dev/null || true
cp build/guest/armeabi-v7a/native-test.apk "$APP/selftest/" 2>/dev/null || true
[ -f build/guest/demo/megler-demo.apk ] && cp build/guest/demo/megler-demo.apk "$APP/megler-demo.apk"

sed -e "s/@BUILD@/$BUILD/" -e "s/@VERSION@/$VERSION/" app/ios/control > "$OUT/stage/DEBIAN/control"
cp app/ios/postinst "$OUT/stage/DEBIAN/postinst"
cp app/ios/prerm "$OUT/stage/DEBIAN/prerm"
chmod 755 "$OUT/stage/DEBIAN/postinst" "$OUT/stage/DEBIAN/prerm" "$APP/Megler"
chmod 4755 "$APP/megler-helper"
find "$OUT/stage" -type d -exec chmod 755 {} +
DEB="megler_${VERSION}-${BUILD}_iphoneos-arm.deb"
# gzip: the dpkg of iOS 6's Cydia reads nothing newer.
dpkg-deb -Zgzip --root-owner-group -b "$OUT/stage" "$ROOT/packages/$DEB" > /dev/null
echo "$BUILD" > app/ios/build-number.txt
echo "built packages/$DEB ($(du -h "$ROOT/packages/$DEB" | cut -f1))"
[ "$DEV" = 1 ] || echo "  for the release: publish it as Megler_${VERSION}_iOS.deb (docs/RELEASES.md)"

if [ "$INSTALL" = 1 ]; then
  . tools/ios-device.sh
  dev_put "$ROOT/packages/$DEB" /tmp/megler.deb
  dev_ssh "dpkg -i /tmp/megler.deb && rm /tmp/megler.deb"
  echo "installed $DEB"
fi
