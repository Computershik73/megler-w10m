#!/usr/bin/env python3
"""Android's phone numbers: the library that formats and checks them, and what it knows of each country, for the framework.

make-phone-data.py SRC OUT
    SRC     the library as Android's framework has it: "repackaged/libphonenumber/src" of AOSP's external/libphonenumber
            (https://android.googlesource.com/platform/external/libphonenumber, tag android-14.0.0_r29; Google's, Apache 2.0)
    OUT     core/framework-overlay

The library's classes are copied as they are (without the notes of what apps may not call), but for the one that reads its data. On Android the data is some five hundred
small files beside the classes, one for a country and kind; here there is no such place on the class path of the framework,
so they are in a class, PhoneData: sorted by name, sixteen kilobytes together, deflated, in base 64. A country's part alone
is unpacked, when it is first asked for, and the library keeps what it made of it.
"""
import base64
import os
import re
import sys
import zlib

WHERE = 'com/android/i18n/phonenumbers/'
LOADER = WHERE + 'metadata/init/ClassPathResourceMetadataLoader.java'
TOGETHER = 16384

READER = '''/* GENERATED SOURCE. DO NOT MODIFY. (tools/make-phone-data.py) */
package com.android.i18n.phonenumbers.metadata.init;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.InflaterInputStream;

/** What the library knows of each country's numbers, its files as they are by their names: %(files)d of them, %(bytes)d bytes. */
final class PhoneData {
    private PhoneData() {}

    /* The first name of each part, in order. */
    private static final String[] FIRST = {
%(first)s
    };

    /** The file of that name (without its folder), or null. */
    static InputStream open(String name) {
        int i = FIRST.length - 1;
        while (i >= 0 && FIRST[i].compareTo(name) > 0) i--;
        if (i < 0) return null;
        // A part: how many files, each one's name and length, and then the files.
        try (DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(android.util.Base64.decode(part(i), android.util.Base64.NO_WRAP))))) {
            int before = 0, length = -1;
            for (int n = in.readUnsignedShort(), at = 0; n > 0; n--) {
                final boolean it = in.readUTF().equals(name);
                final int l = in.readUnsignedShort();
                if (it) { before = at; length = l; }
                at += l;
            }
            if (length < 0) return null;
            in.readFully(new byte[before]);
            final byte[] file = new byte[length];
            in.readFully(file);
            return new ByteArrayInputStream(file);
        } catch (IOException e) {
            throw new IllegalStateException("the phone numbers' data", e);
        }
    }

    private static String part(int i) {
        switch (i) {
%(parts)s
            default: throw new IllegalArgumentException();
        }
    }
}
'''


def main():
    src, out = sys.argv[1], sys.argv[2]
    data = os.path.join(src, WHERE, 'data')
    java = 0
    for folder, _, names in os.walk(src):
        rel = os.path.relpath(folder, src).replace('\\', '/')
        for n in names:
            if not n.endswith('.java') or rel == WHERE + 'data':
                continue
            s = open(os.path.join(folder, n), encoding='utf-8', newline='').read().replace('\r\n', '\n')
            s = re.sub(r'(?m)^ *@android\.compat\.annotation\.UnsupportedAppUsage.*\n', '', s)
            if rel + '/' + n == LOADER:
                old = 'ClassPathResourceMetadataLoader.class.getResourceAsStream(metadataFileName);'
                assert s.count(old) == 1
                s = s.replace(old, "PhoneData.open(metadataFileName.substring(metadataFileName.lastIndexOf('/') + 1)); // (Megler: not a file of the class path)")
            os.makedirs(os.path.join(out, rel), exist_ok=True)
            with open(os.path.join(out, rel, n), 'w', encoding='utf-8', newline='\n') as f:
                f.write(s if s.endswith('\n') else s + '\n')
            java += 1
    files = [(n, open(os.path.join(data, n), 'rb').read()) for n in sorted(os.listdir(data)) if 'Proto_' in n]
    assert all(re.fullmatch(r'[A-Za-z]+_[A-Z0-9]+', n) and len(b) < 65536 for n, b in files) and len(files) > 500
    parts = [[]]
    for f in files:
        if parts[-1] and sum(len(b) for _, b in parts[-1]) + len(f[1]) > TOGETHER:
            parts.append([])
        parts[-1].append(f)
    first, cases = [], []
    for i, p in enumerate(parts):
        raw = len(p).to_bytes(2, 'big') + b''.join(len(n).to_bytes(2, 'big') + n.encode() + len(b).to_bytes(2, 'big') for n, b in p) + b''.join(b for _, b in p)
        text = base64.b64encode(zlib.compress(raw, 9)).decode()
        assert len(text) < 65536
        first.append('        "%s",' % p[0][0])
        cases.append('            case %d: return "%s";' % (i, text))
    with open(os.path.join(out, WHERE, 'metadata/init/PhoneData.java'), 'w', encoding='utf-8', newline='\n') as f:
        f.write(READER % {'files': len(files), 'bytes': sum(len(b) for _, b in files), 'first': '\n'.join(first), 'parts': '\n'.join(cases)})
    print('%d classes, %d files in %d parts, %d characters' % (java, len(files), len(parts), sum(map(len, cases))))


if __name__ == '__main__':
    main()
