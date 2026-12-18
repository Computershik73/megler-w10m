#!/usr/bin/env bash
# Packs the Android root -- the folder Megler's Java runtime starts Android's libcore and its own Android 14 framework
# from (tools/dvm-android-root.sh, docs/JAVA.md) -- for Megler on Android (docs/ANDROID.md): a ZIP the phone's Megler
# installs with Install Android root (Library.installRoot), into its own files/root.
#
#   tools/build-android-root.sh <abi> [--no-webview] [--root <folder>]
#
#   <abi>          the phone's: armeabi-v7a (build/android9/root), arm64-v8a, x86_64, x86 (build/android9/root-<abi>);
#                  made by tools/dvm-android-root.sh where it is not there
#   --no-webview   without app/webview, Chromium's WebView (some 80 MB): a pack for apps that show no web pages
#   --root         another root folder to pack
#
# Writes build/android/megler-root-<abi>.zip. The root's libraries are the ABI's: a root is for phones of that ABI.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ABI="${1:-}"
shift || true
WEBVIEW=1
FROM=""
while [ $# -gt 0 ]; do
  case "$1" in
    --no-webview) WEBVIEW=0 ;;
    --root) FROM="$2"; shift ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done
case "$ABI" in
  armeabi-v7a) DEFAULT="$ROOT/build/android9/root" ;;
  arm64-v8a|x86|x86_64) DEFAULT="$ROOT/build/android9/root-$ABI" ;;
  *) echo "usage: tools/build-android-root.sh armeabi-v7a|arm64-v8a|x86|x86_64 [--no-webview] [--root <folder>]" >&2; exit 2 ;;
esac
FROM="${FROM:-$DEFAULT}"
if [ ! -d "$FROM/framework" ]; then
  if [ "$ABI" = armeabi-v7a ]; then bash "$ROOT/tools/dvm-android-root.sh"; else bash "$ROOT/tools/dvm-android-root.sh" --abi "$ABI"; fi
fi
[ -d "$FROM/framework" ] || { echo "no Android root at $FROM" >&2; exit 1; }
OUT="$ROOT/build/android/megler-root-$ABI.zip"
mkdir -p "$ROOT/build/android"
python -I - "$(cygpath -m "$FROM")" "$(cygpath -m "$OUT")" "$WEBVIEW" "$ABI" <<'PY'
import os, sys, time, zipfile
src, out, webview, abi = sys.argv[1], sys.argv[2], sys.argv[3] == "1", sys.argv[4]
tmp = out + ".new"
n = 0
size = 0
# What is compressed already is stored as it is: the phone unpacks the pack faster.
stored = (".apk", ".jar", ".png", ".webp", ".ttf", ".otf", ".ttc", ".zip", ".gz")
with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, allowZip64=True) as z:
    for base, dirs, files in os.walk(src):
        dirs.sort()
        rel = os.path.relpath(base, src).replace(os.sep, "/")
        if not webview and (rel == "app/webview" or rel.startswith("app/webview/")):
            continue
        for f in sorted(files):
            path = os.path.join(base, f)
            name = f if rel == "." else rel + "/" + f
            z.write(path, name, zipfile.ZIP_STORED if f.lower().endswith(stored) else zipfile.ZIP_DEFLATED)
            n += 1
            size += os.path.getsize(path)
    z.writestr("megler-root.txt", "abi=%s\nwebview=%d\nmade=%s\n" % (abi, webview, time.strftime("%Y-%m-%d %H:%M:%S")))
os.replace(tmp, out)
print("packed %d files, %d MB, into %s (%d MB)" % (n, size >> 20, out, os.path.getsize(out) >> 20))
PY
