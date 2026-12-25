# libvpx (the VP9 and VP8 decoders)

The WebM project's libvpx, as Android ships it in `external/libvpx` (its `c2.android.vp9.decoder` and
`c2.android.vp8.decoder`). BSD licence: [LICENSE](LICENSE), with the project's patent grant ([PATENTS](PATENTS)) and its
[AUTHORS](AUTHORS).

- From: https://android.googlesource.com/platform/external/libvpx, tag `android-16.0.0_r4` (libvpx v1.15.2 by its
  METADATA).
- Taken by [tools/libvpx-import.py](../../../tools/libvpx-import.py), which has the list: the C files of the VP9 and VP8
  decoders with the NEON functions that are written in intrinsics, and the headers they name. Unchanged. Not taken: the
  encoders, post-processing, the assembly (ARM's in ADS syntax, x86's in NASM's), what is for x86, MIPS, POWER and
  LoongArch, 10 and 12 bits a sample, the tests and the tools.
- `vpx_config.h` is Megler's, by hand: libvpx's `configure` writes one for one target, this one holds for every compiler and
  processor the core is built with. NEON where the processor is ARM (every phone of Windows 10 Mobile's has it; `MG_VPX_NO_NEON`
  leaves it out), plain C elsewhere; which functions are used is settled as it is compiled, nothing is asked of the
  processor as it runs.
- `vpx_version.h`, `vp9_rtcd.h`, `vp8_rtcd.h`, `vpx_dsp_rtcd.h`, `vpx_scale_rtcd.h` and `rtcd/` are made by the script:
  libvpx's function tables by its own `build/make/rtcd.pl`, once with NEON and once without.
- Built into Megler's core on every processor by `core/src/vpx/mg_vpx_lib_*.c`, one per C file here (the script writes them
  too), and used by `core/src/vpx/mg_vpx.c` (see `core/src/vpx/mg_vpx.h`). The build scripts name this folder as an include
  path.

To take a newer tag: fetch its sources into a folder of their own and run the script on it with the tag's name; read what
changed; put the tag here; run `mg_tests --vpx` (its pictures are held against ffmpeg's own decoder's, to the bit).
