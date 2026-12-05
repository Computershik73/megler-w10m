# libxaac (the decoder)

Ittiam's libxaac, the xHE-AAC (USAC), AAC-LD/ELD and AAC LC/HE-AAC decoder with its MPEG-D DRC decoder, as Android
ships it in `external/libxaac`. Licensed under the Apache License 2.0: [LICENSE](LICENSE), with its [NOTICE](NOTICE)
(Copyright (C) 2018 The Android Open Source Project; originally developed and contributed by Ittiam Systems).

- From: https://android.googlesource.com/platform/external/libxaac, tag `android-14.0.0_r75` (commit
  e2fa8514f5a14014f21f935f9227b28bcde34447; libxaac v0.1.10 by its METADATA).
- Taken: the decoder alone, its files unchanged, the folders made one: `common/*.c, *.h`, `decoder/*.c, *.h`,
  `decoder/drc_src/*.c, *.h`, `decoder/generic/ixheaacd_qmf_dec_generic.c` and
  `decoder/x86/ixheaacd_function_selector_x86.c` (the plain C function table Android builds for x86 and x86_64; the
  generic folder's is out of date with the decoder), with LICENSE and NOTICE. Not taken: the encoder, the ARM and ARM64
  assembly and their function tables, the tests, the fuzzers, the docs.
- Built into Megler's core on every processor by `core/src/xaac/mg_xaac_lib_*.c`, one per C file here, and used by
  `core/src/xaac/mg_xaac.c` (see `core/src/xaac/mg_xaac.h`). The build scripts name this folder as an include path.

To take a newer tag: replace the files the same way, keep the list of C files in step with `core/src/xaac` (each
`mg_xaac_lib_<name>.c` holds two lines: `#include "mg_xaac_config.h"` and
`#include "../../third_party/libxaac/<name>.c"`), and change the tag above.
