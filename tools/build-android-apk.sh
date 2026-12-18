#!/usr/bin/env bash
# Packs Megler for Android (docs/ANDROID.md) into build/android/MeglerDroid.apk, without Gradle: the shell's resources
# (aapt2), its Java (javac, then d8 for Android 4.4's Dalvik), the native library of each ABI built by
# tools/build-android.sh lib <abi> (stripped of its debugging information; the unstripped one stays beside it for
# symbols), aligned and signed.
#
#   tools/build-android-apk.sh [<abi>...] [--release]
#
# The ABIs named (else every one whose library is built). Signed with build/android/megler-debug.keystore, made here the
# first time, unless MEGLER_ANDROID_KEYSTORE names another (MEGLER_ANDROID_KEYPASS its password, MEGLER_ANDROID_KEYALIAS
# its key).
#
# Environment:
#   MEGLER_ANDROID_SDK   an SDK with build-tools 29.0.3 and platforms/android-30 (C:\Users\User\Documents)
#   MEGLER_JDK           a JDK 8 or later (C:\Program Files\Java\jdk1.8.0_202)
#   MEGLER_LLVM          LLVM's bin, for llvm-strip (C:\Program Files\LLVM\bin)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ABIS=()
RELEASE=0
for a in "$@"; do
  case "$a" in
    --release) RELEASE=1 ;;
    armeabi-v7a|arm64-v8a|x86|x86_64) ABIS+=("$a") ;;
    *) echo "unknown argument: $a" >&2; exit 2 ;;
  esac
done
if [ ${#ABIS[@]} = 0 ]; then
  for a in armeabi-v7a arm64-v8a x86 x86_64; do
    if [ -f "$ROOT/build/android/$a/libmegler.so" ]; then ABIS+=("$a"); fi
  done
fi
[ ${#ABIS[@]} -gt 0 ] || { echo "no native library built: tools/build-android.sh lib <abi> first" >&2; exit 1; }

SDK="${MEGLER_ANDROID_SDK:-/c/Users/User/Documents}"
BT="$SDK/build-tools/${MEGLER_ANDROID_BUILD_TOOLS:-29.0.3}"
JAR="$SDK/platforms/${MEGLER_ANDROID_PLATFORM:-android-30}/android.jar"
JDK="${MEGLER_JDK:-/c/Program Files/Java/jdk1.8.0_202}"
LLVM="${MEGLER_LLVM:-/c/Program Files/LLVM/bin}"
for f in "$BT/aapt2.exe" "$BT/zipalign.exe" "$BT/lib/d8.jar" "$BT/lib/apksigner.jar" "$JAR" "$JDK/bin/javac.exe"; do
  [ -f "$f" ] || { echo "missing: $f (set MEGLER_ANDROID_SDK / MEGLER_JDK)" >&2; exit 1; }
done
m() { cygpath -m "$1"; }

APP="$ROOT/app/MeglerDroid"
OUT="$ROOT/build/android/apk"
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"
VERSION_NAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$APP/AndroidManifest.xml" | head -1)"
# (The version code: the core's build number when there is one, so that each build installs over the last.)
VERSION_CODE="$(cat "$ROOT/app/Megler/build-number.txt" 2>/dev/null | tr -dc 0-9 || true)"
[ -n "$VERSION_CODE" ] || VERSION_CODE=1

# The self-test's guest libraries and DEX files, as the Windows package has them in selftest/ (core/src/mg_diag.c): each
# ABI's in assets/selftest/<abi>, the Dalvik runtime's DEX files in assets/selftest/dvm; the phone's Self-test unpacks its
# own ABI's (PlayerActivity.selfTest). From build/guest (tools/build-guest.sh <abi>, tools/build-dvm-fixtures.sh), or
# MEGLER_GUEST_ROOT; an ABI without them goes without, and its Self-test runs what needs no guest code.
GUEST_ROOT="${MEGLER_GUEST_ROOT:-$ROOT/build/guest}"
mkdir -p "$OUT/assets"
for a in "${ABIS[@]}"; do
  G="$GUEST_ROOT/$a"
  [ -f "$G/libt_basic.so" ] || { echo "  (no guest test libraries for $a in $GUEST_ROOT: its Self-test runs without them)"; continue; }
  D="$OUT/assets/selftest/$a"
  mkdir -p "$D"
  cp "$G"/*.so "$D/"
  for sub in runtime system; do
    if ls "$G/$sub"/*.so > /dev/null 2>&1; then mkdir -p "$D/$sub"; cp "$G/$sub"/*.so "$D/$sub/"; fi
  done
  if ls "$G"/*.apk > /dev/null 2>&1; then cp "$G"/*.apk "$D/"; fi
done
if [ -d "$GUEST_ROOT/armeabi-v7a/dvm" ]; then mkdir -p "$OUT/assets/selftest/dvm"; cp "$GUEST_ROOT/armeabi-v7a/dvm/"* "$OUT/assets/selftest/dvm/"; fi

# Resources, and R.java for the Java.
"$BT/aapt2.exe" compile --dir "$(m "$APP/res")" -o "$(m "$OUT/res/res.zip")"
"$BT/aapt2.exe" link -I "$(m "$JAR")" --manifest "$(m "$APP/AndroidManifest.xml")" -o "$(m "$OUT/base.apk")" -A "$(m "$OUT/assets")" \
  --java "$(m "$OUT/gen")" --min-sdk-version 19 --target-sdk-version 23 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --replace-version \
  --auto-add-overlay "$(m "$OUT/res/res.zip")"

# The Java: as Java 7 for Android 4.4's Dalvik, against Android 11's API (each newer call is behind a check of the device's).
mapfile -t JAVA < <(find "$APP/java" "$OUT/gen" -name '*.java')
JW=()
for j in "${JAVA[@]}"; do JW+=("$(m "$j")"); done
"$JDK/bin/javac.exe" -encoding UTF-8 -source 1.7 -target 1.7 -bootclasspath "$(m "$JAR")" -Xlint:-options -d "$(m "$OUT/classes")" "${JW[@]}"
mapfile -t CLASSES < <(find "$OUT/classes" -name '*.class')
CW=()
for c in "${CLASSES[@]}"; do CW+=("$(m "$c")"); done
"$JDK/bin/java.exe" -cp "$(m "$BT/lib/d8.jar")" com.android.tools.r8.D8 --release --min-api 19 --lib "$(m "$JAR")" --output "$(m "$OUT/dex")" "${CW[@]}"

# The native libraries, without their debugging information.
for a in "${ABIS[@]}"; do
  mkdir -p "$OUT/lib/$a"
  "$LLVM/llvm-strip.exe" --strip-debug -o "$(m "$OUT/lib/$a/libmegler.so")" "$(m "$ROOT/build/android/$a/libmegler.so")"
done

# classes.dex and lib/ into the APK aapt2 made.
python -I - "$(m "$OUT/base.apk")" "$(m "$OUT/dex/classes.dex")" "$(m "$OUT/lib")" <<'PY'
import os, sys, zipfile
apk, dex, libs = sys.argv[1:4]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
    for abi in sorted(os.listdir(libs)):
        for name in sorted(os.listdir(os.path.join(libs, abi))):
            z.write(os.path.join(libs, abi, name), "lib/%s/%s" % (abi, name))
PY

"$BT/zipalign.exe" -p -f 4 "$(m "$OUT/base.apk")" "$(m "$OUT/aligned.apk")"

KS="${MEGLER_ANDROID_KEYSTORE:-$ROOT/build/android/megler-debug.keystore}"
PASS="${MEGLER_ANDROID_KEYPASS:-android}"
ALIAS="${MEGLER_ANDROID_KEYALIAS:-megler}"
if [ ! -f "$KS" ]; then
  [ "$RELEASE" = 0 ] || { echo "a release is signed with a key of its own: set MEGLER_ANDROID_KEYSTORE" >&2; exit 1; }
  "$JDK/bin/keytool.exe" -genkeypair -keystore "$(m "$KS")" -storepass "$PASS" -keypass "$PASS" -alias "$ALIAS" -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Megler debug" > /dev/null
  echo "made a debug key: $KS"
fi
APK="$ROOT/build/android/MeglerDroid.apk"
"$JDK/bin/java.exe" -jar "$(m "$BT/lib/apksigner.jar")" sign --ks "$(m "$KS")" --ks-pass "pass:$PASS" --ks-key-alias "$ALIAS" \
  --min-sdk-version 19 --out "$(m "$APK")" "$(m "$OUT/aligned.apk")"
"$JDK/bin/java.exe" -jar "$(m "$BT/lib/apksigner.jar")" verify --min-sdk-version 19 "$(m "$APK")"
echo "built $APK ($(stat -c %s "$APK") bytes: ${ABIS[*]}; version $VERSION_NAME ($VERSION_CODE))"
