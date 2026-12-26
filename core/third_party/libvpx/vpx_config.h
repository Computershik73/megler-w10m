/*
 * libvpx as Megler builds it: the VP9 and VP8 decoders alone, 8 bits a sample, NEON in intrinsics where the compiler's
 * processor has it (every phone of Windows 10 Mobile's, ARM64) and plain C elsewhere, its worker threads on.
 *
 * In libvpx `configure` writes this file. This one is written by hand and holds for every compiler and processor Megler's
 * core is built with: the README beside it says how, and how vp9_rtcd.h, vp8_rtcd.h, vpx_dsp_rtcd.h and vpx_scale_rtcd.h
 * were made.
 */
#ifndef VPX_CONFIG_H
#define VPX_CONFIG_H

#define RESTRICT
#if defined(_MSC_VER)
#define INLINE __inline
#else
#define INLINE inline
#endif

#if defined(_M_ARM64) || defined(__aarch64__)
#define VPX_ARCH_ARM 1
#define VPX_ARCH_AARCH64 1
#elif defined(_M_ARM) || defined(__arm__)
#define VPX_ARCH_ARM 1
#define VPX_ARCH_AARCH64 0
#else
#define VPX_ARCH_ARM 0
#define VPX_ARCH_AARCH64 0
#endif

/* (MG_VPX_NO_NEON: plain C on ARM too, for a compiler that does not take the intrinsics, and to compare.) */
#if VPX_ARCH_ARM && (defined(_MSC_VER) || defined(__ARM_NEON) || defined(__ARM_NEON__)) && !defined(MG_VPX_NO_NEON)
#define HAVE_NEON 1
#else
#define HAVE_NEON 0
#endif

#if defined(_WIN32)
#define HAVE_PTHREAD_H 0
#define HAVE_UNISTD_H 0
#else
#define HAVE_PTHREAD_H 1
#define HAVE_UNISTD_H 1
#endif

#define VPX_ARCH_MIPS 0
#define VPX_ARCH_X86 0
#define VPX_ARCH_X86_64 0
#define VPX_ARCH_PPC 0
#define VPX_ARCH_LOONGARCH 0
#define HAVE_NEON_ASM 0
#define HAVE_NEON_DOTPROD 0
#define HAVE_NEON_I8MM 0
#define HAVE_SVE 0
#define HAVE_SVE2 0
#define HAVE_MIPS32 0
#define HAVE_DSPR2 0
#define HAVE_MSA 0
#define HAVE_MIPS64 0
#define HAVE_MMX 0
#define HAVE_SSE 0
#define HAVE_SSE2 0
#define HAVE_SSE3 0
#define HAVE_SSSE3 0
#define HAVE_SSE4_1 0
#define HAVE_AVX 0
#define HAVE_AVX2 0
#define HAVE_AVX512 0
#define HAVE_VSX 0
#define HAVE_MMI 0
#define HAVE_LSX 0
#define HAVE_LASX 0
#define HAVE_VPX_PORTS 1
#define CONFIG_DEBUG 0
#define CONFIG_BIG_ENDIAN 0
#define CONFIG_CODEC_SRCS 0
#define CONFIG_DEQUANT_TOKENS 0
#define CONFIG_DC_RECON 0
#define CONFIG_RUNTIME_CPU_DETECT 0
#define CONFIG_POSTPROC 0
#define CONFIG_VP9_POSTPROC 0
#define CONFIG_POSTPROC_VISUALIZER 0
#define CONFIG_MULTITHREAD 1
#define CONFIG_INTERNAL_STATS 0
#define CONFIG_VP8 1
#define CONFIG_VP9 1
#define CONFIG_VP8_DECODER 1
#define CONFIG_VP9_DECODER 1
#define CONFIG_VP8_ENCODER 0
#define CONFIG_VP9_ENCODER 0
#define CONFIG_DECODERS 1
#define CONFIG_ENCODERS 0
#define CONFIG_SPATIAL_RESAMPLING 0
#define CONFIG_REALTIME_ONLY 1
#define CONFIG_ONTHEFLY_BITPACKING 0
#define CONFIG_ERROR_CONCEALMENT 0
#define CONFIG_SMALL 0
#define CONFIG_OS_SUPPORT 1
#define CONFIG_MULTI_RES_ENCODING 0
#define CONFIG_TEMPORAL_DENOISING 0
#define CONFIG_VP9_TEMPORAL_DENOISING 0
#define CONFIG_COEFFICIENT_RANGE_CHECKING 0
#define CONFIG_VP9_HIGHBITDEPTH 0
#define CONFIG_BETTER_HW_COMPATIBILITY 0
#define CONFIG_EXPERIMENTAL 0
#define CONFIG_ALWAYS_ADJUST_BPM 0
#define CONFIG_BITSTREAM_DEBUG 0
#define CONFIG_MISMATCH_DEBUG 0
#define CONFIG_FP_MB_STATS 0
#define CONFIG_EMULATE_HARDWARE 0
#define CONFIG_NON_GREEDY_MV 0
#define CONFIG_RATE_CTRL 0
#define CONFIG_COLLECT_COMPONENT_TIMING 0
/* The largest picture, as Android's libvpx has it: a stream that says more is refused before anything is allocated for it. */
#define CONFIG_SIZE_LIMIT 1
#define DECODE_WIDTH_LIMIT 4096
#define DECODE_HEIGHT_LIMIT 3072

#endif
