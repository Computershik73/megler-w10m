/* The rest of libc and libm (core/src/bionic/mg_libc_more.c and what goes with it), called as an app's code calls them; the number of checks that failed. */
#ifndef MG_LIBC_MORE_TESTS_H
#define MG_LIBC_MORE_TESTS_H

#include "mg_net_tests.h"

int mg_libc_more_tests_run(const char *scratch, mg_test_sink sink, void *user, int *checks);

#endif
