# A profile that names classes alone, no methods, in Android 9's format: what dex2oat makes an image of (--app-image-file) for a DEX file that is no app's
# (tools/android9-art-image.sh, MEGLER_FRAMEWORK_CLASSES). And a look at such images' heads: whether each has its place to itself.
#
#   python -I class-profile.py <classes> <out> <key>=<DEX file>...
#       <classes>: their names, one a line (java.lang.Object or Ljava/lang/Object;), # a comment; <key>: the DEX file's name in the profile, the
#       last part of its location (megler-framework.dex)
#   python -I class-profile.py --apk <classes> <out> <APK>
#       of an APK that brings a profile (assets/dexopt/baseline.prof): its methods as they are there, and those classes in place of the ones it names.
#       <classes> may be logs of ART's with the flag art-verbose-class too ("Loaded class L...; from <file>"), apart by commas; of <log>@<part of a path>
#       those from such a file alone (another APK's obfuscated classes have the same names).
#       <out>: a file, or a folder: <apk_dex_id>.prof there, as the core looks for it (core/src/artvm/mg_artvm.c, brought_profile)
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


def of_apk(classes, out, apk):
    want = names(classes)
    z = zipfile.ZipFile(apk)
    b = z.read('assets/dexopt/baseline.prof')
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
    had = now = 0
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
        types = sorted(t for c, t in class_types(dex) if c in want)
        head += struct.pack('<HHIII', len(key), len(types), methods_size, checksum, methods) + key.encode()
        body += hot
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
        # (apk_dex_id: FNV-1a over the DEX files' names and CRC-32s, as the APK's directory has them.)
        h = 0xCBF29CE484222325
        for e in z.infolist():
            if re.fullmatch(r'classes[^/]*\.dex', e.filename):
                for c in e.filename.encode() + struct.pack('<I', e.CRC):
                    h = (h ^ c) * 0x100000001B3 & 0xFFFFFFFFFFFFFFFF
        out = os.path.join(out, '%016x.prof' % h)
    open(out, 'wb').write(b'pro\x00010\x00' + struct.pack('<BII', count, len(d), len(packed)) + packed)
    print('%s: %d classes named (%d by the APK), %d bytes' % (out, now, had, 17 + len(packed)))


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
    of_apk(*sys.argv[2:5])
else:
    profile(sys.argv[1], sys.argv[2], sys.argv[3:])
