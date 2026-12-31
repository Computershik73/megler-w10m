/*
 * How libopus' files are compiled here (mg_opus.h): included first by each mg_opus_lib_*.c, which compiles one of them,
 * and by nothing else.
 *
 * In whole numbers (FIXED_POINT), as Android builds it for a phone's processor: every step is 16 and 32 bits wide, and
 * the 16-bit samples come out of the decoder as they are, where the build with floating point needs 46 KB more of the
 * app's thread's stack to turn a packet's into them. Plain C on every processor, none of its assembly or intrinsics. Its
 * temporary arrays are on the stack (alloca), which every compiler here has; MSVC has no arrays of a length worked out
 * as it runs. Neither ENABLE_ASSERTIONS nor ENABLE_HARDENING: both end the process where something is not as libopus
 * expects it.
 */
#ifndef MG_OPUS_CONFIG_H
#define MG_OPUS_CONFIG_H

#define OPUS_BUILD 1
#define FIXED_POINT 1
#define DISABLE_FLOAT_API 1
#define USE_ALLOCA 1
#ifndef _WIN32
#define HAVE_ALLOCA_H 1
#endif
#if defined(__GNUC__) || defined(__clang__)
/* (Not called in this build; float_cast.h warns in each file that includes it where they are not said to be there.) */
#define HAVE_LRINTF 1
#define HAVE_LRINT 1
#endif
#define PACKAGE_VERSION "1.5.2"
/* (The core's own: an app's library with a libopus of its own never finds this one's functions.) */
#define OPUS_EXPORT

/* Somebody else's code, with warnings of its own at the levels this core is built at. */
#if defined(_MSC_VER) && !defined(__clang__)
#pragma warning(push, 0)
#pragma warning(disable : 4244 4267 4305 4146 4018 4389 4334 4554 4701 4703 4996)
#elif defined(__clang__)
#pragma clang diagnostic ignored "-Wunknown-warning-option"
#pragma clang diagnostic ignored "-Wunused-function"
#pragma clang diagnostic ignored "-Wunused-variable"
#pragma clang diagnostic ignored "-Wunused-but-set-variable"
#pragma clang diagnostic ignored "-Wunused-parameter"
#pragma clang diagnostic ignored "-Wsign-compare"
#pragma clang diagnostic ignored "-Wmissing-field-initializers"
#pragma clang diagnostic ignored "-Wimplicit-fallthrough"
#pragma clang diagnostic ignored "-Wtype-limits"
#pragma clang diagnostic ignored "-Wshift-negative-value"
#pragma clang diagnostic ignored "-Wparentheses"
#pragma clang diagnostic ignored "-Wunused-const-variable"
#elif defined(__GNUC__)
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-variable"
#pragma GCC diagnostic ignored "-Wunused-but-set-variable"
#pragma GCC diagnostic ignored "-Wunused-parameter"
#pragma GCC diagnostic ignored "-Wsign-compare"
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wtype-limits"
#pragma GCC diagnostic ignored "-Wshift-negative-value"
#pragma GCC diagnostic ignored "-Wparentheses"
#pragma GCC diagnostic ignored "-Wmaybe-uninitialized"
#pragma GCC diagnostic ignored "-Wunused-const-variable"
#pragma GCC diagnostic ignored "-Wstringop-overflow"
#pragma GCC diagnostic ignored "-Wstringop-overread"
#pragma GCC diagnostic ignored "-Warray-bounds"
#endif

#endif
