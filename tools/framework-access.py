#!/usr/bin/env python3
"""The framework has nothing narrower than Android has it.

    framework-access.py <the SDK's android.jar> <the folder of the framework's compiled classes>

A member of Android's API that the framework has with less access (protected or the package's where Android's is public), as
the other kind (static or not), or with another value of a constant, is what an app compiled against Android fails at:
IllegalAccessError where it calls TextView.onSaveInstanceState on a view of its own, IncompatibleClassChangeError, a
constant compiled into it that the framework does not know. javac does not say so, and nothing here calls them. Members the
framework does not have at all are not told (tools/list-stubs.py and the runtime say what an app misses).

Prints what differs and ends with 1; prints nothing and ends with 0 when nothing does.
"""
import os
import struct
import sys
import zipfile

PUBLIC, PRIVATE, PROTECTED, STATIC, FINAL, SYNTHETIC = 1, 2, 4, 8, 16, 0x1000
SAID = ['private', "its package's", 'protected', 'public']


def rank(access):
    return 3 if access & PUBLIC else 2 if access & PROTECTED else 0 if access & PRIVATE else 1


def class_file(b):
    """(name, superclass, interfaces, access, fields, methods); a member is (name, descriptor): (access, constant or None)."""
    count, at, pool, i = struct.unpack_from('>H', b, 8)[0], 10, [None], 1
    while i < count:
        tag = b[at]
        at += 1
        if tag == 1:
            size = struct.unpack_from('>H', b, at)[0]
            pool.append(b[at + 2:at + 2 + size].decode('utf-8', 'replace'))
            at += 2 + size
        elif tag in (3, 4):
            pool.append((tag, struct.unpack_from('>i' if tag == 3 else '>f', b, at)[0]))
            at += 4
        elif tag in (5, 6):
            pool += [(tag, struct.unpack_from('>q' if tag == 5 else '>d', b, at)[0]), None]
            at += 8
            i += 1
        elif tag in (7, 8, 16):
            pool.append((tag, struct.unpack_from('>H', b, at)[0]))
            at += 2
        elif tag == 15:
            pool.append(None)
            at += 3
        else:
            pool.append(None)
            at += 4
        i += 1
    access, this, above, faces = struct.unpack_from('>HHHH', b, at)
    at += 8
    name = pool[pool[this][1]]
    interfaces = [pool[pool[struct.unpack_from('>H', b, at + 2 * k)[0]][1]] for k in range(faces)]
    at += 2 * faces
    members = []
    for _ in range(2):
        found = {}
        count = struct.unpack_from('>H', b, at)[0]
        at += 2
        for _ in range(count):
            flags, n, d, attributes = struct.unpack_from('>HHHH', b, at)
            at += 8
            value = None
            for _ in range(attributes):
                what, size = struct.unpack_from('>HI', b, at)
                at += 6
                if pool[what] == 'ConstantValue':
                    tag, v = pool[struct.unpack_from('>H', b, at)[0]]
                    value = pool[v] if tag == 8 else v
                at += size
            found[(pool[n], pool[d])] = (flags, value)
        members.append(found)
    attributes = struct.unpack_from('>H', b, at)[0]
    at += 2
    for _ in range(attributes):
        what, size = struct.unpack_from('>HI', b, at)
        at += 6
        if pool[what] == 'InnerClasses':
            # A nested class's own access is said here; the class file's own flags have no protected and no private.
            for k in range(struct.unpack_from('>H', b, at)[0]):
                inner, _, _, flags = struct.unpack_from('>HHHH', b, at + 2 + 8 * k)
                if pool[pool[inner][1]] == name:
                    access = flags
        at += size
    return name, pool[pool[above][1]] if above else None, interfaces, access, members[0], members[1]


def main():
    android, ours = {}, {}
    with zipfile.ZipFile(sys.argv[1]) as z:
        for n in z.namelist():
            if n.endswith('.class'):
                c = class_file(z.read(n))
                android[c[0]] = c
    for folder, _, files in os.walk(sys.argv[2]):
        for f in files:
            if f.endswith('.class'):
                with open(os.path.join(folder, f), 'rb') as h:
                    c = class_file(h.read())
                ours[c[0]] = c

    def look(name, kind, member):
        c = ours.get(name)
        if not c:
            return None
        if member in c[kind]:
            return (name,) + c[kind][member]
        for up in ([c[1]] if c[1] else []) + c[2]:
            found = look(up, kind, member)
            if found:
                return found
        return None

    said = []
    for name, theirs in sorted(android.items()):
        mine = ours.get(name)
        if not mine or not theirs[3] & (PUBLIC | PROTECTED):
            continue
        dotted = name.replace('/', '.')
        if rank(mine[3]) < rank(theirs[3]):
            said.append(f'{dotted} is {SAID[rank(mine[3])]}, and {SAID[rank(theirs[3])]} on Android')
        for kind in (4, 5):
            for member, (access, value) in theirs[kind].items():
                if not access & (PUBLIC | PROTECTED) or access & SYNTHETIC:
                    continue
                found = look(name, kind, member)
                if not found:
                    continue
                where, flags, have = found
                what = f'{dotted}.{member[0]}{member[1] if kind == 5 else ""}'
                if rank(flags) < rank(access):
                    said.append(f'{what} is {SAID[rank(flags)]} ({where.replace("/", ".")}), and {SAID[rank(access)]} on Android')
                if (flags ^ access) & STATIC:
                    said.append(f'{what} is {"" if flags & STATIC else "not "}static, and {"" if access & STATIC else "not "}static on Android')
                # (javac writes no value for a constant of 0 that its declaration does not give.)
                if kind == 4 and value is not None and access & FINAL and (have if have is not None else 0) != value and not (have is None and not value):
                    said.append(f'{what} is {have!r}, and {value!r} on Android')
    for line in said:
        print(line)
    return 1 if said else 0


if __name__ == '__main__':
    sys.exit(main())
