#!/usr/bin/env python3
"""libcore-overlay-check.py <dexdump> <megler-libcore.dex> <Android 9's core-oj.jar> <core-libart.jar>

The classes of megler-libcore.dex (tools/build-libcore-overlay.sh) that stand in place of Android 9's: nothing of the old one may be gone -- a method, a field, its
access, the superclass, an interface -- nor a method of the compiler's own making, a lambda's or an accessor's. ART's boot image is written by the old class's own list of
methods, each looked up in the class that runs, and dex2oat stops at one that is not there (oat_writer.cc, "Unexpected failure to resolve a method"); so a lambda that
Android 9's compiler named and javac 8 and D8 name otherwise is written out in the class's .java.members (java/util/regex/Pattern). What is known and does no harm is in KNOWN.
Exit status 1 and a line for each when something is gone."""
import re
import subprocess
import sys

KNOWN = [
    r'java/time/Duration toSeconds \(\)Ljava/math/BigDecimal; ',      # private; Java 9's public toSeconds() has the name
    r'java/util/stream/Collectors lambda\$groupingBy(Concurrent)?\$\d+ ',   # javac 8's own numbering; not in the boot image
    r'sun/nio/ch/SharedFileLockTable ',                               # written anew (docs/JAVA.md, file locks)
    r'dalvik/system/DexFile\$OptimizationInfo ',                      # an accessor constructor's synthetic mark
]


def classes(dexdump, path):
    text = subprocess.run([dexdump, path], capture_output=True).stdout.decode('utf-8', 'replace')
    found, c, name, kind = {}, None, None, None
    for line in text.splitlines():
        m = re.match(r"\s+Class descriptor  : 'L([^;]+);'", line)
        if m:
            c = found[m.group(1)] = {'super': None, 'interfaces': [], 'members': {}}
            continue
        if c is None:
            continue
        m = re.match(r"\s+Superclass\s+: '([^']+)'", line)
        if m:
            c['super'] = m.group(1)
            continue
        m = re.match(r"\s+#\d+\s+: '(L[^']+;)'", line)
        if m:
            c['interfaces'].append(m.group(1))
            continue
        m = re.match(r"\s+name\s+: '([^']+)'", line)
        if m:
            name = m.group(1)
            continue
        m = re.match(r"\s+type\s+: '([^']+)'", line)
        if m:
            kind = m.group(1)
            continue
        m = re.match(r"\s+access\s+: 0x(\w+)", line)
        if m:
            c['members'][name + ' ' + kind] = int(m.group(1), 16)
    return found


def main():
    dexdump, overlay, *old_files = sys.argv[1:]
    old = {}
    for path in old_files:
        for k, v in classes(dexdump, path).items():
            old.setdefault(k, v)
    new = classes(dexdump, overlay)
    gone = []
    for k in sorted(new):
        if k not in old:
            continue
        a, b = old[k], new[k]
        if a['super'] != b['super'] or sorted(a['interfaces']) != sorted(b['interfaces']):
            gone.append(f"{k} extends {b['super']} and implements {' '.join(b['interfaces'])}, not {a['super']} and {' '.join(a['interfaces'])}")
        for m, access in a['members'].items():
            if m not in b['members']:
                gone.append(f'{k} {m} is gone')
            elif (b['members'][m] ^ access) & 0x6FDF:      # (but for "synchronized" and "synthetic")
                gone.append(f"{k} {m} has the access {b['members'][m]:#x}, not {access:#x}")
    wrong = [g for g in gone if not any(re.match(p, g) for p in KNOWN)]
    for g in wrong:
        print('libcore overlay:', g, file=sys.stderr)
    print(f"libcore overlay: {len(new)} classes, {sum(k in old for k in new)} in place of Android 9's, {len(gone) - len(wrong)} known differences, {len(wrong)} others")
    return 1 if wrong or not old or not new else 0


if __name__ == '__main__':
    sys.exit(main())
