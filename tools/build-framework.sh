#!/usr/bin/env bash
# Builds the Java framework an app with an Activity runs on: android.* written
# in Java on top of libcore, with its native side in megler.* classes that the
# core answers (core/src/drivers/mg_java*.c).
#
#   tools/build-framework.sh [--force]
#
# The sources are the framework's own (core/framework: src, gen-src, and stubs
# to compile against; core/framework/NOTICE says where it came from), with the
# overlay on top (core/framework-overlay): a file there replaces the file of the
# same path under src or gen-src, and a path that is in neither is added. Each
# overlay file says at its top why it differs.
#
# A second kind of overlay file adds to a class without replacing its file:
# X.java.members holds members -- methods, fields -- that are put into the
# original's X.java (or the overlay's own, if it has one) just before the
# closing brace of the file's last, outermost class. It is for the platform's
# public members that the original's class does not have and an app calls: a
# NoSuchMethodError where Android has a method. Copying a file of two thousand
# lines to add three would hide what was added; this way the overlay holds only
# that. The file begins with comment lines that say what is added and why.
#
# A third kind takes a file of the original's away: X.java.removed, whose
# lines are comments that say why, means the original's X.java (under src or
# gen-src) is not compiled at all. It is for a class of the original's that
# has no place beside what the overlay brings in its stead: the WebView's own
# glue classes, which the WebView's APK carries, and the original's helpers of
# a WebView over WKWebView, which the overlay's android.webkit does not use.
#
# javac, then d8, with what this PC has. The generated files of gen-src are
# kept as they are; nothing regenerates them here.
#
#   out: build/framework/megler-framework.dex   (tools/dvm-android-root.sh puts
#        it in the Android root as framework/megler-framework.dex), and
#        megler-framework-classes2.dex and on where the framework has outgrown
#        one DEX file (65536 methods, fields or types)
#
# The integrity tools -- the Play Integrity device profile (megler/IntegrityProfile.java) and the external-keybox
# attestation (megler/KeyboxAttestation.java), docs/DROIDGUARD-PROGRESS.md -- are compiled in only with
# MEGLER_INTEGRITY_TOOLS=1, for one's own build; every other build, a release's among them, is without them, and
# megler/IntegrityTools.java, which every build has, answers as a device without them. Which way the DEX files were
# built is kept beside them (build/framework/integrity-tools).
#
# Nothing is rebuilt when the DEX file is newer than every source and was built with the integrity tools as asked now,
# unless --force is given. Nothing is downloaded.
#
#   MEGLER_JDK          a JDK's folder (C:\Program Files\Java\jdk1.8.0_202)
#   MEGLER_ANDROID_SDK  an Android SDK with build-tools 29.0.3 and
#                          platforms/android-29 (the user's Documents folder)
#   MEGLER_INTEGRITY_TOOLS  1: the integrity tools in the framework; unset (or 0): not
#   MEGLER_TEST_TOOLS       1: megler.Monkey in the framework, for the tests; unset (or 0): not
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FW="$ROOT/core/framework"
JDK="${MEGLER_JDK:-/c/Program Files/Java/jdk1.8.0_202}"
SDK="${MEGLER_ANDROID_SDK:-$USERPROFILE/Documents}"
BUILD_TOOLS="${MEGLER_BUILD_TOOLS_VERSION:-29.0.3}"
PLATFORM="${MEGLER_ANDROID_PLATFORM:-android-29}"
D8="$SDK/build-tools/$BUILD_TOOLS/lib/d8.jar"
LIB="$SDK/platforms/$PLATFORM/android.jar"
OVERLAY="$ROOT/core/framework-overlay"
OUT="$ROOT/build/framework"
DEX="$OUT/megler-framework.dex"
FORCE=0
[ "${1:-}" = --force ] && FORCE=1
case "${MEGLER_INTEGRITY_TOOLS:-}" in
  1) INTEGRITY=1 ;;
  0|"") INTEGRITY=0 ;;
  *) echo "MEGLER_INTEGRITY_TOOLS is 1 or nothing, not \"$MEGLER_INTEGRITY_TOOLS\"" >&2; exit 2 ;;
esac
LEAVE_OUT=()
INTEGRITY_SAID="the integrity tools in it (MEGLER_INTEGRITY_TOOLS=1)"
if [ "$INTEGRITY" = 0 ]; then
  for f in megler/IntegrityProfile.java megler/KeyboxAttestation.java; do LEAVE_OUT+=(--leave-out "$f"); done
  INTEGRITY_SAID="without the integrity tools (MEGLER_INTEGRITY_TOOLS=1 has them)"
fi
# megler.Monkey, which tries an app's buttons for the tests (the flag monkey): MEGLER_TEST_TOOLS=1 has it, a package never.
TEST_TOOLS=${MEGLER_TEST_TOOLS:-0}
[ "$TEST_TOOLS" = 1 ] || LEAVE_OUT+=(--leave-out megler/Monkey.java)
[ -x "$JDK/bin/javac" ] || [ -f "$JDK/bin/javac.exe" ] || { echo "no javac in $JDK (MEGLER_JDK)" >&2; exit 1; }
[ -f "$D8" ] && [ -f "$LIB" ] || { echo "no build-tools/$BUILD_TOOLS/lib/d8.jar or platforms/$PLATFORM/android.jar in $SDK (MEGLER_ANDROID_SDK)" >&2; exit 1; }

if [ "$FORCE" = 0 ] && [ -f "$DEX" ] && [ "$(cat "$OUT/integrity-tools" 2> /dev/null)" = "$INTEGRITY" ] && [ "$(cat "$OUT/test-tools" 2> /dev/null || echo 0)" = "$TEST_TOOLS" ] \
   && [ -z "$(find "$FW/src" "$FW/gen-src" "$FW/stubs" "$OVERLAY" "$0" "$ROOT/tools/framework-sources.py" -newer "$DEX" -type f -print -quit)" ]; then
  echo "build/framework/megler-framework.dex is newer than its sources ($(( $(wc -c < "$DEX" | tr -d " ") / 1024 )) KB), $INTEGRITY_SAID"
  exit 0
fi

mkdir -p "$OUT"
# (Until this build has made its DEX files, none here says which way it was built.)
rm -f "$OUT/integrity-tools" "$OUT/test-tools"
rm -rf "$OUT/stubs" "$OUT/classes" "$OUT/dex"
mkdir -p "$OUT/stubs" "$OUT/classes" "$OUT/dex"
# javac is a Windows program: it is given the lists as files, with drive letters and forward slashes.
win() { sed -E 's|^/([a-zA-Z])/|\1:/|; s|.*|"&"|'; }
if command -v cygpath >/dev/null 2>&1; then m() { cygpath -m "$1"; }; else m() { printf "%s" "$1"; }; fi

python "$ROOT/tools/framework-sources.py" "$(m "$FW")" "$(m "$OVERLAY")" "$(m "$OUT")" ${LEAVE_OUT[@]+"${LEAVE_OUT[@]}"}

"$JDK/bin/javac" -nowarn -source 8 -target 8 -encoding UTF-8 -d "$(m "$OUT/stubs")" "@$(m "$OUT/stubs.arg")" 2> "$OUT/javac-stubs.log" \
  || { grep -v '^Note:\|^warning:' "$OUT/javac-stubs.log" | head -40 >&2; echo "javac failed on the stubs" >&2; exit 1; }
"$JDK/bin/javac" -nowarn -source 8 -target 8 -encoding UTF-8 -Xmaxerrs 200 -cp "$(m "$OUT/stubs")" -d "$(m "$OUT/classes")" "@$(m "$OUT/sources.arg")" 2> "$OUT/javac.log" \
  || { grep -v '^Note:\|^warning:' "$OUT/javac.log" | head -60 >&2; echo "javac failed (build/framework/javac.log)" >&2; exit 1; }
(cd "$OUT/classes" && "$JDK/bin/jar" cf ../classes.jar .)
echo "framework: $(find "$OUT/classes" -name '*.class' | wc -l) classes compiled"
# The methods that are signatures alone, for the runtime to say when an app first calls one (tools/list-stubs.py).
python "$ROOT/tools/list-stubs.py" "$(m "$OUT/classes")" "$(m "$OUT/sources.txt")" "$(m "$FW")" "$(m "$OVERLAY")" "$(m "$OUT/megler-stubs.txt")" \
  || { echo "tools/list-stubs.py failed" >&2; exit 1; }
# Nothing narrower than Android has it: an app's call of TextView.onSaveInstanceState was an IllegalAccessError (tools/framework-access.py).
for p in android-35 "$PLATFORM"; do [ -f "$SDK/platforms/$p/android.jar" ] && break; done
python "$ROOT/tools/framework-access.py" "$(m "$SDK/platforms/$p/android.jar")" "$(m "$OUT/classes")" > "$OUT/access.txt" \
  || { cat "$OUT/access.txt" >&2; echo "the framework has these narrower or otherwise than Android (tools/framework-access.py)" >&2; exit 1; }
# --min-api 26 as the original: interfaces keep their default and static methods; lambdas become classes.
"$JDK/bin/java" -cp "$(m "$D8")" com.android.tools.r8.D8 --release --min-api 26 --lib "$(m "$LIB")" --output "$(m "$OUT/dex")" "$(m "$OUT/classes.jar")" 2> "$OUT/d8.log" \
  || { head -40 "$OUT/d8.log" >&2; echo "d8 failed (build/framework/d8.log)" >&2; exit 1; }
# A DEX file holds 65536 methods, fields and types of each kind at most, and d8 writes another once the framework has
# more (65514 methods in the first, 2026-11-08): the first is megler-framework.dex, the others megler-framework-
# classes2.dex and on beside it, which the runtime adds after it (core/src/drivers/mg_java.c, add_framework_parts) --
# none left of a build that wrote more of them.
rm -f "$OUT"/megler-framework-classes*.dex
mv "$OUT/dex/classes.dex" "$DEX"
PARTS=1
while [ -f "$OUT/dex/classes$((PARTS + 1)).dex" ]; do
  PARTS=$((PARTS + 1))
  mv "$OUT/dex/classes$PARTS.dex" "$OUT/megler-framework-classes$PARTS.dex"
done
rm -rf "$OUT/dex" "$OUT/classes" "$OUT/stubs" "$OUT/classes.jar"
# And by their numbers in the DEX files, for ART (tools/framework-stub-bits.py).
"${MEGLER_PYTHON:-python}" -I "$ROOT/tools/framework-stub-bits.py" "$(m "$OUT/megler-stubs.txt")" "$(m "$OUT/megler-stubs.bits")" "$(m "$DEX")" \
  $(for n in $(seq 2 "$PARTS"); do m "$OUT/megler-framework-classes$n.dex"; done) || { echo "tools/framework-stub-bits.py failed" >&2; exit 1; }
MORE=""
if [ "$PARTS" = 2 ]; then
  MORE=" and a second DEX file of it (megler-framework-classes2.dex, $(( $(wc -c < "$OUT/megler-framework-classes2.dex" | tr -d " ") / 1024 )) KB)"
elif [ "$PARTS" -gt 2 ]; then
  MORE=" and $((PARTS - 1)) more DEX files of it (megler-framework-classes2.dex to classes$PARTS.dex, $(( $(cat "$OUT"/megler-framework-classes*.dex | wc -c) / 1024 )) KB)"
fi
echo "built build/framework/megler-framework.dex ($(( $(wc -c < "$DEX" | tr -d " ") / 1024 )) KB)$MORE, $INTEGRITY_SAID"
# Nothing final that Android leaves open: ART refuses an app's class that overrides it (tools/framework-finals.py).
DEXDUMP="$SDK/build-tools/${MEGLER_BUILD_TOOLS_VERSION:-29.0.3}/dexdump.exe"; [ -x "$DEXDUMP" ] || DEXDUMP="${DEXDUMP%.exe}"
SDKJAR="$SDK/platforms/android-35/android.jar"; [ -f "$SDKJAR" ] || SDKJAR="$SDK/platforms/android-29/android.jar"
if [ -x "$DEXDUMP" ] && [ -f "$SDKJAR" ]; then
  "${MEGLER_PYTHON:-python}" -I "$ROOT/tools/framework-finals.py" "$DEXDUMP" "$SDKJAR" "$OUT"/megler-framework*.dex > "$OUT/finals.txt" ||
    { cat "$OUT/finals.txt"; echo "the framework makes final what Android leaves open (tools/framework-finals.py)"
      # (Its DEX files go, so that the next build does not take them for up to date.)
      rm -f "$OUT"/megler-framework*.dex; exit 1; }
  # And every class what Android's of its name is: a superclass or an interface left out is a ClassCastException, or a whole
  # class that ART refuses, where an app or Android's own code takes it for one (tools/framework-supertypes.py).
  "${MEGLER_PYTHON:-python}" -I "$ROOT/tools/framework-supertypes.py" "$DEXDUMP" "$SDKJAR" "$OUT"/megler-framework*.dex > "$OUT/supertypes.txt" ||
    { cat "$OUT/supertypes.txt"; echo "classes of the framework are not what Android's are (tools/framework-supertypes.py)"
      rm -f "$OUT"/megler-framework*.dex; exit 1; }
fi
echo "$INTEGRITY" > "$OUT/integrity-tools"
echo "$TEST_TOOLS" > "$OUT/test-tools"
