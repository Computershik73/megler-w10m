#ifndef MEGLER_GRAPHICS_CONFIG_H
#define MEGLER_GRAPHICS_CONFIG_H

/* Which way a Java app's pictures and OpenGL ES frames are presented. MG_MOBILE_GRAPHICS 1: the way every package has
 * had (0.1.0.850 on, a lost device made again since 0.1.0.94x) -- Windows 10 Mobile's ARM and ARM64 packages, the
 * desktop's x64, x86 and ARM64 ones, Windows RT's and the test programs. 0: the Xbox's alone (PR #124): its own swap
 * chain handling, keyed-mutex handoffs, EGL fences, Mesa D3D12. The Xbox's package is built with MEGLER_XBOX (the shell,
 * GfxHost.cpp among it) and MG_APPX_XBOX (the core's ELF and Megler.exe's half of it, tools/build-desktop.sh into
 * build/desktop-xbox-x64), so that both halves agree. */
/* (MG_TEST_XBOX_GRAPHICS: the test programs with the Xbox's presentation, MEGLER_TESTS_XBOX_GRAPHICS=1 tools/build-tests.sh win.) */
#if defined(MEGLER_XBOX) || defined(MG_APPX_XBOX) || defined(MG_TEST_XBOX_GRAPHICS)
#define MG_MOBILE_GRAPHICS 0
#else
#define MG_MOBILE_GRAPHICS 1
#endif

#endif
