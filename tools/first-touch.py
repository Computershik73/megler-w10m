# Who reads a file's pages first: what the flag first-touch-<the end of the file's name> wrote (core/src/bionic/mg_libc_mem.c).
#
#   python first-touch.py <first-touch.bin> <the run's log> [libart.so with its symbols]
#       first-touch.bin: of the app's data folder; the last: android9/obj-art/unstripped/libart.so. The NDK's nm is found by $NTOARM_NM, or in the PATH.
import bisect, collections, os, re, struct, subprocess, sys
b = open(sys.argv[1], 'rb').read(); log = open(sys.argv[2], encoding='utf-8', errors='replace').read(); n = len(b) // 1024
libs = {}
for m in re.finditer(r'ld: (\S+\.so) at 0x([0-9a-f]+) \((\d+) KB\)', log): libs[m.group(1)] = (int(m.group(2), 16), int(m.group(3)) * 1024)
views = {int(m.group(1)): (m.group(2), int(m.group(3)), int(m.group(4)), int(m.group(5), 16)) for m in re.finditer(r'first-touch: view (\d+), (\S+) from (\d+), (\d+) KB at 0x([0-9a-f]+)', log)}
sym = []
if len(sys.argv) > 3:
    out = subprocess.run([os.environ.get('NTOARM_NM', 'ntoarm-nm'), '-C', '-n', sys.argv[3]], capture_output=True, text=True, errors='replace').stdout
    for l in out.splitlines():
        q = l.split(None, 2)
        if len(q) == 3 and q[1] in 'tTwW': sym.append((int(q[0], 16) & ~1, q[2]))
keys = [a for a, _ in sym]
def name(pc):
    for l, (at, size) in libs.items():
        if at <= pc < at + size:
            if l == 'libart.so' and sym:
                i = bisect.bisect_right(keys, pc - at) - 1
                if i >= 0: return re.sub(r'\(.*', '', re.sub(r'<[^<>]*>', '', sym[i][1]))[:70]
            return l
    return 'code' if 0x40000000 <= pc < 0x80000000 else hex(pc)
R = [struct.unpack_from('<256I', b, 1024 * i) for i in range(n)]
print(n, 'pages first read;', {k: libs[k] for k in ('libart.so',) if k in libs}); print('by view:', collections.Counter(r[1] for r in R).most_common()); print({k: v[1:3] for k, v in views.items()})
print('by the reader:'); [print('%6d %s' % (c, k)) for k, c in collections.Counter(name(r[5 + 15] & ~1) for r in R).most_common(25)]

# the outermost of these on the stack says what it was for
WHY = [('verifier at run time', 'MethodVerifier::Verify'), ('class defined', 'ClassLinker::DefineClass'), ('class initialized', 'ClassLinker::InitializeClass'), ('string', 'ResolveString'), ('first call resolved', 'artQuickResolutionTrampoline'),
       ('interface call', 'artInvokeInterfaceTrampoline'), ('type', 'artInitializeType'), ('field', 'FindFieldFromCode'), ('exception', 'QuickExceptionHandler'), ('stack trace', 'BuildInternalStackTrace'), ('stack trace', 'InternalStackTraceToStackTraceElementArray'),
       ('reflection', 'java_lang_reflect'), ('reflection', 'Class_get'), ('annotations', 'annotations'), ('JNI', 'art::JNI::'), ('interpreter', 'artQuickToInterpreterBridge'), ('interpreter', 'interpreter::'), ('image opened', 'AddImageSpace'), ('file opened', 'OpenDexFilesFromOat'), ('zip', 'OpenArchive')]
tot = collections.Counter(); inner = collections.defaultdict(collections.Counter)
for r in R:
    names = [name(r[5 + 15] & ~1)] + [name((w & ~1) - 1) for w in r[21:256] if libs['libart.so'][0] <= w < libs['libart.so'][0] + libs['libart.so'][1] and w & 1]
    why = next((k for k, w in WHY if any(w in x for x in names)), 'other'); tot[why] += 1; inner[why][names[0]] += 1
print('for what:'); [print('%6d %-24s %s' % (c, k, ', '.join('%s %d' % (a.replace('art::', ''), b) for a, b in inner[k].most_common(5)))) for k, c in tot.most_common()]
