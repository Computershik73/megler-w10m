/*
 * How vo-aacenc's files are compiled here (mg_aacenc.h): included first by each mg_aacenc_lib_*.c, which compiles one of them, and by nothing else.
 *
 * Plain C on every processor: its ARM assembly is GNU's, which the phone's compiler (MSVC) does not take, and it comes in only by the macros of
 * AOSP's build (ARMV5E, ARMV7Neon, ARM_INASM), which nobody sets here.
 */
#ifndef MG_AACENC_CONFIG_H
#define MG_AACENC_CONFIG_H

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

/* Somebody else's code, with warnings of its own at the levels this core is built at. */
#if defined(_MSC_VER) && !defined(__clang__)
#pragma warning(push, 0)
#pragma warning(disable : 4005 4018 4101 4146 4189 4244 4267 4305 4334 4389 4456 4457 4554 4701 4703 4996)
#elif defined(__clang__)
#pragma clang diagnostic ignored "-Wunknown-warning-option"
#pragma clang diagnostic ignored "-Wunused-function"
#pragma clang diagnostic ignored "-Wunused-variable"
#pragma clang diagnostic ignored "-Wunused-but-set-variable"
#pragma clang diagnostic ignored "-Wunused-parameter"
#pragma clang diagnostic ignored "-Wsign-compare"
#pragma clang diagnostic ignored "-Wmissing-field-initializers"
#pragma clang diagnostic ignored "-Wmissing-braces"
#pragma clang diagnostic ignored "-Wparentheses"
#pragma clang diagnostic ignored "-Wmisleading-indentation"
#pragma clang diagnostic ignored "-Wkeyword-macro"
#pragma clang diagnostic ignored "-Wundef"
#pragma clang diagnostic ignored "-Wshift-negative-value"
#elif defined(__GNUC__)
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-variable"
#pragma GCC diagnostic ignored "-Wunused-but-set-variable"
#pragma GCC diagnostic ignored "-Wunused-parameter"
#pragma GCC diagnostic ignored "-Wsign-compare"
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#pragma GCC diagnostic ignored "-Wmissing-braces"
#pragma GCC diagnostic ignored "-Wparentheses"
#pragma GCC diagnostic ignored "-Wmisleading-indentation"
#pragma GCC diagnostic ignored "-Wundef"
#pragma GCC diagnostic ignored "-Wshift-negative-value"
#pragma GCC diagnostic ignored "-Wmaybe-uninitialized"
#endif

/*
 * Its small arithmetic is inline functions in headers, with no word of where the function itself is, which C since 1999 leaves to the linker to miss
 * where a compiler does not take one in: each file has its own. (After the system's headers, which use the word too.)
 */
#define __inline static __inline

/* Android's own: its log, and its word for what a function does not use. */
#define ALOGE(...) ((void)0)
#ifndef __unused
#define __unused
#endif

#endif
