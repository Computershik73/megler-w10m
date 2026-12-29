/* The tests of iOS's malloc packed (host/darwin/mg_darwin_malloc.c); nothing elsewhere. */
#ifndef MG_DARWIN_MALLOC_TESTS_H
#define MG_DARWIN_MALLOC_TESTS_H

#include "mg_tests.h"

/* Before mg_darwin_malloc_pack: blocks of the zone's own kept, to be given back after it; and what it needs for a pattern of blocks. */
void mg_darwin_malloc_tests_before(void);
int mg_darwin_malloc_tests_run(mg_test_sink sink, void *user, int *checks);

#endif
