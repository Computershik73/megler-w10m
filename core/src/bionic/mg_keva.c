/*
 * Keva, the store of settings of ByteDance's apps (TikTok, TikTok Lite, CapCut; libkeva.so), asked for a name.
 *
 * A store that an app's processes share is asked for a name it has not, or one whose place the asker does not know, by going
 * through all the names there are (Keva::VisitChunkFile with a KevaCheckOffsetVisitor), and the library makes a C++ string of
 * each to compare it and gives it back: some 600 instructions a name, a malloc and a free among them. TikTok Lite asks so
 * thousands of times as it starts, of stores of thousands of names. A thread of it took 40 % of one of a BlackBerry Leap's two
 * processors for minutes, and its main thread waited for the store's lock meanwhile (0.1.0.84's logs).
 *
 * Here the names are compared where they lie in the file. What the library does with a name it does for the one that is asked
 * for alone, and does it itself (Keva::ProcessChunk): the answer is the library's.
 *
 * What is read of its objects is as libkeva.so of TikTok Lite 48.2.2 has it (KevaMultiProcessChunkFile::Visit,
 * KevaBlockFile::GetBlockPointer, Keva::ProcessChunk):
 *
 *   Keva                 +36 its chunk file, +40 its block file, +48 a count of ProcessChunk's, 0 as a visit begins
 *   the chunk file       +0 its table of functions, +4 where its file is mapped, +8 the file's size, +24 its head,
 *                        +28 +32 +36 the chunks of 4, 8 and 12 bytes, +40 those of before, of any size one behind another
 *   its head             +20 how many words those of before take, +24 how many kinds of the others there are, +28... how many of each
 *   a chunk              a word: the highest bit where it is in use, four bits of its type, its name's block; and its value
 *   a name's block       a word: 0x01 for a string, its length; and the string
 *   the visitor          +0 its table of functions, +4 the name it looks for, +16 the place it has found
 *
 * A library that has it otherwise is not taken for this one: those functions of it are looked at first, instruction by
 * instruction but for where they jump (k_known), and any other libkeva.so goes its own way. Of a store each place is looked at
 * too before anything is read there, and the first answers, and one of a thousand after them, are held against the library's
 * own way: at the first that differs this is over for good, and the log says so. (The flags: no-keva-scan, the library's own way
 * alone; keva-check, each answer held against it.)
 *
 * On a PC under qemu a name that a store of 3000 has not took 2.5 ms and takes 0.33, and to put those 3000 there 5 s and 0.64.
 */
#include "mg_keva.h"
#include "mg_keva_scan.h"

#include "../ld/mg_ld.h"
#include "../mg_core.h"
#include "../host/mg_host.h"

#include <string.h>

#if MG_ARCH_ARM32

/* (A library is loaded once for each class loader that asks for it: an app's other processes have their own.) */
enum { LIBS = 8, FIRST = 64, EVERY = 1024 };
static keva_lib g_libs[LIBS];
static volatile i32 g_nlibs, g_over, g_asked;
static volatile u32 g_names_low, g_names_high;
static bool g_own, g_each;

#define VISIT "_ZN4keva4Keva14VisitChunkFileEPNS_11KevaVisitorEb"

/* The functions of the library that say how its objects are, so many bytes of each, and their sums (sum). */
static const struct { const char *name; u32 size, sum; } k_known[] = {
    { "_ZN4keva25KevaMultiProcessChunkFile5VisitENSt6__ndk18functionIFbxPNS_9KevaChunkERbEEE", 248, 0x014C9E77u },
    { VISIT, 88, 0xE3A28CB5u },
    { "_ZN4keva22KevaCheckOffsetVisitor17CheckAndSetOffsetERKNSt6__ndk112basic_stringIcNS1_11char_traitsIcEENS1_9allocatorIcEEEEx", 42, 0x9EB75A87u },
    { "_ZN4keva22KevaCheckOffsetVisitorC1ERKNSt6__ndk112basic_stringIcNS1_11char_traitsIcEENS1_9allocatorIcEEEE", 32, 0xF3DAB3E5u },
    { "_ZN4keva13KevaBlockFile15GetBlockPointerEjbb", 292, 0x27829ED9u },
};

/* Thumb code summed (FNV-1a over its halfwords), where a branch goes left out: that is another place in each build of the same code. */
static u32 sum(const u16 *p, u32 size)
{
    u32 x = 0x811C9DC5u, i;
    for (i = 0; i < size / 2; i++) {
        u32 h = p[i];
        if (h >= 0xE800u && i + 1 < size / 2) {
            u32 g = p[++i];
            if (h >= 0xF000u && h < 0xF800u && (g & 0x8000u)) h &= 0xF800u, g &= 0xD000u;
            x = (x ^ h) * 0x01000193u;
            h = g;
        }
        x = (x ^ h) * 0x01000193u;
    }
    return x;
}

static void names(u32 n)
{
    const u32 now = (u32)mg_atomic_add((volatile i32 *)&g_names_low, (i32)n);
    if (now < n) mg_atomic_add((volatile i32 *)&g_names_high, 1);
}

void mg_keva_count(unsigned *asked, unsigned long long *n)
{
    *asked = (unsigned)g_asked;
    *n = (unsigned long long)g_names_high << 32 | g_names_low;
}

/* Keva::VisitChunkFile(KevaVisitor *, bool), as each caller in the library has it now. */
static void visit(u8 *keva, u8 *visitor, int mark)
{
    const keva_lib *k = NULL;
    const mg_addr table = *(const mg_addr *)visitor;
    u32 looked;
    i32 i, asked;
    for (i = 0; i < g_nlibs && !k; i++) if (table == g_libs[i].seeker) k = &g_libs[i];
    if (k && !(mark & 0xFF) && !g_own && !g_over && keva_seek(k, keva, visitor, &looked)) {
        i64 *const place = (i64 *)(visitor + 16), here = *place;
        asked = mg_atomic_add(&g_asked, 1);
        names(looked);
        if (asked <= FIRST || asked % EVERY == 0 || g_each) {
            *place = 0;
            k->visit(keva, visitor, 0);
            if (*place != here && !mg_atomic_xchg(&g_over, 1))
                mg_warn("keva: this libkeva.so keeps its stores in another way than is known here (a name found at %lld, by its own way at %lld): it goes through them itself from now on", (long long)here, (long long)*place);
        }
        if (asked == 1000 || asked == 10000 || asked == 100000 || asked == 1000000) {
            unsigned a;
            unsigned long long n;
            mg_keva_count(&a, &n);
            mg_info("keva: %u times a store was gone through for a name, %llu names in all", a, n);
        }
        return;
    }
    if (!k) {
        /* (Another visitor's: by the library its table of functions is in, one that is not known here among them.) */
        mg_lib *lib = mg_ld_lib_of((const void *)table);
        keva_visit_fn own;
        for (i = 0; i < g_nlibs && !k; i++) if (g_libs[i].lib == lib) k = &g_libs[i];
        if (!k) {
            own = lib ? (keva_visit_fn)mg_ld_sym(lib, VISIT) : NULL;
            if (own) own(keva, visitor, mark);
            return;
        }
    }
    k->visit(keva, visitor, mark);
}

void mg_keva_meets(mg_lib *lib)
{
    static bool begun;
    keva_lib *k = &g_libs[g_nlibs];
    mg_addr shared, seeker;
    int i;
    if (g_nlibs >= LIBS) return;
    if (!begun) {
        g_own = mg_flag("no-keva-scan");
        g_each = mg_flag("keva-check");
    }
    if (g_own) return;
    for (i = 0; i < (int)MG_COUNT(k_known); i++) {
        const mg_addr at = (mg_addr)mg_ld_sym(lib, k_known[i].name);
        const u32 is = (at & 1) ? sum((const u16 *)(at - 1), k_known[i].size) : 0;
        if (is == k_known[i].sum) continue;
        mg_info("keva: this libkeva.so is another than the one known here (%s: %08x): it goes through its stores itself", at ? k_known[i].name : "a function of it is not there", (unsigned)is);
        return;
    }
    k->lib = lib;
    k->visit = (keva_visit_fn)mg_ld_sym(lib, VISIT);
    k->chunk = (keva_chunk_fn)mg_ld_sym(lib, "_ZN4keva4Keva12ProcessChunkEPNS_11KevaVisitorExPNS_9KevaChunkEbRb");
    k->block = (keva_block_fn)mg_ld_sym(lib, "_ZN4keva13KevaBlockFile15GetBlockPointerEjbb");
    shared = (mg_addr)mg_ld_sym(lib, "_ZTVN4keva25KevaMultiProcessChunkFileE");
    seeker = (mg_addr)mg_ld_sym(lib, "_ZTVN4keva22KevaCheckOffsetVisitorE");
    if (!k->visit || !k->chunk || !k->block || !shared || !seeker) return;
    /* (An object has the address of its class' first function, behind two words.) */
    k->shared = shared + 8;
    k->seeker = seeker + 8;
    g_nlibs++;
    if (!begun) mg_ld_interpose(VISIT, (void *)visit);
    begun = true;
}

#else

void mg_keva_meets(mg_lib *lib) { (void)lib; }
void mg_keva_count(unsigned *asked, unsigned long long *names) { *asked = 0; *names = 0; }

#endif
