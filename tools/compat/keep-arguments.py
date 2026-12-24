r"""The framework's generated classes keep what they are made with.

    python tools/compat/keep-arguments.py [--write] [name ...]

core/framework/gen-src holds signatures: a generated class keeps in a table (meglerProps) what its setters are given, and its
getters answer from it. Its constructors and its static makers forgot their arguments: new Annotation(key, value).getKey() was
null, ShortcutInfo.Builder(context, id) made a shortcut without its id, AccessibilityEvent.obtain(type) an event of type 0.

android.jar tells the names of a method's parameters (its LocalVariableTable), and a parameter's name is most often its
getter's: `key` is getKey's, `leftMils` getLeftMils'. This goes through every generated class that no file of
core/framework/src or core/framework-overlay stands in for, and puts such an argument under its getter's name, where the getter
gives the argument's own type (or a CharSequence where a String is given). A Builder's getters are those of the class that its
build() makes and fills. An argument that no getter of that name gives is left alone, and so is a class of a later Android than
android.jar's: those are for a hand.

An exception's constructor hands its message and its cause on to its superclass: a KeyPermanentlyInvalidatedException said null.

A class that android.jar says has an equals and a hashCode of its own gets both here too, over that table -- only when every
argument of every public constructor and maker is kept, so that nothing two objects differ in is left out.

Without --write it only says what it would do. A second run finds nothing more to do.

    MEGLER_ANDROID_SDK  an Android SDK with platforms/android-30 (the user's Documents folder)
"""
import os
import re
import struct
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
GEN = os.path.join(ROOT, 'core/framework/gen-src')
INSTEAD = [os.path.join(ROOT, 'core/framework/src'), os.path.join(ROOT, 'core/framework-overlay')]
SDK = os.environ.get('MEGLER_ANDROID_SDK') or os.path.join(os.path.expanduser('~'), 'Documents')
PRIMITIVE = {'int': 'I', 'long': 'J', 'boolean': 'Z', 'float': 'F', 'double': 'D', 'byte': 'B', 'char': 'C', 'short': 'S'}
BOXED = {'int': 'Integer', 'long': 'Long', 'boolean': 'Boolean', 'float': 'Float', 'double': 'Double', 'byte': 'Byte',
         'char': 'Character', 'short': 'Short'}


def class_methods(data):
    """name of a class file's class -> {(method, descriptor): (static, its parameters' names)}"""
    o = 8
    n = struct.unpack_from('>H', data, o)[0]
    o += 2
    cp = [None] * n
    i = 1
    while i < n:
        t = data[o]
        if t == 1:
            ln = struct.unpack_from('>H', data, o + 1)[0]
            cp[i] = data[o + 3:o + 3 + ln].decode('utf-8', 'replace')
            o += 3 + ln
        elif t in (3, 4, 9, 10, 11, 12, 17, 18):
            o += 5
        elif t in (5, 6):
            o += 9
            i += 1
        elif t in (7, 8, 16, 19, 20):
            cp[i] = struct.unpack_from('>H', data, o + 1)[0]
            o += 3
        elif t == 15:
            o += 4
        else:
            raise ValueError('constant %d' % t)
        i += 1
    _, this, _, interfaces = struct.unpack_from('>4H', data, o)
    o += 8 + 2 * interfaces
    out = {}

    def attributes(o):
        k = struct.unpack_from('>H', data, o)[0]
        o += 2
        found = []
        for _ in range(k):
            name, ln = struct.unpack_from('>HI', data, o)
            found.append((cp[name], o + 6, ln))
            o += 6 + ln
        return found, o

    for what in (0, 1):
        k = struct.unpack_from('>H', data, o)[0]
        o += 2
        for _ in range(k):
            access, name, desc = struct.unpack_from('>3H', data, o)
            found, o = attributes(o + 6)
            if what == 0:
                continue
            slots = {}
            for an, at, _ in found:
                if an != 'Code':
                    continue
                code = struct.unpack_from('>I', data, at + 4)[0]
                p = at + 8 + code
                p += 2 + 8 * struct.unpack_from('>H', data, p)[0]
                for bn, bt, _ in attributes(p)[0]:
                    if bn == 'LocalVariableTable':
                        for j in range(struct.unpack_from('>H', data, bt)[0]):
                            _, _, vn, _, slot = struct.unpack_from('>5H', data, bt + 2 + 10 * j)
                            slots.setdefault(slot, cp[vn])
            slot = 0 if access & 8 else 1
            names = []
            for t in re.findall(r'\[*(?:L[^;]+;|.)', cp[desc][1:cp[desc].index(')')]):
                names.append(slots.get(slot))
                slot += 2 if t in 'JD' else 1
            out[(cp[name], cp[desc])] = (bool(access & 8), names)
    return cp[cp[this]], out


def descriptor(java):
    """a type as gen-src writes it (a full name, no generics) as the JVM does"""
    dims = 0
    java = java.strip()
    while java.endswith('[]') or java.endswith('...'):
        java = java[:-2] if java.endswith('[]') else java[:-3]
        dims += 1
    if java in PRIMITIVE:
        return '[' * dims + PRIMITIVE[java]
    parts = java.split('.')
    first = next((i for i, x in enumerate(parts) if x[:1].isupper()), len(parts) - 1)
    return '[' * dims + 'L' + '/'.join(parts[:first + 1]) + ''.join('$' + x for x in parts[first + 1:]) + ';'


def parameters(text):
    out = []
    for p in text.split(','):
        p = p.strip()
        if p:
            t, name = p.rsplit(' ', 1)
            out.append((t.replace('final ', '').strip(), name))
    return out


def boxed(t, name):
    return '%s.valueOf(%s)' % (BOXED[t], name) if t in BOXED else name


PUTS = r'((?: (?:x\.)?meglerProps\.put\("\w+", [^;]*\);)*)'
# A name that says something else there: the height of a Keyboard's display, not of the keyboard.
NOT = {'android/inputmethodservice/Keyboard'}
CLASS = re.compile(r' *(?:(?:public|protected|private|static|final|abstract) )*(class|interface|enum) (\w+)')
GETTER = re.compile(r' *(?:(?:public|protected|final|synchronized) )*([\w.\[\]]+) (\w+)\(\) \{ return .*meglerProps\.get\("(\w+)"\)')


class Source:
    """a generated file: its lines, and each of its classes with the lines that are its own"""

    def __init__(self, path, package):
        self.path = path
        self.text = open(path, encoding='utf-8', newline='').read()
        self.lines = self.text.split('\n')
        self.classes = {}
        stack = []
        for i, line in enumerate(self.lines):
            if not line.strip():
                continue
            indent = len(line) - len(line.lstrip(' '))
            m = CLASS.match(line)
            while stack and stack[-1][0] >= indent and not line.lstrip().startswith('}'):
                stack.pop()
            if m and line.rstrip().endswith('{'):
                stack.append((indent, m.group(2)))
                name = package + '/' + '$'.join(x[1] for x in stack)
                self.classes[name] = {'simple': m.group(2), 'at': i, 'own': [], 'props': {}}
                continue
            if stack:
                self.classes[package + '/' + '$'.join(x[1] for x in stack)]['own'].append(i)
        for c in self.classes.values():
            for i in c['own']:
                m = GETTER.match(self.lines[i])
                if m:
                    c['props'][m.group(3)] = m.group(1)


def makes(superclass, types):
    """whether an exception's superclass has a constructor of those arguments that its subclasses may call"""
    if superclass.startswith('java.'):
        return True
    parts = descriptor(superclass)[1:-1].split('$')
    path = next((p for p in (os.path.join(d, parts[0] + '.java') for d in INSTEAD[::-1] + [GEN]) if os.path.exists(p)), None)
    if not path:
        return False
    said = r'(?:public|protected) %s\(%s\)' % (parts[-1].split('/')[-1], ', '.join('(?:java\\.lang\\.)?%s \\w+' % t for t in types))
    return re.search(said, open(path, encoding='utf-8').read()) is not None


def messages(source, c):
    """an exception's constructors that call super() with a message or a cause at hand: how many now hand them on"""
    m = re.search(r' extends ([\w.]*(?:Exception|Error|Throwable))\b', source.lines[c['at']])
    done = 0
    for i in c['own'] if m else ():
        line = source.lines[i]
        k = re.match(r' *(?:(?:public|protected) )?' + c['simple'] + r'\((.*)\) (?:throws [\w., ]+ )?\{ super\(\);', line)
        if not k:
            continue
        params = parameters(k.group(1))
        texts = [p for t, p in params if t == 'java.lang.String']
        causes = [p for t, p in params if t == 'java.lang.Throwable']
        if len(texts) > 1 or len(causes) > 1 or not texts + causes:
            continue
        if makes(m.group(1), ['String'] * len(texts) + ['Throwable'] * len(causes)):
            source.lines[i] = line.replace('super();', 'super(%s);' % ', '.join(texts + causes), 1)
            done += 1
    return done


def main():
    write = '--write' in sys.argv
    only = [a for a in sys.argv[1:] if not a.startswith('--')]
    jar = {}
    z = zipfile.ZipFile(os.path.join(SDK, 'platforms/android-30/android.jar'))
    for n in z.namelist():
        if n.endswith('.class') and n.startswith('android/'):
            name, methods = class_methods(z.read(n))
            jar[name] = methods
    files = kept = equals = told = 0
    left = []
    for folder, _, names in os.walk(GEN):
        for f in sorted(names):
            path = os.path.join(folder, f)
            rel = os.path.relpath(path, GEN).replace('\\', '/')
            if not f.endswith('.java') or any(os.path.exists(os.path.join(d, rel)) for d in INSTEAD):
                continue
            source = Source(path, os.path.dirname(rel))
            changed = False
            for name, c in source.classes.items():
                if not only or any(o in name for o in only):
                    k = messages(source, c)
                    told += k
                    changed = changed or k > 0
                if name not in jar or name in NOT or only and not any(o in name for o in only):
                    continue
                if not any('meglerProps = new' in source.lines[i] for i in c['own']):
                    continue
                props = dict(c['props'])
                for i in c['own']:                      # a builder: the getters of what it builds
                    m = re.search(r' build\(\) \{ ([\w.]+) x = new [\w.]+\(\); x\.meglerProps\.putAll\(meglerProps\); return x; \}', source.lines[i])
                    built = m and source.classes.get(descriptor(m.group(1))[1:-1])
                    if built:
                        props = dict(built['props'])
                whole = True                            # every argument of every way to make one is kept
                ways = 0
                for i in c['own']:
                    line = source.lines[i]
                    m = re.match(r'( *(?:(?:public|protected) )' + c['simple'] + r'\((.*)\) (?:throws [\w., ]+ )?\{)((?: super\([^;]*\);)?)' + PUTS + r' ?\}\s*$', line)
                    maker = None
                    if not m:
                        maker = re.match(r'( *public static ([\w.]+) (\w+)\((.*)\) (?:throws [\w., ]+ )?\{) (?:return new ' + c['simple'] + r'\(\);|'
                                         + c['simple'] + ' x = new ' + c['simple'] + r'\(\);' + PUTS + r' return x;) \}\s*$', line)
                        if not maker or descriptor(maker.group(2)) != 'L' + name + ';':
                            if re.match(r' *public ' + c['simple'] + r'\(', line) and '()' not in line:
                                whole = False
                            continue
                    params = parameters(m.group(2) if m else maker.group(4))
                    if not params:
                        continue
                    desc = '(' + ''.join(descriptor(t) for t, _ in params) + ')' + ('V' if m else 'L' + name + ';')
                    known = jar[name].get(('<init>' if m else maker.group(3), desc))
                    if not known:
                        if line.lstrip().startswith('public'):
                            whole = whole and params == [('android.os.Parcel', 'p0')]
                        continue
                    ways += 1
                    puts = []
                    new = 0
                    old = (m.group(4) if m else maker.group(5)) or ''
                    for (t, p), said in zip(params, known[1]):
                        key = said and said[:1].upper() + said[1:]
                        if key and key not in props and re.match(r'is[A-Z]', said):
                            key = said[2:]
                        gives = props.get(key)
                        if gives and (gives == t or gives == 'java.lang.CharSequence' and t == 'java.lang.String'):
                            puts.append('meglerProps.put("%s", %s);' % (key, boxed(t, p)))
                            new += puts[-1] not in old
                        elif t not in ('android.content.Context', 'android.os.Parcel'):
                            whole = False
                            left.append('%s: %s %s %s' % (name, maker.group(3) if maker else '<init>', t, said))
                    if not new:
                        continue
                    kept += new
                    if m:
                        source.lines[i] = '%s%s %s }' % (m.group(1), m.group(3), ' '.join(puts))
                    else:
                        source.lines[i] = '%s %s x = new %s(); %s return x; }' % (
                            maker.group(1), c['simple'], c['simple'], ' '.join('x.' + p for p in puts))
                    changed = True
                own = [source.lines[i] for i in c['own']]
                if (whole and ways and ('equals', '(Ljava/lang/Object;)Z') in jar[name] and ('hashCode', '()I') in jar[name]
                        and not any(' equals(java.lang.Object' in s or ' hashCode()' in s for s in own)):
                    at = next(i for i in c['own'] if 'meglerProps = new' in source.lines[i])
                    pad = ' ' * (len(source.lines[at]) - len(source.lines[at].lstrip(' ')))
                    source.lines[at] += ('\n%spublic boolean equals(java.lang.Object p0) { return p0 instanceof %s && meglerProps.equals(((%s) p0).meglerProps); }'
                                         '\n%spublic int hashCode() { return meglerProps.hashCode(); }') % (pad, c['simple'], c['simple'], pad)
                    equals += 1
                    changed = True
            if changed:
                files += 1
                print(rel)
                if write:
                    with open(path, 'w', encoding='utf-8', newline='') as out:
                        out.write('\n'.join(source.lines))
    print('%s%d arguments kept, %d messages handed on and %d classes with an equals of their own, in %d files'
          % ('' if write else 'would be: ', kept, told, equals, files))
    if only or '--left' in sys.argv:
        print('\n'.join(left))


main()
