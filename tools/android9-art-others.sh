#!/bin/bash
# An app's compiled code after an update of Megler, under qemu-arm in WSL: the test app hello compiled ahead of time as it
# starts on ART (the flag art-aot-at-start), then started again, not compiled anew, where a DEX file ahead of it on its class
# path is another version -- android.test.base, one of its libraries, with another checksum; after an update of Megler it is
# the framework. Its code of before is not to be taken (patch-art.py, "othersrefused"): the runtime says so, and the app
# passes from its DEX files. ART alone took it, and Clover, opened after an update and before its new compile, ended at each
# start (report #395).
#
#   tools/android9-art-others.sh     (from Git Bash; after what tools/android9-art-app.sh needs)
#
#   MEGLER_WSL_BUILD    where tools/build-tests.sh built (~/megler-build)
set -uo pipefail
if [ -z "${WSL_DISTRO_NAME:-}" ]; then
  # (On Windows: this script again, in WSL, with the repository's path and the build folder.)
  ROOT="$(cd "$(dirname "$0")/.." && pwd)"
  w() { echo "/mnt/$(echo "${1:1:1}" | tr A-Z a-z)${1:2}"; }
  OUT="$ROOT/build/android9/art-others.log"
  MSYS_NO_PATHCONV=1 wsl.exe -- bash "$(w "$ROOT")/tools/android9-art-others.sh" "$(w "$ROOT")" "${MEGLER_WSL_BUILD:-~/megler-build}" > "$OUT" 2>&1
  first() { sed '/=== the second start/,$d' "$OUT"; }
  second() { sed -n '/=== the second start/,$p' "$OUT"; }
  bad=""
  first | grep -a "^its code: [1-9]" > /dev/null || bad="$bad; the first start compiled nothing"
  first | grep -aE "^[0-9]+ checks, 0 failed" > /dev/null || bad="$bad; the first start did not pass"
  second | grep -a "base.apk@classes.dex: compiled with another /system/megler-art/library-0.dex" > /dev/null || bad="$bad; the code of before was not refused"
  second | grep -aE "^[0-9]+ checks, 0 failed" > /dev/null || bad="$bad; the second start did not pass"
  [ -z "$bad" ] && { echo "android9-art-others: PASS ($OUT)"; exit 0; }
  echo "android9-art-others: FAIL${bad#;} ($OUT)"
  exit 1
fi
R="$1"
WB="$2"
# (wsl.exe's own shell may have made "~/..." the home's path already)
case "$WB" in "~"*) WB="$HOME${WB#\~}" ;; esac
cd "$WB" || exit 1
ROOT2="$WB/android-root-others"
DATA="$WB/java-data-others"
# (The tests' root by hard links, with files of its own where it is to differ.)
rm -rf "$ROOT2" "$DATA"
cp -al android-root "$ROOT2"
rm -f "$ROOT2/lib-art/"*.so
mkdir -p "$ROOT2/lib-art" "$ROOT2/framework/art" "$DATA/flags"
cp "$R/build/android9/lib-art/"*.so "$ROOT2/lib-art/"
[ -f "$ROOT2/framework/art/core-oj.jar" ] || cp "$R/build/android9/root-art/framework/"*.jar "$ROOT2/framework/art/"
touch "$DATA/flags/art" "$DATA/flags/art-aot-at-start"
run() { timeout 400 qemu-arm -cpu cortex-a7 -L /usr/arm-linux-gnueabihf "$WB/mg_tests" --java hello "$WB/hello.apk" "$DATA" "$ROOT2" - 2>&1 | tr -d '\000'; }
echo "=== the first start: compiled"
run
echo "its code: $(find "$DATA" -path '*dalvik-cache*' -name '*classes.dex' -size +0 | wc -l) file"
rm -f "$DATA/flags/art-aot-at-start"
python3 -I - "$ROOT2/framework/android.test.base.dex" <<'PY'
import os, sys, zlib
# (A byte of its SHA-1, which nothing checks, and its checksum made again: another version, its classes the same.)
path = sys.argv[1]
b = bytearray(open(path, 'rb').read())
b[12] ^= 0xff
b[8:12] = (zlib.adler32(bytes(b[12:])) & 0xffffffff).to_bytes(4, 'little')
os.remove(path)
open(path, 'wb').write(b)
PY
echo "=== the second start: a library of another version"
run
rm -rf "$ROOT2" "$DATA"
