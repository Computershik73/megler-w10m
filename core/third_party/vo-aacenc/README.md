# vo-aacenc (VisualOn's AAC LC encoder)

The AAC encoder Android itself had, as `OMX.google.aac.encoder` could be built with it, until Android 8.1
(`frameworks/av/media/libstagefright/codecs/aacenc`). Licensed under the Apache License 2.0: [NOTICE](NOTICE)
(Copyright 2003-2010, VisualOn, Inc.; Copyright (c) 2005-2008, The Android Open Source Project).

- From: https://android.googlesource.com/platform/frameworks/av, tag `android-8.1.0_r1`.
- Taken: `inc/*.h`, `src/*.c`, `basic_op/*.c, *.h` of `media/libstagefright/codecs/aacenc`, and `voAAC.h`, `voAudio.h`, `voIndex.h`,
  `voMem.h` and `voType.h` of `media/libstagefright/codecs/common/include`; the folders made one. Not taken: Android's own component around it
  (`SoftAACEncoder*.cpp`, `AACEncoder.cpp`), its ARM assembly, which is GNU's (MSVC, the phone's compiler, does not take it), the sample, the
  manual, and `common/cmnMemory.c`.
- Built into Megler's core on every processor, in plain C, by `core/src/aacenc/mg_aacenc_lib_*.c`, one per C file here, and used by
  `core/src/aacenc/mg_aacenc.c` (see `core/src/aacenc/mg_aacenc.h`).

## Megler's changes

Each is marked `Megler:` where it is:

- `aacenc.c` does not include `cmnMemory.h`: its caller always brings the memory calls.
- `dyn_bits.c` does not include Android's `log/log.h`; `ALOGE` is nothing (`core/src/aacenc/mg_aacenc_config.h`).
