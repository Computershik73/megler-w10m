/* The Android ELF imports these Windows helpers even in packaged builds. */
#define MG_ELF_HOST 1
#include "host/win32/mg_tests_ask.c"
