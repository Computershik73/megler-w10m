#!/usr/bin/env python3
"""make-wide.py UCD OUT

What the wide characters of <wctype.h> and wcwidth are (core/src/bionic/mg_wide.inc), from the Unicode Character Database: a folder with
UnicodeData.txt, DerivedCoreProperties.txt, EastAsianWidth.txt and PropList.txt (https://www.unicode.org/Public/<version>/ucd). On Android
these questions go to ICU. The classes in runs of characters alike, and the simple case mappings in runs of one difference.
"""
import re
import sys

ALPHA, UPPER, LOWER, PUNCT, SPACE, DIGIT, GRAPH, ZERO, WIDE, BLANK = (1 << i for i in range(10))


def properties(path):
    got = {}
    for line in open(path, encoding='utf-8'):
        m = re.match(r'([0-9A-F]+)(?:\.\.([0-9A-F]+))?\s*;\s*(\w+)', line)
        if m:
            got.setdefault(m.group(3), []).append((int(m.group(1), 16), int(m.group(2) or m.group(1), 16)))
    return got


def main(ucd, out):
    category = ['Cn'] * 0x110000
    lower, upper = {}, {}
    first = None
    for line in open(ucd + '/UnicodeData.txt', encoding='utf-8'):
        f = line.rstrip('\n').split(';')
        c = int(f[0], 16)
        if f[1].endswith(', First>'):
            first = c
            continue
        for x in range(first if f[1].endswith(', Last>') else c, c + 1):
            category[x] = f[2]
        if f[12]:
            upper[c] = int(f[12], 16)
        if f[13]:
            lower[c] = int(f[13], 16)
    k = [0] * 0x110000
    for c in range(0x110000):
        g = category[c]
        if g[0] == 'P':
            k[c] |= PUNCT
        if g == 'Nd':
            k[c] |= DIGIT
        if g not in ('Cc', 'Cs', 'Cn') and g[0] != 'Z':
            k[c] |= GRAPH
        if g == 'Zs':
            k[c] |= BLANK
        if g in ('Mn', 'Me', 'Cf'):
            k[c] |= ZERO
    derived = properties(ucd + '/DerivedCoreProperties.txt')
    for name, bit in (('Alphabetic', ALPHA), ('Uppercase', UPPER), ('Lowercase', LOWER), ('Default_Ignorable_Code_Point', ZERO)):
        for a, b in derived[name]:
            for c in range(a, b + 1):
                k[c] |= bit
    for a, b in properties(ucd + '/PropList.txt')['White_Space']:
        for c in range(a, b + 1):
            k[c] |= SPACE
    widths = properties(ucd + '/EastAsianWidth.txt')
    for a, b in widths['W'] + widths['F'] + [(0x3248, 0x324F), (0x4DC0, 0x4DFF), (0x1100, 0x115F), (0xA960, 0xA97C)]:
        for c in range(a, b + 1):
            k[c] = k[c] & ~ZERO | WIDE
    # (The vowels and the last consonants of a Hangul syllable written apart take no room of their own.)
    for a, b in ((0x1160, 0x11FF), (0xD7B0, 0xD7C6), (0xD7CB, 0xD7FB)):
        for c in range(a, b + 1):
            k[c] |= ZERO
    runs = []
    for c in range(0x80, 0x110000):
        if not runs or runs[-1][1] != k[c]:
            runs.append((c, k[c]))

    def mapping(of):
        got = []        # [first, last, step, difference]
        for c in sorted(x for x in of if x >= 0x80):
            d = of[c] - c
            if got and got[-1][3] == d and c - got[-1][1] in (1, 2) and (got[-1][2] in (0, c - got[-1][1])):
                got[-1][2] = c - got[-1][1]
                got[-1][1] = c
            else:
                got.append([c, c, 0, d])
        return got

    text = ['/* Made by tools/make-wide.py from the Unicode Character Database. */',
            'enum { W_ALPHA = %d, W_UPPER = %d, W_LOWER = %d, W_PUNCT = %d, W_SPACE = %d, W_DIGIT = %d, W_GRAPH = %d, W_ZERO = %d, W_WIDE = %d, W_BLANK = %d };'
            % (ALPHA, UPPER, LOWER, PUNCT, SPACE, DIGIT, GRAPH, ZERO, WIDE, BLANK),
            '/* The first character of each run from 0x80 on, its classes in the lowest ten bits and the character above them. */',
            'static const u32 k_wide[] = {']

    def wrap(items):
        line = '   '
        for x in items:
            if len(line) + 1 + len(x) > 150:
                text.append(line)
                line = '   '
            line += ' ' + x
        text.append(line)
        text.append('};')
    wrap('0x%xu,' % (c << 10 | v) for c, v in runs)
    for name, of in (('k_lower', lower), ('k_upper', upper)):
        text.append('static const struct { u32 first, last; i32 step, by; } %s[] = {' % name)
        wrap('{ 0x%x, 0x%x, %d, %d },' % (a, b, step or 1, d) for a, b, step, d in mapping(of))
    open(out, 'w', encoding='utf-8', newline='\n').write('\n'.join(text) + '\n')
    print('%d runs, %d and %d of case' % (len(runs), len(mapping(lower)), len(mapping(upper))))


if len(sys.argv) != 3:
    sys.exit(__doc__)
main(*sys.argv[1:])
