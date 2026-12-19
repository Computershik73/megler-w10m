#ifndef MEGLER_GRAPHICS_CONFIG_H
#define MEGLER_GRAPHICS_CONFIG_H

/* Keep the 0.1.0.850 presentation path on Windows 10 Mobile and its ARM test host.
 * Windows RT builds the same ARM sources with a separate object directory. */
#if (defined(_M_ARM) || defined(__arm__)) && !defined(MEGLER_WINDOWS_RT)
#define MG_MOBILE_GRAPHICS 1
#else
#define MG_MOBILE_GRAPHICS 0
#endif

#endif
