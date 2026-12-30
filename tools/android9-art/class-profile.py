# A profile that names classes alone, no methods, in Android 9's format: what dex2oat makes an image of (--app-image-file) for a DEX file that is no app's
# (tools/android9-art-image.sh, MEGLER_FRAMEWORK_CLASSES). And a look at such images' heads: whether each has its place to itself.
#
#   python -I class-profile.py <classes> <out> <key>=<DEX file>...
#       <classes>: their names, one a line (java.lang.Object or Ljava/lang/Object;), # a comment; <key>: the DEX file's name in the profile, the
#       last part of its location (megler-framework.dex)
#   python -I class-profile.py --apk <classes> <out> <APK> [<profile>]
#       of an APK that brings a profile (assets/dexopt/baseline.prof): its methods as they are there, and those classes in place of the ones it names.
#       <classes> may be logs of ART's with the flag art-verbose-class too ("Loaded class L...; from <file>"), apart by commas; of <log>@<part of a path>
#       those from such a file alone (another APK's obfuscated classes have the same names). And they may be profiles ART noted (*.prof; the flag art-note-gms,
#       core/src/artvm/mg_artvm.c): of those the classes, and, beside the APK's, the methods that two of them have run, or the one there is.
#       Of notes that name only what was called (*.ran) one is enough. <profile>: one made so before, in place of the APK's own.
#       <out>: a file, or a folder: <apk_dex_id>.prof there, as the core looks for it (core/src/artvm/mg_artvm.c, brought_profile)
#   python -I class-profile.py --ran <notes> <out> <APK, jar or DEX file>...
#       what ran of an APK's code in apps' processes, of the notes of several (*.ran, apart by commas; the flag art-note-gms): each method and class that one of them has. <out>
#       as above, <apk_dex_id>.ran there. By this one dex2oat lays the code and takes the classes of the image (patch-art.py, ranfirst); by the other it says what is compiled.
#       Of the framework's files (the flag art-note-framework) the methods alone: which of its classes an image has is said by a list of its own (framework-classes.txt).
#   python -I class-profile.py --places <below> <image.art>...
#       the addresses of each image and of the code it belongs to; fails where two of them meet or one reaches <below> (hexadecimal)
import os
import re
import struct
import sys
import zipfile
import zlib


def uleb(b, p):
    r = s = 0
    while True:
        c = b[p]
        p += 1
        r |= (c & 0x7F) << s
        s += 7
        if not c & 0x80:
            return r, p


def class_types(b):
    """(descriptor, type index) of each class the DEX file defines."""
    ssz, soff, tsz, toff, psz, poff, fsz, foff, msz, moff, csz, coff = struct.unpack_from('<12I', b, 56)
    for i in range(csz):
        t = struct.unpack_from('<I', b, coff + 32 * i)[0]
        o = struct.unpack_from('<I', b, soff + 4 * struct.unpack_from('<I', b, toff + 4 * t)[0])[0]
        _, p = uleb(b, o)
        yield b[p:b.index(b'\0', p)].decode('utf-8', 'replace'), t


def profile(classes, out, files):
    want = set()
    for line in open(classes, encoding='utf-8'):
        line = line.strip()
        if line and not line.startswith('#'):
            want.add(line if line.endswith(';') else 'L' + line.replace('.', '/') + ';')
    heads = body = b''
    for f in files:
        key, _, path = f.partition('=')
        b = open(path, 'rb').read()
        checksum, methods = struct.unpack_from('<I', b, 8)[0], struct.unpack_from('<I', b, 88)[0]
        ids = sorted(t for d, t in class_types(b) if d in want)
        print('  %s: %d classes named' % (key, len(ids)))
        # (ProfileCompilationInfo::Save: the DEX files' heads, then of each its methods -- none here --, its classes as differences, two bits a method.)
        heads += struct.pack('<HHIII', len(key), len(ids), 0, checksum, methods) + key.encode()
        last = 0
        for t in ids:
            body += struct.pack('<H', t - last)
            last = t
        body += bytes((2 * methods + 7) // 8)
    d = heads + body
    z = zlib.compress(d, 9)
    open(out, 'wb').write(b'pro\x00010\x00' + struct.pack('<BII', len(files), len(d), len(z)) + z)


def names(paths):
    want = set()
    for path in paths.split(','):
        path, _, whose = path.partition('@')
        if path.endswith(('.prof', '.ran')):
            continue
        for line in open(path, encoding='utf-8', errors='replace'):
            loaded = re.search(r'Loaded class (L\S+;) from (.*)', line)
            line = line.strip()
            if loaded:
                if whose in loaded.group(2):
                    want.add(loaded.group(1))
            elif re.fullmatch(r'L\S+;', line):
                want.add(line)
            elif re.fullmatch(r'[\w.$]+', line):
                want.add('L' + line.replace('.', '/') + ';')
    return want


def noted(paths):
    """{a DEX file's checksum: ({method: how many of the profiles have it hot}, {type indices of classes})} of the profiles among them, and how many those are."""
    had, n = {}, 0
    for path in paths.split(','):
        if not path.endswith(('.prof', '.ran')):
            continue
        b = open(path, 'rb').read()
        if len(b) < 17:
            print('%s: empty, its app ended before it was noted' % path)
            continue
        n += 1
        count, size, packed = struct.unpack_from('<BII', b, 8)
        d = zlib.decompress(b[17:17 + packed])
        heads, p = [], 0
        for _ in range(count):
            key, ids, methods_size, checksum, methods = struct.unpack_from('<HHIII', d, p)
            heads.append((ids, methods_size, checksum, methods))
            p += 16 + key
        for ids, methods_size, checksum, methods in heads:
            hot, types = had.setdefault(checksum, ({}, set()))
            for m, _ in methods_of(d[p:p + methods_size]):
                hot[m] = hot.get(m, 0) + 1
            p += methods_size
            t = 0
            for i in struct.unpack_from('<%dH' % ids, d, p):
                t = t + i & 0xFFFF
                types.add(t)
            p += 2 * ids + (2 * methods + 7) // 8
    return had, n


def methods_of(b):
    """(method, its inline caches as they are written) of a DEX file's hot methods in a profile."""
    p = m = 0
    while p < len(b):
        step, caches = struct.unpack_from('<HH', b, p)
        m = m + step & 0xFFFF
        start = p = p + 4
        for _ in range(caches):
            kinds = b[p + 2]
            p += 3
            if kinds not in (6, 7):         # (kIsMissingTypesEncoding, kIsMegamorphicEncoding: nothing more)
                for _ in range(kinds):
                    p += 2 + 2 * b[p + 1]
        yield m, (caches, b[start:p])


def dex_id(z):
    """apk_dex_id: FNV-1a over the DEX files' names and CRC-32s, as the APK's directory has them."""
    h = 0xCBF29CE484222325
    for e in z.infolist():
        if re.fullmatch(r'classes[^/]*\.dex', e.filename):
            for c in e.filename.encode() + struct.pack('<I', e.CRC):
                h = (h ^ c) * 0x100000001B3 & 0xFFFFFFFFFFFFFFFF
    return h


def dex_files(path):
    """(name in a profile, checksum, the file) of each DEX file of an APK or a jar, or the one it is."""
    name = os.path.basename(path)
    if open(path, 'rb').read(4) == b'dex\n':
        b = open(path, 'rb').read()
        yield name, struct.unpack_from('<I', b, 8)[0], b
        return
    z = zipfile.ZipFile(path)
    for e in z.infolist():
        if re.fullmatch(r'classes[^/]*\.dex', e.filename):
            yield name + ('' if e.filename == 'classes.dex' else '!' + e.filename), e.CRC, z.read(e)


def of_ran(notes, out, *paths):
    ran, count = noted(notes)
    heads = body = b''
    files = methods_now = types_now = 0
    for key, checksum, dex in (d for path in paths for d in dex_files(path)):
        if checksum not in ran:
            continue
        hot, types = ran[checksum]
        if len(paths) > 1:
            types = ()
        methods = struct.unpack_from('<I', dex, 88)[0]
        key = key.encode()
        packed, last, bits = b'', 0, bytearray((2 * methods + 7) // 8)
        for m in sorted(hot):
            packed += struct.pack('<HH', m - last, 0)
            last = m
            bits[m >> 3] |= 1 << (m & 7)    # (kFlagStartup's half of them)
        heads += struct.pack('<HHIII', len(key), len(types), len(packed), checksum, methods) + key
        last = 0
        for t in sorted(types):
            packed += struct.pack('<H', t - last)
            last = t
        body += packed + bytes(bits)
        files += 1
        methods_now += len(hot)
        types_now += len(types)
    if not files:
        sys.exit('nothing of %s is in %s' % (', '.join(paths), notes))
    if os.path.isdir(out):
        out = os.path.join(out, '%016x.ran' % dex_id(zipfile.ZipFile(paths[0])))
    d = heads + body
    packed = zlib.compress(d, 9)
    open(out, 'wb').write(b'pro\x00010\x00' + struct.pack('<BII', files, len(d), len(packed)) + packed)
    print('%s: of %d notes, %d classes, %d methods, %d bytes' % (out, count, types_now, methods_now, 17 + len(packed)))


def of_apk(classes, out, apk, before=None):
    want = names(classes)
    ran, profiles = noted(classes)
    enough = 1 if '.prof' not in classes else min(2, profiles)
    z = zipfile.ZipFile(apk)
    b = open(before, 'rb').read() if before else z.read('assets/dexopt/baseline.prof')
    if b[:8] != b'pro\x00010\x00':
        sys.exit("%s: its profile is not in Android 9's format" % apk)
    count, size, packed = struct.unpack_from('<BII', b, 8)
    d = zlib.decompress(b[17:17 + packed])
    heads, p = [], 0
    for _ in range(count):
        key, ids, methods_size, checksum, methods = struct.unpack_from('<HHIII', d, p)
        heads.append((d[p + 16:p + 16 + key].decode(), ids, methods_size, checksum, methods))
        p += 16 + key
    head = body = b''
    had = now = methods_had = methods_now = 0
    for key, ids, methods_size, checksum, methods in heads:
        # (Of each its methods, its classes as differences, two bits a method.)
        hot = d[p:p + methods_size]
        p += methods_size + 2 * ids
        bits = d[p:p + (2 * methods + 7) // 8]
        p += len(bits)
        name = re.split('[!:]', key)[-1]
        name = name if name.endswith('.dex') else 'classes.dex'
        dex = z.read(name)
        if z.getinfo(name).CRC != checksum:
            sys.exit('%s: the profile is of another %s' % (apk, key))
        more, types_ran = ran.get(checksum, ({}, set()))
        types = sorted({t for c, t in class_types(dex) if c in want or t in types_ran})
        # (Its methods, and those that ran: with no inline caches, which name DEX files by their places in their own profile.)
        hot = dict(methods_of(hot))
        methods_had += len(hot)
        ran_too = {m for m, times in more.items() if times >= enough and m not in hot}
        hot.update((m, (0, b'')) for m in ran_too)
        methods_now += len(hot)
        packed_hot, last = b'', 0
        for m in sorted(hot):
            packed_hot += struct.pack('<HH', m - last, hot[m][0]) + hot[m][1]
            last = m
        bits = bytearray(bits)
        for m in ran_too:
            bits[m >> 3] |= 1 << (m & 7)    # (kFlagStartup's half of them)
        bits = bytes(bits)
        head += struct.pack('<HHIII', len(key), len(types), len(packed_hot), checksum, methods) + key.encode()
        body += packed_hot
        last = 0
        for t in types:
            body += struct.pack('<H', t - last)
            last = t
        body += bits
        had += ids
        now += len(types)
    if p != len(d):
        sys.exit('%s: a profile of another form' % apk)
    d = head + body
    packed = zlib.compress(d, 9)
    if os.path.isdir(out):
        out = os.path.join(out, '%016x.prof' % dex_id(z))
    open(out, 'wb').write(b'pro\x00010\x00' + struct.pack('<BII', count, len(d), len(packed)) + packed)
    print('%s: %d classes named (%d by the APK), %d methods (%d), %d bytes' % (out, now, had, methods_now, methods_had, 17 + len(packed)))


def places(below, images):
    had = []
    for path in images:
        b = open(path, 'rb').read(44)
        if b[:4] != b'art\n':
            sys.exit('%s is no image' % path)
        begin, size, _, oat, _, _, oat_end = struct.unpack_from('<7I', b, 8)
        print('  %s: %d KB at %x, its code at %x to %x' % (path.replace('\\', '/').split('/')[-1], size >> 10, begin, oat, oat_end))
        for lo, hi in ((begin, begin + size), (oat, oat_end)):
            if hi > below or any(lo < h and l < hi for l, h in had):
                sys.exit('%s: %x to %x is not its own' % (path, lo, hi))
            had.append((lo, hi))


if sys.argv[1] == '--places':
    places(int(sys.argv[2], 16), sys.argv[3:])
elif sys.argv[1] == '--apk':
    of_apk(*sys.argv[2:6])
elif sys.argv[1] == '--ran':
    of_ran(*sys.argv[2:])
else:
    profile(sys.argv[1], sys.argv[2], sys.argv[3:])
