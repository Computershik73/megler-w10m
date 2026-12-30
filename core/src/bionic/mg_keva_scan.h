/*
 * A shared store of Keva's gone through for a name (mg_keva.c, which says what its objects are): apart, for the tests, which have stores of their own making and no libkeva.so.
 */
#ifndef MG_KEVA_SCAN_H
#define MG_KEVA_SCAN_H

#include "../mg_base.h"

#include <string.h>

#if MG_ARCH_ARM32

typedef void (*keva_visit_fn)(u8 *keva, u8 *visitor, int mark);
typedef int (*keva_chunk_fn)(u8 *keva, u8 *visitor, i64 offset, u32 *chunk, int mark, u8 *stop);
typedef u32 *(*keva_block_fn)(u8 *blocks, u32 index, int looked_at, int quietly);

typedef struct keva_lib {
    const void *lib;                   /* the mg_lib */
    keva_visit_fn visit;
    keva_chunk_fn chunk;
    keva_block_fn block;
    mg_addr shared, seeker;            /* the tables of functions of a shared store's chunk file, and of the visitor that looks for a name */
} keva_lib;

/* A chunk that is in use: true, the visitor has what it looks for. */
static inline bool keva_one(const keva_lib *k, u8 *keva, u8 *visitor, u8 *blocks, u32 *chunk, mg_addr lo, const u8 *name, u32 len)
{
    const u32 *b = k->block(blocks, *chunk & 0xFFFFFFu, 1, 1);
    u8 stop = 0;
    if (b && (b[0] & 0x0F000000u) == 0x01000000u && ((b[0] & 0xFFFFFFu) != len || memcmp(b + 1, name, len))) return false;
    k->chunk(keva, visitor, (i64)(i32)((mg_addr)chunk - lo), chunk, 0, &stop);
    return stop != 0;
}

enum { KEVA_KINDS = 3 };

/* The store gone through for the visitor's name, *looked names of it. False: it is none that is known here, and nothing was done. */
static inline bool keva_seek(const keva_lib *k, u8 *keva, u8 *visitor, u32 *looked)
{
    static const u8 k_words[16] = { 1, 2, 1, 3, 2, 3, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1 };     /* a chunk's of before, by its type */
    u32 *const chunks = *(u32 **)(keva + 36);
    u8 *const blocks = *(u8 **)(keva + 40), *const text = visitor + 4;
    const u32 *head;
    const u8 *name;
    mg_addr lo;
    u32 size, kinds, len, i, d;
    bool found = false;
    if (!chunks || !blocks || ((mg_addr)chunks & 3) || chunks[0] != k->shared) return false;
    lo = chunks[1];
    size = chunks[2];
    head = (const u32 *)chunks[6];
#define WITHIN(p, n) ((mg_addr)(p) >= lo && (mg_addr)(p) - lo <= size && (n) <= size - ((mg_addr)(p) - lo) && !((mg_addr)(p) & 3))
    if (!lo || !size || !WITHIN(head, 28 + 4 * KEVA_KINDS)) return false;
    kinds = head[6];
    if (kinds > KEVA_KINDS) return false;
    for (d = 0; d < kinds; d++)
        if (head[7 + d] && (head[7 + d] > size / (4 * (d + 1)) || !WITHIN(chunks[7 + d], head[7 + d] * 4 * (d + 1)))) return false;
    if (head[5] && (head[5] > size / 4 || !WITHIN(chunks[10], head[5] * 4))) return false;
#undef WITHIN
    /* (A string of libc++'s: short, in itself, or its length and where it is.) */
    if (text[0] & 1) {
        len = *(const u32 *)(text + 4);
        name = *(const u8 *const *)(text + 8);
    } else {
        len = text[0] >> 1;
        name = text + 1;
    }
    *looked = 0;
    *(u32 *)(keva + 48) = 0;
    for (d = 0; d < kinds && !found; d++) {
        u32 *p = (u32 *)chunks[7 + d];
        for (i = 0; i < head[7 + d] && !found; i++, p += d + 1)
            if (*p >> 31) ++*looked, found = keva_one(k, keva, visitor, blocks, p, lo, name, len);
    }
    for (i = 0; i < head[5] && !found; ) {
        u32 *p = (u32 *)chunks[10] + i;
        i += k_words[*p >> 24 & 15];
        if (*p >> 31) ++*looked, found = keva_one(k, keva, visitor, blocks, p, lo, name, len);
    }
    return true;
}

#endif

#endif
