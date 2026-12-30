#!/bin/bash
# What core/tests/guest/t_calls.c and t_texts.c are answered by Android's own C library on Linux, as t_calls.inc and t_texts.inc there have it: the
# programs built by the NDK, static (bionic's libc.a, for 64-bit and for 32-bit x86, which must agree), and run in WSL in an empty folder of
# their own. mg_tests holds this layer to them (test_guest_said).
#
#   tools/linux-calls.sh [calls|texts]...       (from Git Bash, after a change of either)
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
# (32-bit bionic takes no process number above 65535: a number space of its own.)
cat > "$OUT/run.sh" <<'RUN'
d=$(mktemp -d); cp "$1/t_$2-$3" "$d/t"; chmod +x "$d/t"; mkdir "$d/dir"; cd "$d"
unshare -U -p -f env -i ./t "$d/dir" > "$1/$2-$3.txt" 2> /dev/null; echo "exit $?"
cd /; rm -rf "$d"
RUN
for t in ${@:-calls texts}; do
  for a in x86_64 i686; do
    "$CC" --target=$a-linux-android28 -O2 -w -fno-builtin -static -DT_CALLS_PROGRAM -o "$(cygpath -w "$OUT/t_$t-$a")" "$(cygpath -w "$ROOT/core/tests/guest/t_$t.c")" -lm
    said=$(MSYS_NO_PATHCONV=1 wsl.exe -- bash "$(w "$OUT")/run.sh" "$(w "$OUT")" $t $a | tr -d '\000' | grep "^exit")
    [ "$said" = "exit 0" ] || { echo "linux-calls: t_$t for $a: $said" >&2; exit 1; }
  done
  "${MEGLER_PYTHON:-python}" - "$t" "$(cygpath -m "$OUT")" "$(cygpath -m "$ROOT/core/tests/guest/t_$t.inc")" <<'PY'
import sys
what, folder, inc = sys.argv[1:4]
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
    'ferror after it': ('1', 'the stream says of itself that a write failed, as Android 14\'s does'),
    'mprotect over a hole': ('0', HOLES), 'madvise over a hole': ('0', HOLES),
    'setname long': ('0', 'a thread\'s name is cut to what it holds, for the log'),
}
for n in ('open new under a file', 'open under a file', 'stat under a file', 'access under a file', 'mkdir under a file', 'rmdir under a file', 'unlink under a file',
          'rename under a file'):
    OURS[n] = ('-1 ENOENT', UNDER)
for n in ('realpath under a file', 'opendir under a file'):
    OURS[n] = ('none ENOENT', UNDER)
# What a phone's library says and the static program cannot: it has no ICU to ask of letters beyond ASCII's (bionic's wctype.cpp, wcwidth.cpp).
PHONES = {}
if what == 'texts':
    GNU = 'more is understood than BSD\'s library does: an empty pattern, a repetition repeated, \\b'
    DAY = 'the day of the week and of the year follow from the date, as in later Androids'
    OURS = {
        'printf 29': ('%#.0o of 0 -> 1 "0"', 'as C has it: the first digit is a 0'),
        'wcrtomb 7': ('1114112 -> -1  errno 84', 'past the last character there is, as in later Androids'),
        'strptime 1': ('a day and a time -> 19 104-1-29 12:34:56 wday 0 yday 59 dst 0 off 0 zone none', DAY),
        'strptime 2': ('HTTP\'s -> 29 104-1-29 12:34:56 wday 0 yday 59 dst 0 off 0 zone none', DAY),
        'strptime 3': ('of two digits -> 8 99-11-31 0:0:0 wday 5 yday 364 dst 0 off 0 zone none', DAY),
        'regex 13': ('a** of aa, 1 -> 0 0 0-2', GNU), 'regex 16': ('of a, 1 -> 0 0 0-0', GNU),
        'regex 17': ('\\x5cbword\\x5cb of a word, 1 -> 0 0 2-6', GNU),
    }
    for name, value in {
        'wide 20': '10100101 up 201 low 233 width 1', 'wide 21': '10101001 up 201 low 233 width 1', 'wide 22': '10101001 up 1046 low 1078 width 1',
        'wide 23': '10100101 up 1046 low 1078 width 1', 'wide 24': '10100001 up 20013 low 20013 width 2', 'wide 25': '10100001 up 12354 low 12354 width 2',
        'wide 26': '00000001 up 128512 low 128512 width 2', 'wide 27': '00000001 up 768 low 768 width 0', 'wide 28': '00000001 up 173 low 173 width 0',
        'wide 29': '00000001 up 8203 low 8203 width 0', 'wide 32': '00010001 up 8195 low 8195 width 1', 'wide 33': '10101001 up 65313 low 65345 width 2',
        'wide 35': '3'}.items():
        PHONES[name] = value
q = lambda s: '"' + s.replace('\\', '\\\\').replace('"', '\\"').replace('?', '\\?') + '"'
said = [open('%s/%s-%s.txt' % (folder, what, a), encoding='utf-8').read().split('\n') for a in ('x86_64', 'i686')]
out = ['/* Made by tools/linux-calls.sh: what t_%s.c is answered by Android\'s C library on Linux, line by line, and here where that is meant. */' % what]
used = set()
if len(said[0]) != len(said[1]):
    sys.exit('linux-calls: %d lines for x86_64, %d for i686' % (len(said[0]), len(said[1])))
for line, other in zip(*said):
    if not line:
        continue
    name, _, value = line.partition(':')
    value = value.strip()
    if name in PHONES:
        asked, arrow, _ = value.partition('-> ')
        value = asked + arrow + PHONES[name]
        used.add(name)
    elif line != other:
        sys.exit('linux-calls: 64-bit and 32-bit do not agree: %s; %s' % (line, other))
    ours = OURS.get(name)
    if ours:
        used.add(name)
        out.append('{ %s, %s, %s },   /* %s */' % (q(name), q(value), q(ours[0]), ours[1]))
    else:
        out.append('{ %s, %s, 0 },' % (q(name), q(value)))
for name in list(OURS) + list(PHONES):
    if name not in used:
        sys.exit('linux-calls: nothing says "%s" any more' % name)
open(inc, 'w', encoding='utf-8', newline='\n').write('\n'.join(out) + '\n')
print('%s: %d answers, %d of them otherwise here' % (what, len(out) - 1, len(OURS)))
PY
done
