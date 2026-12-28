/* The tests of BlackBerry 10's own heap (mg_heap_tests.c). */
#ifndef MG_HEAP_TESTS_H
#define MG_HEAP_TESTS_H

#include "mg_tests.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Returns the number of failed checks and adds the number made to *checks. On 32-bit ARM; elsewhere there is nothing to check. */
int mg_heap_tests_run(mg_test_sink sink, void *user, int *checks);

#ifdef __cplusplus
}
#endif

#endif
