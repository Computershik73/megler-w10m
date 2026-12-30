#!/usr/bin/env python3
"""
make-locale-tables.py <LocaleDataTables.cpp>: core/framework-overlay/android/content/res/LocaleTables.java out of Android's own tables of languages
(frameworks/base/libs/androidfw/LocaleDataTables.cpp, itself made of Unicode's CLDR): the script a language is written in where its locale does not say
(zh-TW: Hant), whose child a regional locale is (es-MX: es-419; en-GB: en-001), and which region stands for a language. ResTable.Config chooses an app's
resources for the phone's language by them. Made of android-14.0.0_r29's.
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(HERE, 'core', 'framework-overlay', 'android', 'content', 'res', 'LocaleTables.java')


def part(text, name):
    at = text.index(name)
    return text[at:text.index('\n}', at)]


def signed(v, bits):
    # sorted as the arrays are searched, by Java's signed numbers
    return v - (1 << bits) if v >> (bits - 1) else v


def rows(values, per, shape):
    return ',\n'.join('        ' + ', '.join(shape(v) for v in values[i:i + per]) for i in range(0, len(values), per))


def main():
    text = open(sys.argv[1], encoding='utf-8').read()
    scripts = [''.join(re.findall(r"'(.)'", row)) for row in re.findall(r"\{('.', '.', '.', '.')\}", part(text, 'SCRIPT_CODES'))]
    likely = sorted((signed(int(k, 16), 32), int(v)) for k, v in re.findall(r'\{0x([0-9A-F]+)u,\s*(\d+)u\}', part(text, 'LIKELY_SCRIPTS')))
    known = sorted(signed(int(k, 16), 64) for k in re.findall(r'0x([0-9A-F]+)LLU', part(text, 'REPRESENTATIVE_LOCALES')))
    parents = {}
    for name in re.findall(r'uint32_t> (\w+)_PARENTS\(', text):
        parents[name] = sorted((signed(int(k, 16), 32), signed(int(v, 16), 32)) for k, v in re.findall(r'\{0x([0-9A-F]+)u,\s*0x([0-9A-F]+)u\}', part(text, name + '_PARENTS(')))
    # (every line of the lists was read)
    assert len(likely) == part(text, 'LIKELY_SCRIPTS').count('{0x') and all(len(v) == part(text, k + '_PARENTS(').count('{0x') for k, v in parents.items())
    assert len(likely) > 1000 and len(known) > 500 and len(parents) == 5 and max(v for _, v in likely) < len(scripts) < 128
    number = lambda v: '0x%08x' % (v & 0xffffffff)
    chains = []
    for script, name in [(''.join(re.findall(r"'(.)'", a)), b) for a, b in re.findall(r"\{\{('.', '.', '.', '.')\}, &(\w+)_PARENTS\}", text)]:
        chains.append((script, parents[name]))
    code = lambda s: '0x%08x' % (ord(s[0]) << 24 | ord(s[1]) << 16 | ord(s[2]) << 8 | ord(s[3]))
    out = '''// Made by tools/make-locale-tables.py of Android 14's frameworks/base/libs/androidfw/LocaleDataTables.cpp: not to be edited by hand.
//
// Copyright (C) 2016 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License.
// You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions
// and limitations under the License.
package android.content.res;

/**
 * What Android knows of languages when it chooses resources (ResTable.Config). A locale is a number: the two bytes of its language as a table packs them, then the two of its region
 * (0: none); a script is its four letters. Each list of locales is in rising order.
 */
final class LocaleTables {
    private LocaleTables() {}
    /** The scripts LIKELY_SCRIPT names. */
    static final int[] SCRIPTS = {
%s
    };
    /** Locales whose script is known, and each one's number in SCRIPTS. */
    static final int[] LIKELY = {
%s
    };
    static final byte[] LIKELY_SCRIPT = {
%s
    };
    /** The locales that stand for their language in a script: the locale, then the script. */
    static final long[] REPRESENTATIVE = {
%s
    };
    /** Scripts with locales whose parent is another than their language alone, and for each those locales, each followed by its parent. */
    static final int[] PARENT_SCRIPTS = { %s };
    static final int[][] PARENTS = {
%s
    };
}
''' % (rows(scripts, 12, code), rows([k for k, _ in likely], 12, number), rows([v for _, v in likely], 40, str),
       rows(known, 6, lambda v: '0x%016xL' % (v & 0xffffffffffffffff)), ', '.join(code(s) for s, _ in chains),
       ',\n'.join('        { ' + ',\n          '.join(', '.join('%s, %s' % (number(k), number(v)) for k, v in rows_[i:i + 6]) for i in range(0, len(rows_), 6)) + ' }' for _, rows_ in chains))
    open(OUT, 'w', encoding='utf-8', newline='\n').write(out)
    print('%d scripts, %d locales with one, %d representative, parents of %s' % (len(scripts), len(likely), len(known), ', '.join('%s %d' % (s, len(r)) for s, r in chains)))


main()
