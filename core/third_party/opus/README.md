# libopus (the decoder)

Xiph.Org's libopus 1.5.2. BSD: [COPYING](COPYING), by its [AUTHORS](AUTHORS).

- From https://downloads.xiph.org/releases/opus/opus-1.5.2.tar.gz, SHA-256
  65c1d2f78b9f2fb20082c38cbe47c951ad5839345876e46941612ee87f9a7ce1.
- Taken: the decoder's C files and the headers they name, unchanged, the folders `include`, `celt`, `silk` and `src` made one. Not taken:
  SILK's encoder, the floating-point SILK, the assembly and intrinsics of any processor (`arm/`, `x86/`, `mips/`), the neural parts
  (`dnn/`).
- Built into the core on every processor by `core/src/opus/mg_opus_lib_*.c`, one for each C file here, in whole numbers
  (`core/src/opus/mg_opus_config.h`), and used by `core/src/opus/mg_opus.c`.
