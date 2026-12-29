#!/bin/bash
# What core/tests/guest/t_calls.c is answered by Android's own C library on Linux, as core/tests/guest/t_calls.inc has it: the program built by the
# NDK, static (bionic's libc.a, x86_64), and run in WSL in an empty folder of its own. mg_tests holds this layer to it (test_guest_calls).
#
#   tools/linux-calls.sh       (from Git Bash, after a change of t_calls.c)
#
# What is meant to be otherwise here is said below (OURS), and either answer passes: the hosts differ in some.
#   MEGLER_NDK      android-ndk-r21e
#   MEGLER_PYTHON   python
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${MEGLER_NDK:-${USERPROFILE:-}/Documents/android-ndk-r21e}"
CC="$NDK/toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe"
OUT="$ROOT/build/guest/linux-calls"
[ -f "$CC" ] || { echo "linux-calls: no NDK at $NDK (MEGLER_NDK)" >&2; exit 1; }
mkdir -p "$OUT"
w() { echo "/mnt/$(echo "${1:1:1}" | tr A-Z a-z)${1:2}"; }
"$CC" --target=x86_64-linux-android28 -O2 -w -static -DT_CALLS_PROGRAM -o "$(cygpath -w "$OUT/t_calls")" "$(cygpath -w "$ROOT/core/tests/guest/t_calls.c")"
cat > "$OUT/run.sh" <<'RUN'
d=$(mktemp -d); cp "$1/t_calls" "$d/t_calls"; chmod +x "$d/t_calls"; mkdir "$d/dir"
"$d/t_calls" "$d/dir" > "$1/said.txt" 2> /dev/null; echo "exit $?"
rm -rf "$d"
RUN
MSYS_NO_PATHCONV=1 wsl.exe -- bash "$(w "$OUT")/run.sh" "$(w "$OUT")" | tr -d '\000' | grep "^exit"
"${MEGLER_PYTHON:-python}" - "$(cygpath -m "$OUT/said.txt")" "$(cygpath -m "$ROOT/core/tests/guest/t_calls.inc")" <<'PY'
import sys
NO_LINKS = 'there are no symbolic links (a Windows user may not make one)'
UNDER = 'Windows says of a path below a file that it is not there'
MODES = 'a file\'s mode is 0660 and a folder\'s 0771, as an app\'s are; of chmod the owner\'s write bit is kept'
HOLES = 'an address nobody mapped among those that are is passed over'
OURS = {
    'stat file is': ('file 1 dir 0 mode 660 size 5 links 1', MODES),
    'stat dir is': ('file 0 dir 1 mode 771', MODES),
    'chmod 640 is': ('660', MODES),
    'link': ('-1 EPERM', 'a file has one name; an app\'s link() is refused on a phone too (SELinux, EACCES)'),
    'link is': ('links 1', 'as above'), 'link over': ('-1 EPERM', 'as above'), 'link missing': ('-1 EPERM', 'as above'),
    'symlink': ('-1 EPERM', NO_LINKS), 'symlink over': ('-1 EPERM', NO_LINKS), 'symlink missing dir': ('-1 EPERM', NO_LINKS),
    'readlink symlink': ('-1', NO_LINKS), 'lstat symlink is': ('(none)', NO_LINKS), 'open symlink': ('-1 ENOENT', NO_LINKS),
    'open symlink nofollow': ('-1 ENOENT', NO_LINKS), 'open symlink to itself': ('-1 ENOENT', NO_LINKS), 'open through symlink': ('-1 ENOENT', NO_LINKS),
    'rmdir symlink': ('-1 ENOENT', NO_LINKS), 'unlink symlink': ('-1 ENOENT', NO_LINKS),
    'fwrite to a reader': ('0 EBADF, ferror 1', 'the stream says of itself that a write failed'),
    'mprotect over a hole': ('0', HOLES), 'madvise over a hole': ('0', HOLES),
    'setname long': ('0', 'a thread\'s name is cut to what it holds, for the log'),
}
for n in ('open new under a file', 'open under a file', 'stat under a file', 'access under a file', 'mkdir under a file', 'rmdir under a file', 'unlink under a file',
          'rename under a file'):
    OURS[n] = ('-1 ENOENT', UNDER)
for n in ('realpath under a file', 'opendir under a file'):
    OURS[n] = ('none ENOENT', UNDER)
q = lambda s: '"' + s.replace('\\', '\\\\').replace('"', '\\"') + '"'
out = ['/* Made by tools/linux-calls.sh: what t_calls.c is answered by Android\'s C library on Linux, line by line, and here where that is meant. */']
used = set()
for line in open(sys.argv[1], encoding='utf-8').read().split('\n'):
    if not line:
        continue
    name, _, value = line.partition(':')
    value = value.strip()
    ours = OURS.get(name)
    if ours:
        used.add(name)
        out.append('{ %s, %s, %s },   /* %s */' % (q(name), q(value), q(ours[0]), ours[1]))
    else:
        out.append('{ %s, %s, 0 },' % (q(name), q(value)))
for name in OURS:
    if name not in used:
        sys.exit('linux-calls: nothing says "%s" any more' % name)
open(sys.argv[2], 'w', encoding='utf-8', newline='\n').write('\n'.join(out) + '\n')
print('%d answers, %d of them otherwise here' % (len(out) - 1, len(used)))
PY
