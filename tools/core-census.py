r"""Which java.*, javax.*, sun.*, dalvik.* and libcore.* classes, methods and fields an app's code references that a boot
class path does not have: the census of what an app needs of libcore that Megler (or another Android) lacks.

    python -I tools/core-census.py --bcp <dex|jar|apk> ... --app <label>=<apk|dex|folder of classes*.dex> ... [--out FILE]

--bcp: the boot class path to resolve against, in its order (first definition wins), e.g. build/android9/root/framework's
megler-libcore.dex, art/megler-art-boot.jar, core-oj.dex, core-libart.dex, conscrypt.dex, okhttp.dex, bouncycastle.dex,
apache-xml.dex, megler-framework*.dex, android.test.base.dex, org.apache.http.legacy.dex -- or another Android's jars, to
tell what that Android has. A reference is resolved as the runtime links it: the class, its superclasses, then its
interfaces; a member of an app's class that the class does not have is looked for in the platform classes it extends.

For each class missing, or class missing members, the report lists the members, how many of the app's classes refer to
each, some of them by name, and for each referring method the SDK levels it and its callers compare
Build.VERSION.SDK_INT with ("SDK >= 33": the code runs on an Android that says 33 or more; D8's
$$ExternalSyntheticApiModelOutline classes are such calls made apart). Obfuscated classes are placed by the nearest
named classes that refer to them (their packages: the feature). The APKs are read as data only (run it with -I).
"""
import argparse
import collections
import io
import os
import struct
import sys
import zipfile

SCOPE = ('Ljava/', 'Ljavax/', 'Lsun/', 'Ldalvik/', 'Llibcore/')
SDK_INT = ('Landroid/os/Build$VERSION;', 'SDK_INT', 'I')
NO_INDEX = 0xFFFFFFFF

# Each opcode's size in 16-bit units and what its index names: 'string', 'type', 'field', 'method', 'site', 'mh', 'proto'.
UNITS = {'10x': 1, '12x': 1, '11n': 1, '11x': 1, '10t': 1, '20t': 2, '22x': 2, '21t': 2, '21s': 2, '21h': 2, '21c': 2,
         '23x': 2, '22b': 2, '22t': 2, '22s': 2, '22c': 2, '32x': 3, '30t': 3, '31t': 3, '31i': 3, '31c': 3, '35c': 3,
         '3rc': 3, '45cc': 4, '4rcc': 4, '51l': 5}
OPS = [None] * 256
for lo, hi, fmt, kind in [
        (0x00, 0x00, '10x', None), (0x01, 0x01, '12x', None), (0x02, 0x02, '22x', None), (0x03, 0x03, '32x', None),
        (0x04, 0x04, '12x', None), (0x05, 0x05, '22x', None), (0x06, 0x06, '32x', None), (0x07, 0x07, '12x', None),
        (0x08, 0x08, '22x', None), (0x09, 0x09, '32x', None), (0x0a, 0x0d, '11x', None), (0x0e, 0x0e, '10x', None),
        (0x0f, 0x11, '11x', None), (0x12, 0x12, '11n', None), (0x13, 0x13, '21s', None), (0x14, 0x14, '31i', None),
        (0x15, 0x15, '21h', None), (0x16, 0x16, '21s', None), (0x17, 0x17, '31i', None), (0x18, 0x18, '51l', None),
        (0x19, 0x19, '21h', None), (0x1a, 0x1a, '21c', 'string'), (0x1b, 0x1b, '31c', 'string'), (0x1c, 0x1c, '21c', 'type'),
        (0x1d, 0x1e, '11x', None), (0x1f, 0x1f, '21c', 'type'), (0x20, 0x20, '22c', 'type'), (0x21, 0x21, '12x', None),
        (0x22, 0x22, '21c', 'type'), (0x23, 0x23, '22c', 'type'), (0x24, 0x24, '35c', 'type'), (0x25, 0x25, '3rc', 'type'),
        (0x26, 0x26, '31t', None), (0x27, 0x27, '11x', None), (0x28, 0x28, '10t', None), (0x29, 0x29, '20t', None),
        (0x2a, 0x2a, '30t', None), (0x2b, 0x2c, '31t', None), (0x2d, 0x31, '23x', None), (0x32, 0x37, '22t', None),
        (0x38, 0x3d, '21t', None), (0x3e, 0x43, '10x', None), (0x44, 0x51, '23x', None), (0x52, 0x5f, '22c', 'field'),
        (0x60, 0x6d, '21c', 'field'), (0x6e, 0x72, '35c', 'method'), (0x73, 0x73, '10x', None), (0x74, 0x78, '3rc', 'method'),
        (0x79, 0x7a, '10x', None), (0x7b, 0x8f, '12x', None), (0x90, 0xaf, '23x', None), (0xb0, 0xcf, '12x', None),
        (0xd0, 0xd7, '22s', None), (0xd8, 0xe2, '22b', None), (0xe3, 0xf9, '10x', None), (0xfa, 0xfa, '45cc', 'method'),
        (0xfb, 0xfb, '4rcc', 'method'), (0xfc, 0xfc, '35c', 'site'), (0xfd, 0xfd, '3rc', 'site'), (0xfe, 0xfe, '21c', 'mh'),
        (0xff, 0xff, '21c', 'proto')]:
    for o in range(lo, hi + 1):
        OPS[o] = (UNITS[fmt], kind)


def uleb(b, off):
    result = shift = 0
    while True:
        x = b[off]
        off += 1
        result |= (x & 0x7F) << shift
        if x < 0x80:
            return result, off
        shift += 7


class ClassDef:
    __slots__ = ('name', 'super', 'interfaces', 'fields', 'methods')

    def __init__(self, name, sup, interfaces):
        self.name, self.super, self.interfaces = name, sup, interfaces
        self.fields, self.methods = set(), set()


class Dex:
    """A DEX file's tables, its classes and their members; code() walks a method's instructions."""

    def __init__(self, data):
        self.b = b = memoryview(data)
        (n_str, off_str, n_type, off_type, n_proto, off_proto, n_field, off_field, n_method, off_method, n_class,
         off_class) = struct.unpack_from('<12I', data, 0x38)
        self._str_offs = struct.unpack_from('<%dI' % n_str, data, off_str)
        self._strings = {}
        self.types = [self.string(i) for i in struct.unpack_from('<%dI' % n_type, data, off_type)]
        self.protos = []
        for i in range(n_proto):
            _shorty, ret, params = struct.unpack_from('<3I', data, off_proto + 12 * i)
            ps = ''
            if params:
                n = struct.unpack_from('<I', data, params)[0]
                ps = ''.join(self.types[t] for t in struct.unpack_from('<%dH' % n, data, params + 4))
            self.protos.append('(' + ps + ')' + self.types[ret])
        self.fields = [(self.types[c], self.string(nm), self.types[t])
                       for c, t, nm in (struct.unpack_from('<HHI', data, off_field + 8 * i) for i in range(n_field))]
        self.methods = [(self.types[c], self.string(nm), self.protos[p])
                        for c, p, nm in (struct.unpack_from('<HHI', data, off_method + 8 * i) for i in range(n_method))]
        self.classes = []
        for i in range(n_class):
            cidx, _fl, sidx, ioff, _src, _ann, cdoff, _sv = struct.unpack_from('<8I', data, off_class + 32 * i)
            itfs = []
            if ioff:
                n = struct.unpack_from('<I', data, ioff)[0]
                itfs = [self.types[t] for t in struct.unpack_from('<%dH' % n, data, ioff + 4)]
            cd = ClassDef(self.types[cidx], self.types[sidx] if sidx != NO_INDEX else None, itfs)
            codes = []
            if cdoff:
                off = cdoff
                counts = []
                for _ in range(4):
                    v, off = uleb(b, off)
                    counts.append(v)
                for k in range(2):
                    idx = 0
                    for _ in range(counts[k]):
                        d, off = uleb(b, off)
                        _, off = uleb(b, off)
                        idx += d
                        cd.fields.add(self.fields[idx][1:])
                for k in range(2, 4):
                    idx = 0
                    for _ in range(counts[k]):
                        d, off = uleb(b, off)
                        _, off = uleb(b, off)
                        co, off = uleb(b, off)
                        idx += d
                        cd.methods.add(self.methods[idx][1:])
                        if co:
                            codes.append((self.methods[idx], co))
            self.classes.append((cd, codes))

    def string(self, i):
        s = self._strings.get(i)
        if s is None:
            b, off = self.b, self._str_offs[i]
            _, off = uleb(b, off)
            end = off
            while b[end]:
                end += 1
            s = self._strings[i] = bytes(b[off:end]).decode('utf-8', 'replace')
        return s

    def code(self, off):
        """(references, the SDK levels compared with, or None where SDK_INT is not read)."""
        b = self.b
        n = struct.unpack_from('<I', b, off + 12)[0]
        ins = b[off + 16: off + 16 + n * 2].cast('H')
        refs, consts, sdk, pc = [], [], False, 0
        while pc < n:
            u = ins[pc]
            op = u & 0xFF
            if op == 0 and u:
                if u == 0x0100:
                    pc += 4 + ins[pc + 1] * 2
                elif u == 0x0200:
                    pc += 2 + ins[pc + 1] * 4
                elif u == 0x0300:
                    pc += 4 + ((ins[pc + 2] | (ins[pc + 3] << 16)) * ins[pc + 1] + 1) // 2
                else:
                    pc += 1
                continue
            units, kind = OPS[op]
            if op == 0x12:
                consts.append(((u >> 12) & 0xF) - (16 if u & 0x8000 else 0))
            elif op == 0x13:
                consts.append(ins[pc + 1] - (65536 if ins[pc + 1] & 0x8000 else 0))
            elif kind == 'method':
                refs.append(('m', self.methods[ins[pc + 1]]))
            elif kind == 'field':
                f = self.fields[ins[pc + 1]]
                sdk = sdk or f == SDK_INT
                refs.append(('f', f))
            elif kind == 'type':
                refs.append(('t', self.types[ins[pc + 1]]))
            pc += units
        return refs, (sorted({c for c in consts if 21 <= c <= 40}) if sdk else None)


def dex_files(path):
    if os.path.isdir(path):
        for n in sorted((n for n in os.listdir(path) if n.startswith('classes') and n.endswith('.dex')), key=lambda n: (len(n), n)):
            with open(os.path.join(path, n), 'rb') as f:
                yield f.read()
    elif path.endswith('.dex'):
        with open(path, 'rb') as f:
            yield f.read()
    else:
        with zipfile.ZipFile(path) as z:
            for n in sorted((n for n in z.namelist() if n.startswith('classes') and n.endswith('.dex') and '/' not in n),
                            key=lambda n: (len(n), n)):
                yield z.read(n)


def base(t):
    return t.lstrip('[')


def dotted(t):
    t = base(t)
    return t[1:-1].replace('/', '.') if t.startswith('L') else t


def method_name(m):
    return '%s.%s%s' % (dotted(m[0]), m[1], m[2])


def census(bcp, path, label, out):
    app, codes = {}, []
    for blob in dex_files(path):
        d = Dex(blob)
        for cd, cs in d.classes:
            if cd.name not in app:  # the first definition is the one the runtime takes
                app[cd.name] = cd
                codes.append((d, cd.name, cs))

    def cls(name):
        return bcp.get(name) or app.get(name)

    def resolve(kind, owner, name, sig):
        """None where found; else (the in-scope class it is missing from, 'class' or 'member')."""
        chain, c = [], owner
        while c:
            cd = cls(c)
            chain.append((c, cd))
            if cd is None:
                break
            c = cd.super
        todo, seen = [i for _, cd in chain if cd for i in cd.interfaces], set()
        while todo:
            i = todo.pop(0)
            if i not in seen:
                seen.add(i)
                cd = cls(i)
                chain.append((i, cd))
                if cd:
                    todo.extend(cd.interfaces)
        missing = None
        for c, cd in chain:
            if cd is None:
                missing = missing or c
            elif (name, sig) in (cd.methods if kind == 'm' else cd.fields):
                return None
        if missing:
            return missing, 'class'
        return next((c for c, _ in chain if c in bcp), owner), 'member'

    missing = collections.defaultdict(lambda: collections.defaultdict(set))  # class -> what -> referring methods
    graph = collections.defaultdict(set)  # app class -> app classes that refer to it
    callers = collections.defaultdict(set)  # app method -> app methods that call it
    levels = {}
    for d, name, cs in codes:
        cd = app[name]
        for t in [cd.super] + cd.interfaces:
            if t and t.startswith(SCOPE) and t not in bcp and t not in app:
                missing[t]['(class)'].add((name, '(declaration)', ''))
        for m, co in cs:
            refs, lv = d.code(co)
            levels[m] = lv
            for k, r in refs:
                if k == 't':
                    t = base(r)
                    if t in app:
                        graph[t].add(name)
                    elif t.startswith(SCOPE) and t not in bcp:
                        missing[t]['(class)'].add(m)
                    continue
                owner = r[0]
                if base(owner) in app:
                    graph[base(owner)].add(name)
                    if k == 'm':
                        callers[r].add(m)
                if owner.startswith('[') or (not owner.startswith(SCOPE) and owner not in app):
                    continue
                found = resolve(k, owner, r[1], r[2])
                if found is None or not found[0].startswith(SCOPE) or found[0] in app:
                    continue
                where, why = found
                what = '(class)' if why == 'class' else (r[1] + r[2] if k == 'm' else r[1] + ':' + r[2])
                if why != 'class' and owner != where:
                    what += '  (through %s)' % dotted(owner)
                missing[where][what].add(m)

    def named(c):
        return '/' in c and not c.startswith('Lj$/')

    feature_of = {}

    def features(c):
        if c not in feature_of:
            found, seen, layer = ({c} if named(c) else set()), {c}, [c]
            while not found and layer and len(seen) < 20000:
                layer = [y for x in layer for y in graph.get(x, ()) if y not in seen and not seen.add(y)]
                found = {y for y in layer if named(y)}
            feature_of[c] = {'.'.join(x[1:-1].split('/')[:-1][:7]) for x in found}
        return feature_of[c]

    def sdk(m):
        """The levels m and its callers (two steps up) compare SDK_INT with."""
        lv, todo, seen = set(), [(m, 0)], set()
        while todo:
            x, depth = todo.pop()
            if x in seen:
                continue
            seen.add(x)
            lv.update(levels.get(x) or ())
            if depth < 2:
                todo.extend((y, depth + 1) for y in callers.get(x, ()))
        return sorted(lv)

    out.write('\n## %s (%s): %d classes, %d missing\n' % (label, os.path.basename(path), len(app), len(missing)))
    for where in sorted(missing):
        items = missing[where]
        out.write('\n### %s%s\n' % (dotted(where), '  [the class is missing]' if '(class)' in items else ''))
        for what in sorted(items, key=lambda x: (x != '(class)', x)):
            who = items[what]
            classes = sorted({m[0] for m in who})
            feats = collections.Counter(p for c in classes for p in features(c))
            lv = sorted({v for m in who for v in sdk(m)})
            out.write('- %s: %d class(es)%s: %s%s\n' % (what, len(classes), ('; SDK %s' % lv) if lv else '',
                                                     ', '.join(dotted(c) for c in classes[:5]), ' ...' if len(classes) > 5 else ''))
            for m in sorted(who)[:3]:
                out.write('    from %s\n' % method_name(m))
            if feats:
                out.write('    features: %s\n' % ', '.join('%s (%d)' % pn for pn in feats.most_common(6)))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--bcp', nargs='+', required=True)
    ap.add_argument('--app', nargs='+', required=True, metavar='LABEL=PATH')
    ap.add_argument('--out')
    a = ap.parse_args()
    bcp = {}
    for p in a.bcp:
        for blob in dex_files(p):
            for cd, _ in Dex(blob).classes:
                bcp.setdefault(cd.name, cd)
    out = io.StringIO()
    out.write('# Census: %d classes on the boot class path (%s)\n' % (len(bcp), ', '.join(os.path.basename(p) for p in a.bcp)))
    for spec in a.app:
        label, path = spec.split('=', 1)
        census(bcp, path, label, out)
        print('%s: done' % label, file=sys.stderr)
    if a.out:
        with open(a.out, 'w', encoding='utf-8') as f:
            f.write(out.getvalue())
    else:
        sys.stdout.write(out.getvalue())


if __name__ == '__main__':
    main()
