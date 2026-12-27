# A profile that names classes alone, no methods, in Android 9's format: what dex2oat makes an image of (--app-image-file) for a DEX file that is no app's
# (tools/android9-art-image.sh, MEGLER_FRAMEWORK_CLASSES). And a look at such images' heads: whether each has its place to itself.
#
#   python -I class-profile.py <classes> <out> <key>=<DEX file>...
#       <classes>: their names, one a line (java.lang.Object or Ljava/lang/Object;), # a comment; <key>: the DEX file's name in the profile, the
#       last part of its location (megler-framework.dex)
#   python -I class-profile.py --places <below> <image.art>...
#       the addresses of each image and of the code it belongs to; fails where two of them meet or one reaches <below> (hexadecimal)
import struct
import sys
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
else:
    profile(sys.argv[1], sys.argv[2], sys.argv[3:])
