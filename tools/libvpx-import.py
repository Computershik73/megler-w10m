#!/usr/bin/env python3
"""libvpx's VP9 and VP8 decoders taken into the core: core/third_party/libvpx and core/src/vpx/mg_vpx_lib_*.c.

    python tools/libvpx-import.py <a folder with libvpx's sources> <what they are: "android-16.0.0_r4 (libvpx v1.15.2)">

libvpx's own build picks its files with `configure` and make. What Megler builds of it is small and the same everywhere,
so it is written down here instead: the C files of both decoders by libvpx's lists (vp9/vp9_common.mk, vp9/vp9dx.mk,
vp8/vp8_common.mk, vp8/vp8dx.mk, vpx_dsp/vpx_dsp.mk) with the NEON functions that are written in intrinsics, the headers
those name, and its licence. Files are copied as they are. Then

- its function tables (vp9_rtcd.h, vp8_rtcd.h, vpx_dsp_rtcd.h, vpx_scale_rtcd.h) are made by its own build/make/rtcd.pl,
  once for NEON and once for plain C, into rtcd/, each chosen by HAVE_NEON (vpx_config.h, which is Megler's own and is
  left as it is);
- each C file gets a file of two lines in core/src/vpx, which compiles it into the core (core/src/vpx/mg_vpx_config.h).

Perl is needed (Git for Windows has one). Read what changed with git before committing it.
"""
import os
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TO = os.path.join(ROOT, 'core', 'third_party', 'libvpx')
LIB = os.path.join(ROOT, 'core', 'src', 'vpx')


def names(pattern, words):
    return [pattern % w for w in words.split()]


VP9 = (names('vp9/%s.c', 'vp9_iface_common vp9_dx_iface') +
       names('vp9/common/vp9_%s.c',
             'alloccommon blockd entropy entropymode entropymv frame_buffers idct filter pred_common rtcd scale seg_common '
             'tile_common loopfilter thread_common mvref_common quant_common reconinter reconintra common_data scan') +
       names('vp9/common/arm/neon/vp9_iht%s_add_neon.c', '4x4 8x8 16x16') +
       names('vp9/decoder/vp9_%s.c', 'decodemv decodeframe detokenize decoder dsubexp job_queue'))
BOTH = (names('vpx_dsp/%s.c', 'prob bitreader bitreader_buffer intrapred vpx_convolve loopfilter inv_txfm vpx_dsp_rtcd') +
        names('vpx_dsp/arm/%s_neon.c',
              'intrapred vpx_scaled_convolve8 vpx_convolve_copy vpx_convolve8 vpx_convolve_avg vpx_convolve loopfilter idct4x4_1_add '
              'idct4x4_add idct8x8_1_add idct8x8_add idct16x16_1_add idct16x16_add idct32x32_1_add idct32x32_34_add '
              'idct32x32_135_add idct32x32_add') +
        ['vpx_mem/vpx_mem.c', 'vpx_scale/generic/yv12config.c', 'vpx_scale/generic/yv12extend.c', 'vpx_scale/vpx_scale_rtcd.c',
         'vpx_util/vpx_thread.c', 'vpx/src/vpx_codec.c', 'vpx/src/vpx_decoder.c', 'vpx/src/vpx_image.c'])
VP8 = (['vp8/vp8_dx_iface.c', 'vp8/common/generic/systemdependent.c', 'vp8/common/arm/loopfilter_arm.c'] +
       names('vp8/common/%s.c',
             'alloccommon blockd dequantize entropy entropymode entropymv extend filter findnearmv idct_blk idctllm loopfilter_filters '
             'mbpitch modecont quant_common reconinter reconintra reconintra4x4 rtcd setupintrarecon swapyv12buffer treecoder '
             'vp8_loopfilter') +
       names('vp8/common/arm/neon/%s_neon.c',
             'bilinearpredict copymem dc_only_idct_add dequant_idct dequantizeb idct_blk iwalsh loopfiltersimplehorizontaledge '
             'loopfiltersimpleverticaledge mbloopfilter shortidct4x4llm sixtappredict vp8_loopfilter') +
       names('vp8/decoder/%s.c', 'dboolhuff decodeframe decodemv detokenize onyxd_if threading'))
LICENCE = ['LICENSE', 'PATENTS', 'AUTHORS']
TABLES = {'vp9_rtcd': 'vp9/common/vp9_rtcd_defs.pl', 'vp8_rtcd': 'vp8/common/rtcd_defs.pl',
          'vpx_dsp_rtcd': 'vpx_dsp/vpx_dsp_rtcd_defs.pl', 'vpx_scale_rtcd': 'vpx_scale/vpx_scale_rtcd.pl'}
OWN = {'vpx_config.h', 'vpx_version.h'} | {t + '.h' for t in TABLES}
CONFIG = ('CONFIG_VP8=yes\nCONFIG_VP9=yes\nCONFIG_VP8_DECODER=yes\nCONFIG_VP9_DECODER=yes\nCONFIG_DECODERS=yes\n'
          'CONFIG_MULTITHREAD=yes\n')


def headers(src, files):
    """Every header the files name, and those these name, that libvpx has: whatever #if they stand under, but for other
    processors' (x86, mips, ppc, loongarch) and the encoders'."""
    found, todo = set(), list(files)
    while todo:
        f = todo.pop()
        text = open(os.path.join(src, f), encoding='utf-8', errors='replace').read()
        for h in re.findall(r'^\s*#\s*include\s+"([^"]+)"', text, re.M):
            for base in ('', os.path.dirname(f)):
                p = os.path.normpath(os.path.join(base, h)).replace('\\', '/')
                if not os.path.isfile(os.path.join(src, p)):
                    continue
                if p in OWN or p in found or re.search(r'(^|/)(x86|mips|ppc|loongarch|encoder|test)/|x86\.h|mips\.h|ppc\.h|loongarch', p):
                    break
                found.add(p)
                todo.append(p)
                break
    return sorted(found)


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    src, what = os.path.abspath(sys.argv[1]), sys.argv[2]
    files = VP9 + BOTH + VP8
    missing = [f for f in files if not os.path.isfile(os.path.join(src, f))]
    if missing:
        sys.exit('libvpx has no %s: its lists have changed' % ', '.join(missing))
    keep = {n: open(os.path.join(TO, n), 'rb').read() for n in ('vpx_config.h', 'README.md') if os.path.isfile(os.path.join(TO, n))}
    if os.path.isdir(TO):
        shutil.rmtree(TO)
    heads = headers(src, files)
    for f in files + heads + LICENCE:
        os.makedirs(os.path.dirname(os.path.join(TO, f)), exist_ok=True)
        data = open(os.path.join(src, f), 'rb').read().replace(b'\r\n', b'\n')
        open(os.path.join(TO, f), 'wb').write(data)
    for n, data in keep.items():
        open(os.path.join(TO, n), 'wb').write(data)

    m = re.search(r'v?(\d+)\.(\d+)\.(\d+)', what.split('libvpx')[-1])
    version = m.groups() if m else ('0', '0', '0')
    with open(os.path.join(TO, 'vpx_version.h'), 'w', newline='\n') as out:
        out.write('/* Written by tools/libvpx-import.py: %s. */\n#define VERSION_MAJOR %s\n#define VERSION_MINOR %s\n#define VERSION_PATCH %s\n'
                  '#define VERSION_EXTRA ""\n#define VERSION_PACKED ((VERSION_MAJOR << 16) | (VERSION_MINOR << 8) | (VERSION_PATCH))\n'
                  '#define VERSION_STRING_NOSP "v%s"\n#define VERSION_STRING " v%s"\n' % ((what,) + version + ('.'.join(version),) * 2))
    os.makedirs(os.path.join(TO, 'rtcd'))
    perl = shutil.which('perl') or 'C:/Program Files/Git/usr/bin/perl.exe'
    with tempfile.TemporaryDirectory() as tmp:
        for which, extra, args in (('neon', 'HAVE_NEON=yes\n', ['--arch=armv7', '--disable-neon_asm']), ('c', '', ['--arch=generic'])):
            config = os.path.join(tmp, which + '.mk')
            open(config, 'w', newline='\n').write(CONFIG + extra)
            for table, defs in TABLES.items():
                text = subprocess.run([perl, os.path.join(src, 'build/make/rtcd.pl')] + args + ['--sym=' + table, '--config=' + config, os.path.join(src, defs)],
                                      stdout=subprocess.PIPE, check=True).stdout.replace(b'\r\n', b'\n')
                open(os.path.join(TO, 'rtcd', '%s_%s.h' % (table, which)), 'wb').write(text)
    for table in TABLES:
        with open(os.path.join(TO, table + '.h'), 'w', newline='\n') as out:
            out.write('/* The functions of libvpx that have more than one form, as this processor has them: tools/libvpx-import.py made both. */\n'
                      '#include "vpx_config.h"\n#if HAVE_NEON\n#include "rtcd/%s_neon.h"\n#else\n#include "rtcd/%s_c.h"\n#endif\n' % (table, table))

    os.makedirs(LIB, exist_ok=True)
    for f in os.listdir(LIB):
        if f.startswith('mg_vpx_lib_'):
            os.remove(os.path.join(LIB, f))
    for f in files:
        neon = '/arm/' in f
        name = 'mg_vpx_lib_' + re.sub(r'^(vp8|vp9|vpx)_', r'\1_', f[:-2].replace('/', '_')) + '.c'
        with open(os.path.join(LIB, name), 'w', newline='\n') as out:
            out.write('/* libvpx\'s %s, compiled into the core: see mg_vpx.h. */\n#include "mg_vpx_config.h"\n%s#include "../../third_party/libvpx/%s"\n%s' %
                      (f, '#if HAVE_NEON\n' if neon else '', f, '#endif\n' if neon else ''))
    print('%d C files, %d headers, %s' % (len(files), len(heads), what))


if __name__ == '__main__':
    main()
