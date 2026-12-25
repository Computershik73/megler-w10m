"""The framework's methods that are signatures alone, by their numbers in its DEX files: what ART takes to say the first call of each.

    python -I tools/framework-stub-bits.py <megler-stubs.txt> <out> <dex>...

tools/list-stubs.py lists the methods a generator wrote. One of those may have been written since on the generated line; so a
method is one here when it is listed and its body does nothing: it returns, or gives 0, false or null, and that is all.

The file: "MSTB", how many DEX files, and for each its header's checksum, how many methods it numbers, and a bit for each of
those, the lowest first, to a whole word (all numbers 32 bits, little-endian). ART finds the DEX file by that checksum
(tools/android9-art/patch-art.py, stubsaid) and clears a method's bit as it says its call.
"""
import struct
import sys


def uleb(b, o):
    v = s = 0
    while True:
        c = b[o]
        o += 1
        v |= (c & 0x7f) << s
        if c < 0x80:
            return v, o
        s += 7


def does_nothing(b, code):
    """A body of `return-void`, or of one constant 0 and its return."""
    n = struct.unpack_from('<I', b, code + 12)[0]
    if n > 3:
        return False
    ins = struct.unpack_from('<%dH' % n, b, code + 16)
    op = ins[0] & 0xff
    if n == 1:
        return op == 0x0e
    back = ins[-1] & 0xff
    if back not in (0x0f, 0x10, 0x11):
        return False
    # const/4 vA, #+0; const/16 and const/high16, const-wide/16 and const-wide/high16 vAA, #+0
    return (n == 2 and op == 0x12 and ins[0] >> 12 == 0) or (n == 3 and op in (0x13, 0x15, 0x16, 0x19) and ins[1] == 0)


def bits(b, stubs):
    n_str, o_str, n_typ, o_typ, n_pro, o_pro, _, _, n_met, o_met, n_cls, o_cls = struct.unpack_from('<12I', b, 0x38)
    strings, protos = {}, {}

    def string(i):
        if i not in strings:
            o = struct.unpack_from('<I', b, o_str + 4 * i)[0]
            _, o = uleb(b, o)
            strings[i] = b[o:b.index(b'\0', o)].decode('utf-8', 'replace')
        return strings[i]

    def type_(i):
        return string(struct.unpack_from('<I', b, o_typ + 4 * i)[0])

    def proto(i):
        if i not in protos:
            _, ret, params = struct.unpack_from('<3I', b, o_pro + 12 * i)
            count = struct.unpack_from('<I', b, params)[0] if params else 0
            protos[i] = '(%s)%s' % (''.join(type_(t) for t in struct.unpack_from('<%dH' % count, b, params + 4)) if count else '', type_(ret))
        return protos[i]

    out = bytearray((n_met + 31) // 32 * 4)
    marked = 0
    for c in range(n_cls):
        data = struct.unpack_from('<8I', b, o_cls + 32 * c)[6]
        if not data:
            continue
        o = data
        sf, o = uleb(b, o)
        inf, o = uleb(b, o)
        dm, o = uleb(b, o)
        vm, o = uleb(b, o)
        for _ in range(sf + inf):
            _, o = uleb(b, o)
            _, o = uleb(b, o)
        for count in (dm, vm):
            at = 0
            for _ in range(count):
                step, o = uleb(b, o)
                at += step
                _, o = uleb(b, o)
                code, o = uleb(b, o)
                if not code or not does_nothing(b, code):
                    continue
                cls, pro, name = struct.unpack_from('<HHI', b, o_met + 8 * at)
                if '%s %s %s' % (type_(cls)[1:-1], string(name), proto(pro)) in stubs:
                    out[at >> 3] |= 1 << (at & 7)
                    marked += 1
    return struct.pack('<II', struct.unpack_from('<I', b, 8)[0], n_met) + bytes(out), marked


def main():
    with open(sys.argv[1], encoding='utf-8') as f:
        stubs = set(line.strip() for line in f)
    parts, all_marked = [], 0
    for path in sys.argv[3:]:
        with open(path, 'rb') as f:
            part, marked = bits(f.read(), stubs)
        parts.append(part)
        all_marked += marked
    with open(sys.argv[2], 'wb') as f:
        f.write(b'MSTB' + struct.pack('<I', len(parts)) + b''.join(parts))
    print('%d of the %d generated methods do nothing (%s)' % (all_marked, len(stubs), sys.argv[2]))
    if not all_marked:
        sys.exit('none: the list and the DEX files do not belong together')


if __name__ == '__main__':
    main()
