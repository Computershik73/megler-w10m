/*
 * How libwebp's files are compiled here (mg_webp.h): included first by each
 * mg_webp_*.c that compiles one of them and by mg_webp.c, and by nothing else.
 *
 * NEON where gcc or clang makes it of its own accord -- BlackBerry 10, iOS,
 * Linux and Android on ARM --: libwebp's src/dsp/..._neon.c, two to three
 * times as fast at a photograph as its C and the same to the last bit (the
 * tests compare). Every such processor has it, and none is asked.
 *
 * Plain C elsewhere. libwebp decides by itself which processor it is
 * built for and switches its NEON or SSE code on (for MSVC on ARM without
 * being asked), which would need the right options for each compiler, and
 * for SSE a question to the processor at run time.
 * The switches are its own macros, set by its src/dsp/cpu.h; they are taken
 * back here once that header has been read. Its include guard keeps them
 * that way for the file that follows. (The NEON files are then empty.)
 */
#ifndef MG_WEBP_CONFIG_H
#define MG_WEBP_CONFIG_H

/* Somebody else's code, with warnings of its own at the levels this core is built at. */
#if defined(_MSC_VER)
#pragma warning(push, 0)
#elif defined(__GNUC__)
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-variable"
#pragma GCC diagnostic ignored "-Wunused-but-set-variable"
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#pragma GCC diagnostic ignored "-Wsign-compare"
#pragma GCC diagnostic ignored "-Wtype-limits"
#pragma GCC diagnostic ignored "-Wmaybe-uninitialized"
#endif

#include "src/dsp/cpu.h"

#undef WEBP_USE_SSE2
#undef WEBP_HAVE_SSE2
#undef WEBP_USE_SSE41
#undef WEBP_HAVE_SSE41
#undef WEBP_USE_AVX2
#undef WEBP_HAVE_AVX2
#if !defined(__GNUC__) || !(defined(__ARM_NEON__) || defined(__ARM_NEON) || defined(__aarch64__))
#undef WEBP_USE_NEON
#undef WEBP_HAVE_NEON
#undef WEBP_ANDROID_NEON
#undef WEBP_USE_INTRINSICS
#endif
#undef WEBP_USE_MIPS32
#undef WEBP_USE_MIPS32_R2
#undef WEBP_USE_MIPS_DSP_R2
#undef WEBP_USE_MSA
/* With NEON on, the C code that NEON replaces is left out; it is to be there, for the tests to compare with. */
#undef WEBP_NEON_OMIT_C_CODE
#define WEBP_NEON_OMIT_C_CODE 0

#endif
