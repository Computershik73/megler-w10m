/*
 * The process's heap on BlackBerry 10 (mg_heap_qnx.c): what is asked of it besides malloc and free. QNX alone.
 */
#ifndef MG_HEAP_QNX_H
#define MG_HEAP_QNX_H

#include "../mg_base.h"

typedef struct mg_heap_state {
    u32 chunks;                        /* of 4 MB of addresses */
    u64 used, kept;                    /* bytes: in pages with blocks in them; in free pages not given back to the system */
    u64 given_back, refused;           /* and given back so far; and what the system would not have back */
    u32 big;                           /* blocks of more than a megabyte, a mapping each */
    u64 big_bytes, big_kept_bytes;
    u32 twice, wild;                   /* blocks freed twice, and what was freed and is none */
    bool libc;                         /* the C library's heap is used instead */
    u32 foreign;                       /* blocks given on to the C library's free, the last of them and the code that freed it */
    const void *foreign_p, *foreign_from;
} mg_heap_state;
void mg_heap_counts(mg_heap_state *s);

/*
 * Half of what has lain unused since it was called last goes back to the system (every ten seconds or so); `all`: whatever
 * does (the app is out of sight). May take milliseconds, and keeps nobody waiting meanwhile.
 */
void mg_heap_tidy(bool all);

/* The bytes of the block at p, 0: not one of this heap's. */
size_t mg_heap_block_size(const void *p);

/* For the tests: NULL if everything in it fits together, or what does not. */
const char *mg_heap_check(void);
#endif
