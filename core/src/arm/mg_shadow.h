/*
 * Pages of a library's code that keep every byte as the file has it and are run from a translation of them (mg_shadow.c),
 * where the library sums its own code and no hardware breakpoint stops a thread (arm/mg_patch.c, "libraries left as the
 * file has them").
 */
#ifndef MG_SHADOW_H
#define MG_SHADOW_H

#include "../mg_base.h"
#include "../host/mg_host.h"

#if MG_ARCH_ARM32
/* Whether this host can: memory both written and run, a page read and not run, a fault told as a fetch (the flag no-shadow-code: not). */
bool mg_shadow_can(void);
/*
 * The pages of [at, at + size), in the executable segment [seg, seg + seg_size) of a library being loaded, are to be run from
 * their translation: noted. False when it cannot be (too many, no memory). They may be run as they are until
 * mg_shadow_protect.
 */
bool mg_shadow_add(const u8 *at, size_t size, const u8 *seg, size_t seg_size);
/* The noted pages among [p, p + size), which was just made executable, made readable alone; how many pages that was. */
u32 mg_shadow_protect(const u8 *p, size_t size);
/* Pages in [p, p + size) are to be written, or their library is unloaded (`forget`): what was translated of them is dropped. */
void mg_shadow_drop(const u8 *p, size_t size, bool forget);
/* (For mg_ld_fork_locks.) */
struct mg_lock *mg_shadow_fork_lock(void);
/*
 * A fault: a fetch from such a page, or a trap of the translation's own. True when the thread goes on (f's registers say
 * where). False for any other fault; one at an instruction of the translation has its pc made the library's.
 */
bool mg_shadow_fault(mg_fault *f);
/* Whether `pc` is a system call in the translation: *target is where the thread goes on after it. */
bool mg_shadow_svc_target(mg_addr pc, mg_addr *target);
/* The library's address of the instruction at `pc` in the translation; any other `pc` as it is. */
mg_addr mg_shadow_pc(mg_addr pc);

typedef struct mg_shadow_stats {
    u32 pages;             /* run from their translation */
    u32 blocks, bytes;     /* the blocks made, and their code */
    u32 fetches;           /* fetch faults: how often a thread came to one of the pages */
    u32 links, done;       /* exits led to their block; instructions done in their place by the fault handler */
} mg_shadow_stats;
void mg_shadow_get_stats(mg_shadow_stats *out);
/* The places the pages are come to most, by their fetch faults, to the log (the flag shadow-stats). */
void mg_shadow_report(void);
#endif

#endif
