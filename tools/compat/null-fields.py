r"""Values for the platform's public static fields that the framework only declares, out of Android's own sources.

    python tools/compat/null-fields.py <folder of AOSP sources> [--check] [--only <regex of package.Class.FIELD>]

The classes of core/framework/gen-src, and the members fillmembers.py added to the others, were generated from the
platform's signatures: a constant of the compiler's has its value there, and any other static field -- an address
(Contacts.People.CONTENT_URI), a String made of others, an array, a set -- was declared and left null. An app that
reads one read null: an IntentFilter of UiModeManager.ACTION_ENTER_CAR_MODE, a query of Telephony.MmsSms' addresses, a
MIFARE card's default key, Build.VERSION.RELEASE_OR_CODENAME.

For each such field of a live source (gen-src, src, or the overlay where it has the file) this finds the same class in the
AOSP sources, takes the field's initializer, writes the names it uses out in full, and puts it in, the fields of a class in
the order of the original, which one of them may be made of another. What the sources have no value for, or one that is a
class or a lambda of its own, stays as it was; --check says what would be done.
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
TREES = ('core/framework/gen-src', 'core/framework/src', 'core/framework-overlay')
PLAIN = ('int', 'long', 'boolean', 'float', 'double', 'byte', 'short', 'char')


def blank(s):
    """The text with its comments and the insides of its strings blanked, at the same places."""
    out = list(s)
    i, n = 0, len(s)
    while i < n:
        if s.startswith('//', i):
            j = s.find('\n', i)
            j = n if j < 0 else j
        elif s.startswith('/*', i):
            j = s.find('*/', i + 2)
            j = n if j < 0 else j + 2
        elif s[i] in '"\'':
            j = i + 1
            while j < n and s[j] != s[i] and s[j] != '\n':
                j += 2 if s[j] == '\\' else 1
            for k in range(i + 1, min(j, n)):
                out[k] = '_'
            i = j + 1
            continue
        else:
            i += 1
            continue
        for k in range(i, j):
            if out[k] != '\n':
                out[k] = ' '
        i = j
    return ''.join(out)


def classes(b):
    """Every class of a blanked text: its path ('Contacts.People'), where its body begins and ends."""
    found, stack, depth = [], [], 0
    heads = {m.end() - 1: m.group(1) for m in re.finditer(r'\b(?:class|interface|enum)\s+(\w+)[^;{]*\{', b)}
    for i, c in enumerate(b):
        if c == '{':
            if i in heads:
                stack.append((heads[i], depth, i + 1))
            depth += 1
        elif c == '}':
            depth -= 1
            if stack and stack[-1][1] == depth:
                name, _, start = stack.pop()
                found.append(('.'.join([x[0] for x in stack] + [name]), start, i))
    return found


def within(cs, at):
    """The innermost class a place is in."""
    best = None
    for name, a, b in cs:
        if a <= at < b and (best is None or a > best[1]):
            best = (name, a, b)
    return best


def live():
    files = {}
    for tree in TREES:
        base = os.path.join(ROOT, *tree.split('/'))
        for d, _, fs in os.walk(base):
            for f in fs:
                if f.endswith('.java'):
                    p = os.path.join(d, f)
                    files[os.path.relpath(p, base).replace('\\', '/')] = p
    return files


def sources(folder):
    """The AOSP files by package/Class.java, by what they say themselves."""
    files = {}
    for d, _, fs in os.walk(folder):
        for f in fs:
            if not f.endswith('.java'):
                continue
            p = os.path.join(d, f)
            m = re.search(r'^package ([\w.]+);', open(p, encoding='utf-8', errors='replace').read(), re.M)
            if m:
                files.setdefault(m.group(1).replace('.', '/') + '/' + f, p)
    return files


def initializers(text):
    """(class, field) -> (where it stands, its value as it is written), of a source."""
    b = blank(text)
    cs = classes(b)
    out = {}
    for m in re.finditer(r'\bstatic\s+(?:final\s+)?[\w.<>\[\], ?]+?\s+(\w+)(?:\s*\[\])?\s*=(?!=)\s*', b):
        c = within(cs, m.start())
        i, d = m.end(), 0
        while i < len(b) and not (b[i] == ';' and d == 0):
            d += {'(': 1, '{': 1, '[': 1, ')': -1, '}': -1, ']': -1}.get(b[i], 0)
            i += 1
        if c:
            raw = ''.join(x if y != ' ' or x == ' ' else ' ' for x, y in zip(text[m.end():i], b[m.end():i]))
            out[(c[0], m.group(1))] = (m.start(), re.sub(r'\s+', ' ', raw).strip())
    return out


def full(value, text, siblings, own, values, depth=0):
    """
    A value with the names it uses written out: those the source imports, those of the class' own fields (which may stand after it there), the source's private constants by their own values
    (the generated class has none of them), and java.lang's left.
    """
    imported = {m.group(1).rsplit('.', 1)[1]: m.group(1) for m in re.finditer(r'^import ([\w.]+);', text, re.M)}
    statics = {m.group(1).rsplit('.', 1)[1]: m.group(1) for m in re.finditer(r'^import static ([\w.]+);', text, re.M)}
    parts = re.split(r'("(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\')', value)
    for i in range(0, len(parts), 2):
        def name(m):
            w = m.group(0)
            if w in siblings.get(own, ()):
                return own + '.' + w
            c = own
            while c and depth < 4:
                if w in siblings.get(c, ()):
                    return w
                if (c, w) in values and w.isupper():
                    return '(' + full(values[(c, w)][1], text, siblings, c, values, depth + 1) + ')'
                c = c.rpartition('.')[0]
            if w in imported:
                return imported[w]
            if w in statics:
                return statics[w]
            return w
        parts[i] = re.sub(r'(?<![\w.])[A-Za-z_]\w*', name, parts[i])
    return ''.join(parts)


def main():
    check = '--check' in sys.argv
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    only = re.compile(sys.argv[sys.argv.index('--only') + 1]) if '--only' in sys.argv else None
    skip = set()
    if '--skip' in sys.argv:
        skip = set(open(sys.argv[sys.argv.index('--skip') + 1], encoding='utf-8').read().split())
        args = [a for a in args if a != sys.argv[sys.argv.index('--skip') + 1]]
    if only:
        args = [a for a in args if a != sys.argv[sys.argv.index('--only') + 1]]
    aosp = sources(args[0])
    given = without = 0
    for rel, path in sorted(live().items()):
        raw = open(path, encoding='utf-8', errors='replace', newline='').read()
        crlf = '\r\n' in raw
        text = raw.replace('\r\n', '\n')
        nulls = [m for m in re.finditer(r'^( *)public static (?!final)(?:volatile )?([\w.\[\]<>]+) (\w+);\n', text, re.M) if m.group(2) not in PLAIN]
        if nulls:
            # (One given a value elsewhere in its own class, by a method or a static block, is none of these.)
            cs = classes(blank(text))
            nulls = [m for m in nulls if not any(within(cs, k.start())[0] == within(cs, m.start())[0] for k in re.finditer(r'\b' + m.group(3) + r'\s*=[^=]', text) if within(cs, k.start()))]
        if not nulls or rel not in aosp:
            without += len(nulls)
            continue
        source = open(aosp[rel], encoding='utf-8', errors='replace').read()
        values = initializers(source)
        cs = classes(blank(text))
        siblings = {}
        for f in re.finditer(r'\bstatic\s+(?:final\s+)?[\w.<>\[\]]+\s+(\w+)\s*[=;]', blank(text)):
            k = within(cs, f.start())
            if k:
                siblings.setdefault(k[0], set()).add(f.group(1))
        per = {}
        for m in nulls:
            c = within(cs, m.start())
            key = (c[0], m.group(3))
            label = rel[:-5].replace('/', '.') + '|' + '.'.join(key)
            v = values.get(key)
            if not v or v[1] == 'null' or '->' in v[1] or label in skip or (only and not only.search(label)) or re.search(r'\bnew [\w.<>]+\([^)]*\) ?\{', v[1]):
                without += 1
                continue
            per.setdefault(c[0], []).append((v[0], m, full(v[1], source, siblings, c[0], values)))
        if not per:
            continue
        cut, put = [], {}
        for c, fields in per.items():
            place = min(m.start() for _, m, _ in fields)
            fields.sort(key=lambda x: x[0])
            put[place] = ''.join('%spublic static final %s %s = %s;\n' % (m.group(1), m.group(2), m.group(3), v) for _, m, v in fields)
            cut += [(m.start(), m.end()) for _, m, _ in fields]
            given += len(fields)
            for _, m, v in fields:
                if check:
                    print('%s|%s.%s = %s' % (rel[:-5].replace('/', '.'), c, m.group(3), v[:150]))
        out, at = [], 0
        for a, b in sorted(cut):
            out.append(text[at:a])
            out.append(put.get(a, ''))
            at = b
        out.append(text[at:])
        if not check:
            new = ''.join(out)
            open(path, 'w', encoding='utf-8', newline='').write(new.replace('\n', '\r\n') if crlf else new)
    print('%d fields have a value now, %d none' % (given, without) if not check else '%d fields would have a value, %d none' % (given, without))


main()
