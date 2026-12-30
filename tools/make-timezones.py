#!/usr/bin/env python3
"""The world's time zones as Android lays them out, for the Android root (tools/dvm-android-root.sh).

make-timezones.py data IANA ICU LOOKUP OUT
    IANA    a folder with the tz database's sources (https://data.iana.org/time-zones/releases/tzdata<version>.tar.gz)
    ICU     one with ICU's resources of the same version, of the form ICU has read since 4.4
            (https://github.com/unicode-org/icu-data, tzdata/icunew/<version>/44/le)
    LOOKUP  Android's tzlookup.xml, which zones a country has (AOSP's system/timezone, output_data/android)
    OUT     core/timezones: tzdata, tzlookup.xml, the four .res and a README.md that says where they came from
make-timezones.py icu IN RES OUT
    ICU's data (icudt60l.dat) with the four resources of the folder RES in the place of its own; OUT is left as it is where it
    has them already, and else replaced, not written over

Android 9's own are of 2018 (2018e). Since then Brazil, Mexico, Iran, Jordan, Syria, Paraguay and western Canada stopped
changing their clocks, and Kazakhstan has one zone: an app there was an hour off the phone.

tzdata is one file of all zones (libcore's ZoneInfoDB, bionic's tzset): "tzdata<version>", where the index, the data and
zone.tab begin, then a name of 40 bytes, an offset, a length and the offset from UTC for each, sorted. The zones are
compiled by zic (WSL's, on Windows) with the block of 32-bit times that libcore of Android 9 reads. The source is brought to the form
without negative savings first (tz's own "rearguard", ziguard.awk), as Android's and ICU's are: Java has no winter time
that is an hour less than the standard. What tz has merged since 2022 of zones that differed before 1970 stays apart
(backzone, for the zones of zone.tab), as in Android's.
"""
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile

SOURCES = ['africa', 'antarctica', 'asia', 'australasia', 'europe', 'northamerica', 'southamerica', 'etcetera', 'backward']
RESOURCES = ['metaZones.res', 'timezoneTypes.res', 'windowsZones.res', 'zoneinfo64.res']


def read(path):
    with open(path, encoding='utf-8', newline='') as f:
        return f.read().replace('\r\n', '\n').split('\n')


def rearguard(line, zone):
    """A line of the main form in the form without negative savings: what ziguard.awk does for DATAFORM=rearguard."""
    hidden = line.startswith('#')
    f = line.split()
    at = lambda i: f[i + hidden - 1] if i + hidden <= len(f) else ''
    wanted = None       # True: this line is of the rearguard form; False: of the other
    if zone == 'Europe/Prague' and re.match(r'#?[\t ]+[01]:00[\t ]', line) and '1947 Feb 23' in line:
        wanted = at(2) == '-'
    eire = re.match(r'#?Rule[\t ]+Eire[\t ]', line)
    dublin = zone == 'Europe/Dublin' and re.match(r'#?[\t ]+[01]:00[\t ]', line) and (not at(4) or int(at(4)) > 1968)
    if eire or dublin:
        # (Its rules are the other form's alone, this one has Britain's and the Union's; of the zone's lines "IST/GMT" is the other's.)
        wanted = False if eire else at(3) != 'IST/GMT'
    namibia = re.match(r'#?Rule[\t ]+Namibia[\t ]', line)
    windhoek = zone == 'Africa/Windhoek' and re.match(r'#?[\t ]+[12]:00[\t ]', line) and (
        at(2) == 'Namibia' or (at(2) == '-' and at(3) == 'CAT' and (at(4) == '' or (at(4).isdigit() and 1994 <= int(at(4)) <= 2017))))
    if namibia:
        wanted = not (f[8].startswith('-') or (f[8] == '0' and len(f) > 9 and f[9] == 'CAT'))
    elif windhoek:
        wanted = not (at(1) == '2:00' and at(2) == 'Namibia')
    if wanted is True and hidden:
        line = line[1:]
    elif wanted is False and not hidden:
        line = '#' + line
    if line.startswith('Rule') and len(f) > 8 and f[1] == 'Morocco':
        if f[3] in ('2017', '2018') and f[5] == 'Oct':
            line = line.replace('\t2018\t', '\t2017\t', 1)
        if int(f[2]) >= 2019:
            line = line.replace('\t0\t', '\t1:00\t', 1) if f[7] == '2:00' else line.replace('\t-1:00\t', '\t0\t', 1)
    elif re.match(r'[\t ]+1:00\tMorocco\t', line) and f[3] == '2026':
        line = line.replace('1:00\tMorocco', '0:00\tMorocco', 1)
    return line


def source(folder):
    """All of it in one text for zic."""
    listed = {l.split('\t')[2] for l in read(os.path.join(folder, 'zone.tab')) if l and not l.startswith('#')}
    out, named = [], {}
    for name in SOURCES + ['backzone']:
        zone, ignored = '', False
        for line in read(os.path.join(folder, name)):
            m = re.match(r'#PACKRATLIST[\t ]+zone\.tab[\t ]+(.*)', line)
            if m:
                line = m.group(1)
            f = line.split()
            if line.startswith('Zone'):
                zone = f[1]
                ignored = name == 'backzone' and zone not in listed
            if ignored and not line.startswith('Rule'):
                continue
            line = rearguard(line, zone)
            if line.startswith(('Zone', 'Link')):
                what = line.split()[1 if line.startswith('Zone') else 2]
                # (A zone of backzone's in the place of a link, or one link in the place of another.)
                if what in named and out[named[what]].startswith('Link'):
                    out[named[what]] = '#' + out[named[what]]
                named[what] = len(out)
            out.append(line)
    return '\n'.join(out) + '\n', sorted(named)


def compiled(text, names):
    folder = tempfile.mkdtemp(prefix='megler-tz-')
    try:
        path = os.path.join(folder, 'all.zi')
        with open(path, 'w', encoding='utf-8', newline='\n') as f:
            f.write(text)
        if os.name == 'nt':
            unix = '/mnt/%s/%s' % (path[0].lower(), path[3:].replace('\\', '/'))
            run = ['wsl.exe', '--', 'bash', '-c', 'zic -b fat -d "%s/out" "%s"' % (os.path.dirname(unix), unix)]
        else:
            run = ['zic', '-b', 'fat', '-d', os.path.join(folder, 'out'), path]
        p = subprocess.run(run, capture_output=True)
        said = p.stderr.replace(b'\0', b'').decode('utf-8', 'replace')
        if p.returncode:
            sys.exit('zic failed: ' + said)
        got = {}
        for name in names:
            with open(os.path.join(folder, 'out', *name.split('/')), 'rb') as f:
                got[name] = f.read()
        return got
    finally:
        shutil.rmtree(folder)


def container(version, zones, tab):
    index, data = b'', b''
    kept = {}
    for name in sorted(zones):
        z = zones[name]
        assert z[:4] == b'TZif' and len(name) < 40, name
        if z not in kept:
            kept[z] = len(data)
            data += z
        index += name.encode('ascii').ljust(40, b'\0') + struct.pack('>3I', kept[z], len(z), 0)
    head = ('tzdata' + version).encode('ascii').ljust(12, b'\0')
    return head + struct.pack('>3I', 24, 24 + len(index), 24 + len(index) + len(data)) + index + data + tab


def make(iana, icu, lookup, out):
    version = read(os.path.join(iana, 'version'))[0].strip()
    text, names = source(iana)
    zones = compiled(text, names)
    with open(os.path.join(iana, 'zone.tab'), 'rb') as f:
        whole = container(version, zones, f.read())
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, 'tzdata'), 'wb') as f:
        f.write(whole)
    for name in RESOURCES:
        shutil.copyfile(os.path.join(icu, name), os.path.join(out, name))
    with open(lookup, encoding='utf-8') as f:
        countries = f.read()
    of = re.search(r'ianaversion="(\w+)"', countries).group(1)
    known = set(names)
    for name in re.findall(r'<id[^>]*>([^<]+)</id>', countries):
        if name not in known:
            sys.exit('%s names %s, which tz %s does not have' % (lookup, name, version))
    with open(os.path.join(out, 'tzlookup.xml'), 'w', encoding='utf-8', newline='\n') as f:
        f.write(countries.replace('\r\n', '\n').replace('ianaversion="%s"' % of, 'ianaversion="%s"' % version))
    with open(os.path.join(out, 'README.md'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('''# The world's time zones, %s

Made by `tools/make-timezones.py data`, for the Android root (`tools/dvm-android-root.sh`), which put Android 9's own of 2018 there.

- `tzdata`: the tz database %s (https://www.iana.org/time-zones, public domain), %d zones compiled by zic and laid out as Android's.
- `metaZones.res`, `timezoneTypes.res`, `windowsZones.res`, `zoneinfo64.res`: the same for ICU, unicode-org/icu-data, `tzdata/icunew/%s/44/le`
  (Unicode License v3, https://www.unicode.org/license.txt); put in ICU's own data by `tools/make-timezones.py icu`.
- `tzlookup.xml`: which zones a country has, AOSP's (system/timezone, of %s; Apache License 2.0).

A new version comes out some times a year: get the two folders the tool's head names, run it, and commit what it made.
''' % (version, version, len(names), version, of))
    print('tz %s: %d zones, %d KB' % (version, len(names), len(whole) // 1024))


def icu(source_file, folder, out):
    """The items' names and data of an ICU package (ucmndata.h): a header, a count, two offsets an item, the names, the data at multiples of 16."""
    with open(source_file, 'rb') as f:
        d = f.read()
    head, m1, m2 = struct.unpack('<HBB', d[:4])
    if (m1, m2) != (0xDA, 0x27) or d[12:16] != b'CmnD' or d[8] != 0:
        sys.exit('%s is no little-endian ICU package' % source_file)
    count = struct.unpack_from('<I', d, head)[0]
    names, offsets = [], []
    for i in range(count):
        n, o = struct.unpack_from('<II', d, head + 4 + 8 * i)
        names.append(d[head + n:d.index(b'\0', head + n) + 1])
        offsets.append(o)
    items = [d[head + offsets[i]:head + offsets[i + 1] if i + 1 < count else len(d)] for i in range(count)]
    for name in RESOURCES:
        i = [n.split(b'/')[-1] for n in names].index(name.encode('ascii') + b'\0')
        with open(os.path.join(folder, name), 'rb') as f:
            new = f.read()
        # (The same kind of data, of a version that this ICU reads: "ResB", 2.)
        if new[:16] != items[i][:16] or new[16] != 2:
            sys.exit('%s is of another form than %s has' % (name, source_file))
        items[i] = new
    table, texts, at = b'', b'', 4 + 8 * count
    start = at + sum(len(n) for n in names)
    start = (start + 15) // 16 * 16 if offsets[0] % 16 == 0 else start
    data = bytearray()
    for name, item in zip(names, items):
        table += struct.pack('<II', at + len(texts), start + len(data))
        texts += name
        data += item + b'\xaa' * (-len(item) % 16)
    body = (struct.pack('<I', count) + table + texts).ljust(start, b'\xaa')
    made = d[:head] + body + data
    if os.path.isfile(out) and os.path.getsize(out) == len(made):
        with open(out, 'rb') as f:
            if f.read() == made:
                return
    with open(out + '.part', 'wb') as f:
        f.write(made)
    os.replace(out + '.part', out)


if len(sys.argv) == 6 and sys.argv[1] == 'data':
    make(*sys.argv[2:])
elif len(sys.argv) == 5 and sys.argv[1] == 'icu':
    icu(*sys.argv[2:])
else:
    sys.exit(__doc__)
