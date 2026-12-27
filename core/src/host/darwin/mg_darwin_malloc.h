/*
 * iOS's malloc packed (mg_darwin_malloc.c). Plain C for the shell's Objective-C and the core's tests alike: pointers and
 * 32-bit words alone, which both calling conventions pass the same way.
 */
#ifndef MG_DARWIN_MALLOC_H
#define MG_DARWIN_MALLOC_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/*
 * The process's malloc made to pack its blocks from now on, once, as early as main() is: every malloc, calloc, realloc and
 * free of the process, iOS's libraries' too. With `sites` the callers of the blocks that live are kept (mg_darwin_malloc_sites).
 * False where the zone could not be changed (it goes on as it was).
 */
bool mg_darwin_malloc_pack(bool sites);
/* And the zones iOS's libraries have made for themselves since (OpenGL's, the graphics driver's): cheap where there is no new one. */
void mg_darwin_malloc_pack_more(void);
/* What it holds: the bytes in blocks, the blocks, and the bytes of addresses it has taken for them; zeros where not packed. */
void mg_darwin_malloc_held(uint32_t *in_blocks, uint32_t *blocks, uint32_t *taken);
/* The callers whose blocks hold the most, a line each, the most first, `n` at most (nothing without `sites`). */
void mg_darwin_malloc_sites(void (*say)(const char *line), int n);
/* Every malloc zone of the process, a line each: its name, its bytes in blocks, and the addresses its regions have. */
void mg_darwin_malloc_zones(void (*say)(const char *line));
/* Its free room at the ends given back to the system. */
void mg_darwin_malloc_trim(void);
/* The addresses of ART's boot image held, what of them is free; and what of [p, p + size) is still held so given back, for who maps there now. */
void mg_darwin_image_hold(void);
void mg_darwin_image_hold_give(const void *p, uint32_t size);

#ifdef __cplusplus
}
#endif

#endif
