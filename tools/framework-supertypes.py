#!/usr/bin/env python3
"""
What an object of Megler's framework is not, and Android's of the same class is: a superclass or an interface the class
has in the SDK and Megler's lacks. An app that casts to it ends with ClassCastException, one that calls through it with
IncompatibleClassChangeError, and ART refuses a whole class that gives an array of such objects as an array of the
interface (VerifyError): Android's own INotificationManager$Stub writes a StatusBarNotification[] as a Parcelable[], and
Megler's was no Parcelable, its members filled in and "implements" not (Settings' list of apps, 2026-12-23).

    framework-supertypes.py DEXDUMP ANDROID_JAR FRAMEWORK.dex...

Prints each class with what it lacks, of the types that Megler's framework or the boot class path has (one that neither has,
no app here can name); exits 1 if there are any. EXCEPT: a class meant to differ, with the types it may lack.
"""
import re, struct, subprocess, sys, zipfile

EXCEPT = {}

dexdump, sdkjar = sys.argv[1], sys.argv[2]
dexes = sys.argv[3:]


def of_dexes(paths):
    """class -> its superclass and interfaces, as the DEX files have them (the first that defines a class counts)"""
    found = {}
    for path in paths:
        text = subprocess.run([dexdump, path], capture_output=True, text=True, errors='replace').stdout
        cls = None
        mine = False
        section = None
        for line in text.splitlines():
            m = re.match(r"\s*Class descriptor\s*:\s*'L(.*);'", line)
            if m:
                cls = m.group(1)
                mine = cls not in found
                if mine:
                    found[cls] = []
                section = None
                continue
            if not mine:
                continue
            m = re.match(r"\s*Superclass\s*:\s*'L(.*);'", line)
            if m and section is None:
                found[cls].append(m.group(1))
                continue
            if re.match(r"\s*Interfaces\s+-", line):
                section = 'i'
                continue
            if re.match(r"\s*(Static fields|Instance fields|Direct methods|Virtual methods)\s+-", line):
                section = 'x'
                continue
            m = re.match(r"\s*#\d+\s*:\s*'L(.*);'", line)
            if m and section == 'i':
                found[cls].append(m.group(1))
    return found


def of_class_file(data):
    def u2(o): return struct.unpack('>H', data[o:o + 2])[0]
    n = u2(8)
    pool = [None] * n
    o, i = 10, 1
    while i < n:
        t = data[o]
        if t == 1:
            size = u2(o + 1)
            pool[i] = data[o + 3:o + 3 + size].decode('utf-8', 'replace')
            o += 3 + size
        elif t in (3, 4, 9, 10, 11, 12, 17, 18):
            o += 5
        elif t in (5, 6):
            o += 9
            i += 1
        elif t in (7, 8, 16, 19, 20):
            pool[i] = u2(o + 1)
            o += 3
        elif t == 15:
            o += 4
        else:
            raise ValueError('constant pool tag %d' % t)
        i += 1
    def name(o): return pool[pool[u2(o)]] if u2(o) else None
    this, parent = name(o + 2), name(o + 4)
    kinds = [parent] if parent else []
    kinds += [name(o + 8 + 2 * k) for k in range(u2(o + 6))]
    return this, kinds


def closure(cls, table, other):
    """every supertype of `cls` by `table`, and by `other` for the classes `table` has not"""
    seen, todo = set(), [cls]
    while todo:
        one = todo.pop()
        for up in table[one] if one in table else other.get(one, []):
            if up not in seen:
                seen.add(up)
                todo.append(up)
    return seen


sdk = {}
with zipfile.ZipFile(sdkjar) as z:
    for entry in z.namelist():
        if entry.endswith('.class'):
            cls, kinds = of_class_file(z.read(entry))
            sdk[cls] = kinds
megler = of_dexes(dexes)
bad = 0
for cls in sorted(megler):
    if cls not in sdk:
        continue
    want = closure(cls, sdk, {})
    have = closure(cls, megler, sdk)
    lacks = sorted(t for t in want - have if (t in megler or t.startswith(('java/', 'javax/', 'org/'))) and t != 'java/lang/Object')
    lacks = [t for t in lacks if t not in EXCEPT.get(cls, ())]
    if lacks:
        bad += 1
        print('%s: %s' % (cls.replace('/', '.'), ', '.join(t.replace('/', '.') for t in lacks)))
print('%d of %d classes of the SDK\'s in Megler\'s framework lack a supertype' % (bad, sum(c in sdk for c in megler)))
sys.exit(1 if bad else 0)
