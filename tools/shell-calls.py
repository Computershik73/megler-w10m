#!/usr/bin/env python3
"""
shell-calls.py [root]: every function of the core's that the shell calls is given to it by MEGLER_API.

On a PC the core (megler-core.so) and the shell (Megler.exe) are two images, and the shell reaches only what the core gives by that mark
(core/include/megler.h; tools/desktop-stubs.py makes the jumps). On a phone all is one image, and a call to a function without it links
there and in every test, and in no PC package: the six functions of core/src/vpx/mg_vpx.h, which nobody saw until the packages of 0.1.0.1014
were made. This reads the sources, in a second, and links nothing.

Exit 1 with the calls that would not link.
"""
import os
import re
import sys

ROOT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
SHELL = os.path.join(ROOT, 'app', 'Megler')
CORE = [os.path.join(ROOT, 'core', 'include'), os.path.join(ROOT, 'core', 'src')]
NAME = r'(?:mg|megler)_[a-z0-9_]+'


def plain(text):
    """The text without its comments and the contents of its strings, line for line."""
    def out(m):
        s = m.group(0)
        return re.sub(r'[^\n]', ' ', s) if s.startswith('/') else '""'
    return re.sub(r'/\*.*?\*/|//[^\n]*|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'', out, text, flags=re.S)


def files(where, ends):
    for d, dirs, names in os.walk(where):
        # (host/win32: what loads the core's image, of the shell's own.)
        dirs[:] = [x for x in dirs if x not in ('third_party', 'win32')]
        for n in names:
            if n.endswith(ends):
                yield os.path.join(d, n)


def main():
    given, declared = set(), {}
    for where in CORE:
        for f in files(where, '.h'):
            text = plain(open(f, encoding='utf-8', errors='replace').read())
            text = re.sub(r'(?m)^[ \t]*#(?:[^\n]*\\\n)*[^\n]*', '', text)
            for part in re.split(r'[;{}]', text):
                m = re.match(r'(?:extern "" )?([\w *]*?)\b(' + NAME + r') ?\(', ' '.join(part.split()))
                if not m or not m.group(1).strip() or re.search(r'\b(?:typedef|static|return|inline)\b', m.group(1)):
                    continue
                if 'MEGLER_API' in m.group(1):
                    given.add(m.group(2))
                else:
                    declared.setdefault(m.group(2), os.path.relpath(f, ROOT))
    bad, seen = [], 0
    for f in files(SHELL, ('.cpp', '.h', '.c')):
        text = plain(open(f, encoding='utf-8', errors='replace').read())
        for m in re.finditer(r'(?<![\w.>:])(' + NAME + r')\s*\(', text):
            n = m.group(1)
            if n in given:
                seen += 1
            elif n in declared:
                bad.append('%s:%d: %s, declared in %s without MEGLER_API' % (os.path.relpath(f, ROOT), text.count('\n', 0, m.start()) + 1, n, declared[n]))
    for b in sorted(set(bad)):
        print(b)
    print('shell-calls: %d calls of the core by the shell, %d of them not given to it (%d functions are)' % (seen + len(bad), len(bad), len(given)))
    return 1 if bad or not seen else 0


sys.exit(main())
