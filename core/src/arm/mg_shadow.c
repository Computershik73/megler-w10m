/*
 * Code run from a translation of it, its own bytes left as the file has them.
 *
 * A library that sums its own code (arm/mg_patch.c, "libraries left as the file has them") has system calls that must be
 * this layer's and thread-pointer reads that must give the guest's, and no byte of it may change. On a phone with hardware
 * breakpoints that stop a thread, those sites take one each. BlackBerry 10's kernel has none, nor has qemu's Linux, and on
 * some phones of Windows they do not stop. There each page that holds such a site may be read and not run. A thread that
 * comes to it -- a call, a return, a branch, a jump -- faults at the fetch, and goes on in a translation of the code there:
 * the same instructions written elsewhere, but for those that name the pc, which are made to give what they gave where they
 * were. The system calls and thread-pointer reads are done as a patched library's are. The return address of a call is the
 * library's own, never the translation's, so an unwinder, a backtrace and code that looks at its caller see the library;
 * and what reads the library's code reads its file's bytes. It is what a processor of another kind would do with it (an
 * emulator, a binary translator), for the same reason: the code is for a system that is not this one.
 *
 * The translation is made a block at a time, as a thread first comes to one: straight-line code from there on, through the
 * branches not taken, to the first jump that is always taken, a call, or the end of the pages. Only what is come to is
 * translated. An instruction is never changed where it is, so code that jumps over bytes that are none (metasec's
 * anti-disassembly stubs have a false `svc 0` in each) is translated right whatever the bytes in between read as. Direct
 * branches between blocks are a trap the first time, a jump from then on. A jump or a return whose place is in a register
 * or on the stack looks it up in a table of the blocks that were come to by a fault (g_ways: eleven instructions, the
 * dispatcher at the translation's beginning) and goes where it says if it is not there: outside the pages, or to a fault,
 * after which it is there. A fault is 8 us on a Leap (probe/xnfault.c), a trap 2.3 us. DroidGuard's interpreter makes each
 * system call through a register, from one function of the page to another and back, 31,832 reads of its APK for each check:
 * three such faults each were one, from outside. The flag no-shadow-ways: each to the library's address, as before. So is a
 * jump to what one instruction gave, of a table's or a state machine's (a_goes, t_opened): AppsFlyer's libsdk_bc_lib.so is
 * one machine of 3004 states, and its load, its JNI_OnLoad and three calls of it were two million faults, and fewer than
 * 32,768 since. What still faults is a return from outside to a place that was not come to before, and one of two places
 * that share an entry of the table.
 *
 * What an instruction becomes:
 *
 *   ldr rX, [pc, #n]          the literal's value, by movw and movt (code is not written: the page's literals are constants)
 *   adr, mov rX, pc           the library's address, by movw and movt
 *   add rX, pc                the library's pc added, by up to four adds of an immediate that leave the flags alone
 *   bl, blx                   lr made the library's next instruction, then on to the place called
 *   b, cbz, bx pc             on to the place: one not among the pages by `ldr pc`, one that is by a trap made `ldr pc` once
 *                             its block is there
 *   svc #0                    a trap the fault handler makes the call at (mg_shadow_svc_target)
 *   mrc ..., c13, c0, 3       the guest's thread pointer, as at a patched site (mg_patch_tp_code)
 *   tbb, tbh, add pc, rX,     the same with a register of the translation's own in the pc's place, and on by the dispatcher
 *   ldr pc, [rX, ...]         (a_goes, t_opened)
 *   the rest of ARM's data    a trap, the instruction done by the fault handler (do_insn)
 *   processing with pc
 *   vldr dX, [pc, #n]         the same from a copy of the literal beside it
 *   bkpt, udf, anything else  a trap that is the library's own: the fault told at the library's address
 *   with the pc
 *   the rest                  as it is
 *
 * An instruction in an IT block stands alone in one of its own, or has a branch over it where its condition fails. Every
 * instruction's place is kept, so a fault in the translation (a null pointer that a handler of the app's is to see) is told
 * at the library's address, with the IT state the library's code has there; resumed there, the thread faults at the fetch
 * and is back in a block of its own.
 */
#include "mg_shadow.h"
#include "../mg_core.h"
#include "../ld/mg_ld_internal.h"

#if MG_ARCH_ARM32

enum {
    RANGES = 32,               /* runs of pages, all libraries' */
    CODE_SIZE = 4096 * 1024,   /* the translation's addresses; never given back, as a thread may be in it */
    BLOCKS = 48 * 1024,
    HASH = 8192,               /* a power of two */
    PLACES = 768 * 1024,
    STEP = 128 * 1024,         /* the three are addresses alone at first: so much of one is made memory at a time, as it is needed */
    INSNS = 48,                /* of the library's instructions in one block, at most (more only to the end of an IT block) */
    MARGIN = 96                /* more than one instruction becomes */
};

/* (A full barrier; the builtin is gcc's and clang's, not Microsoft's compiler's.) */
static volatile i32 g_fence;
static void fence(void) { mg_atomic_add(&g_fence, 0); }

/* The translation's own traps: an undefined instruction each, its number the handler's. */
enum { TRAP_EXIT = 0xE1, TRAP_SVC = 0xE2, TRAP_DO = 0xE3, TRAP_GUEST = 0xE4 };
#define T_TRAP(n) (0xDE00u | (u32)(n))
#define A_TRAP(n) (0xE7F000F0u | (((u32)(n) & 0xF0u) << 4) | ((u32)(n) & 0xFu))
#define T_NOP 0xBF00u

typedef struct sh_range {
    mg_addr lo, hi;            /* the pages */
    mg_addr text_lo, text_hi;  /* the segment they are in: what the translator may read */
} sh_range;

typedef struct sh_block {
    mg_addr from;              /* the library's address, its lowest bit the instruction set; 0: dropped */
    u32 code, size;            /* where in the translation */
    u32 places, nplaces;
    i32 next;                  /* in its hash's list, -1 the end */
    u32 hits;                  /* fetch faults that came to it */
    u8 it;                     /* the IT state it starts in: 0 but where a thread was resumed inside an IT block */
} sh_block;

/* One instruction of the library's: where it is in its block's code and in the library's, from the block's start. */
typedef struct sh_place {
    u16 code;
    u8 from;                   /* in halfwords; with OPEN: a load that stands for one that wrote the pc (opened) */
    u8 it;                     /* the IT state the library's has there */
} sh_place;
enum { OPEN = 0x80 };
typedef char sh_from_fits[2 * (INSNS + 4) < OPEN ? 1 : -1];

static sh_range g_ranges[RANGES];
static volatile i32 g_nranges;
static u8 *g_code;
static u32 g_used;
static u32 g_there[3];                         /* how much of the code, the blocks and the places is memory (STEP) */
static sh_block *g_blocks;
static volatile i32 g_nblocks;
static sh_place *g_places;
static u32 g_nplaces;
static i32 *g_hash;
static mg_lock g_lock = MG_LOCK_INIT;
static mg_shadow_stats g_stats;
static u32 *g_links;                           /* a bit for each word of the translation that is a jump to a block of it (exit_to, linked) */
/* Where the library's addresses that were come to by a fault are in the translation: the address in the low word, the place in the high one, both with their Thumb bit; 0: none. Read
   by the dispatcher in one (ldrexd), written in one, by the number of the address' halfword. */
enum { WAYS = 32768 };                         /* (the dispatcher's ubfx has it) */
static volatile i64 *g_ways;
static bool g_full_said, g_told;               /* (told: the flag shadow-stats) */

/* ---------------------------------------------------------------- the pages */

static const sh_range *range_of(mg_addr a)
{
    i32 i, n = g_nranges;
    for (i = 0; i < n; i++)
        if (a >= g_ranges[i].lo && a < g_ranges[i].hi) return &g_ranges[i];
    return NULL;
}

/* An instruction there cannot be fetched whole. */
static bool shut(mg_addr pc, u32 size) { return range_of(pc) || range_of(pc + size - 1); }

static bool in_translation(mg_addr pc) { return g_code && pc >= (mg_addr)g_code && pc < (mg_addr)g_code + g_used; }

static void way_put(volatile i64 *way, i64 now)
{
    i64 was = *way, seen;
    while ((seen = mg_atomic_cas64(way, was, now)) != was) was = seen;
}

/* The jump at `at`, whose word behind it says where to, goes to a block of the translation. */
static void linked(mg_addr at)
{
    const u32 word = (u32)(at - (mg_addr)g_code) / 4;
    g_links[word / 32] |= 1u << (word & 31);
}

static void way_add(mg_addr from, mg_addr to)
{
    if (g_ways) way_put(&g_ways[from >> 1 & (WAYS - 1)], (i64)((u64)(u32)to << 32 | (u32)from));
}

/* ------------------------------------------------------------- the blocks */

static u32 hash_of(mg_addr from) { return (u32)((from >> 1) ^ (from >> 12)) & (HASH - 1); }

static sh_block *block_find(mg_addr from, u32 it)
{
    i32 i;
    for (i = g_hash[hash_of(from)]; i >= 0; i = g_blocks[i].next)
        if (g_blocks[i].from == from && g_blocks[i].it == it) return &g_blocks[i];
    return NULL;
}

/* The block the instruction at `pc` in the translation is of: they are in the order of their code. */
static const sh_block *block_at(mg_addr pc)
{
    u32 at = (u32)(pc - (mg_addr)g_code);
    i32 lo = 0, hi = g_nblocks;
    while (lo < hi) {
        i32 mid = lo + (hi - lo) / 2;
        if (g_blocks[mid].code + g_blocks[mid].size <= at) lo = mid + 1;
        else hi = mid;
    }
    return lo < g_nblocks && at >= g_blocks[lo].code ? &g_blocks[lo] : NULL;
}

/* The library's instruction at `pc` in the translation, the last that starts there or before; its IT state in *it, and OPENED where it is a load of `opened`'s. */
enum { OPENED = 0x100 };
static mg_addr place_of(mg_addr pc, u32 *it)
{
    const sh_block *b = block_at(pc);
    u32 lo, hi, at;
    *it = 0;
    if (!b || !b->nplaces) return 0;
    at = (u32)(pc - (mg_addr)g_code) - b->code;
    lo = b->places;
    hi = b->places + b->nplaces;
    while (hi - lo > 1) {
        u32 mid = lo + (hi - lo) / 2;
        if (g_places[mid].code <= at) lo = mid;
        else hi = mid;
    }
    *it = g_places[lo].it | (g_places[lo].from & OPEN ? OPENED : 0);
    return (b->from & ~(mg_addr)1) + 2u * (g_places[lo].from & ~(u32)OPEN);
}

/* ------------------------------------------------------------- the writer */

typedef struct sh_state {
    const sh_range *r;
    mg_addr first, pc;         /* the block's first instruction in the library, and the one being translated */
    u8 *start, *at, *end;
    u32 it, nplaces;
    bool thumb;
} sh_state;

static bool readable(const sh_state *s, mg_addr a, u32 size) { return a >= s->r->text_lo && a + size <= s->r->text_hi && a + size > a; }

static void place(sh_state *s)
{
    sh_place *p;
    if (g_nplaces + s->nplaces >= PLACES) return;      /* (translate looks for room before each block) */
    p = &g_places[g_nplaces + s->nplaces++];
    p->code = (u16)(s->at - s->start);
    p->from = (u8)((s->pc - s->first) / 2);
    p->it = (u8)s->it;
}

static void place_open(sh_state *s)
{
    const u32 was = s->nplaces;
    place(s);
    if (s->nplaces != was) g_places[g_nplaces + was].from |= OPEN;
}

static void t_put(sh_state *s, u32 h)
{
    mg_wr16(s->at, (u16)h);
    s->at += 2;
}

static void t_put2(sh_state *s, u32 h1, u32 h2)
{
    t_put(s, h1);
    t_put(s, h2);
}

static void put(sh_state *s, u32 w)
{
    mg_wr32(s->at, w);
    s->at += 4;
}

/* Thumb: rd = v, by movw and, where it has a high half, movt. No flag changes. */
static void t_const(sh_state *s, u32 rd, u32 v)
{
    u32 lo = v & 0xFFFF, hi = v >> 16;
    t_put2(s, 0xF240u | (lo >> 1 & 0x400) | lo >> 12, (lo << 4 & 0x7000) | rd << 8 | (lo & 0xFF));
    if (hi) t_put2(s, 0xF2C0u | (hi >> 1 & 0x400) | hi >> 12, (hi << 4 & 0x7000) | rd << 8 | (hi & 0xFF));
}

static void a_const(sh_state *s, u32 cond, u32 rd, u32 v)
{
    u32 lo = v & 0xFFFF, hi = v >> 16;
    put(s, cond << 28 | 0x03000000u | lo >> 12 << 16 | rd << 12 | (lo & 0xFFF));
    if (hi) put(s, cond << 28 | 0x03400000u | hi >> 12 << 16 | rd << 12 | (hi & 0xFFF));
}

/* The highest eight bits of k from its highest set bit on, at a shift that is a multiple of `step` (1 or 2): the shift. */
static u32 chunk_at(u32 k, u32 step)
{
    u32 h = 31, at;
    while (h && !(k >> h)) h--;
    at = h > 7 ? h - 7 : 0;
    return (at + step - 1) & ~(step - 1);
}

static int chunks(u32 k, u32 step)
{
    int n = 0;
    while (k) {
        u32 at = chunk_at(k, step);
        k &= ~(0xFFu << at);
        n++;
    }
    return n;
}

/* Thumb: rd += k, by adds (or subtractions) of an immediate that leave the flags alone. */
static void t_add(sh_state *s, u32 rd, u32 k)
{
    bool sub = chunks(k, 1) > chunks(0u - k, 1);
    if (sub) k = 0u - k;
    while (k) {
        u32 at = chunk_at(k, 1), part = k & (0xFFu << at), b = part >> at, enc = at ? (32 - at) << 7 | (b & 0x7F) : b;
        t_put2(s, (sub ? 0xF1A0u : 0xF100u) | (enc >> 11 & 1) << 10 | rd, (enc >> 8 & 7) << 12 | rd << 8 | (enc & 0xFF));
        k -= part;
    }
}

/* ARM: rd = rn + k, the same way, under `cond`. */
static void a_add(sh_state *s, u32 cond, u32 rd, u32 rn, u32 k)
{
    bool sub = chunks(k, 2) > chunks(0u - k, 2);
    if (sub) k = 0u - k;
    if (!k) put(s, cond << 28 | 0x01A00000u | rd << 12 | rn);
    while (k) {
        u32 at = chunk_at(k, 2), part = k & (0xFFu << at);
        put(s, cond << 28 | (sub ? 0x02400000u : 0x02800000u) | rn << 16 | rd << 12 | ((32 - at) / 2 & 15) << 8 | part >> at);
        k -= part;
        rn = rd;
    }
}

/* What the translation goes on with at `to` in the library: its block where it is there already, `to` itself outside the pages, NULL a block to be made. */
static mg_addr direct(mg_addr to)
{
    const sh_block *b;
    mg_addr pc = to & ~(mg_addr)1;
    if (!range_of(pc)) return to;
    b = block_find(to, 0);
    return b ? (mg_addr)(g_code + b->code) | (to & 1) : 0;
}

/* On to `to` in the library: a jump, or the trap that is made one (TRAP_EXIT) when its block is. */
static void exit_to(sh_state *s, mg_addr to)
{
    mg_addr go = direct(to);
    if (s->thumb) {
        if ((mg_addr)s->at & 2) t_put(s, T_NOP);
        if (go) t_put2(s, 0xF8DF, 0xF000);             /* ldr.w pc, [pc, #0] */
        else t_put2(s, T_TRAP(TRAP_EXIT), T_NOP);
    } else {
        put(s, go ? 0xE51FF004u : A_TRAP(TRAP_EXIT));  /* ldr pc, [pc, #-4] */
    }
    if (go && go != to) linked((mg_addr)s->at - 4);
    put(s, (u32)(go ? go : to));
}

/* A trap that stands for the instruction being translated. */
static void trap(sh_state *s, u32 kind)
{
    place(s);
    if (s->thumb) t_put(s, T_TRAP(kind));
    else put(s, A_TRAP(kind));
}

/* A jump to where register `rm` says (not sp, not pc), or, with rm 16, to the word on the top of the stack, which is taken off: by the dispatcher, with that word on the stack and r0 to r3 and
   r12 below it, no register and no flag else than as it was. The instructions of the one being translated. */
static void jump(sh_state *s, u32 rm)
{
    if (s->thumb) {
        if (rm < 8) t_put(s, 0xB400u | 1u << rm);      /* push {rm} */
        else if (rm == 14) t_put(s, 0xB500u);
        else if (rm < 16) t_put2(s, 0xF84D, rm << 12 | 0x0D04);                        /* str.w rm, [sp, #-4]! */
        t_put2(s, 0xE92D, 0x100F);                     /* push.w {r0-r3, r12} */
        if ((mg_addr)s->at & 2) t_put(s, T_NOP);
        t_put2(s, 0xF8DF, 0xF000);                     /* ldr.w pc, [pc, #0] */
    } else {
        if (rm < 16) put(s, 0xE52D0004u | rm << 12);
        put(s, 0xE92D100Fu);
        put(s, 0xE51FF004u);
    }
    put(s, (u32)(mg_addr)g_code);
}

/* The dispatcher, ARM code: the word above r0 to r3 and r12 made the place in the translation where the table has it, and on to that word. */
static void dispatcher(void)
{
    sh_state s;
    memset(&s, 0, sizeof(s));
    s.at = s.start = g_code;
    put(&s, 0xE59D0014u);                              /* ldr r0, [sp, #20] */
    put(&s, 0xE10FC000u);                              /* mrs r12, cpsr */
    a_const(&s, 14, 1, (u32)(mg_addr)g_ways);
    put(&s, 0xE7EE20D0u);                              /* ubfx r2, r0, #1, #15 */
    put(&s, 0xE0811182u);                              /* add r1, r1, r2, lsl #3 */
    put(&s, 0xE1B12F9Fu);                              /* ldrexd r2, r3, [r1] */
    put(&s, 0xE1520000u);                              /* cmp r2, r0 */
    put(&s, 0x058D3014u);                              /* streq r3, [sp, #20] */
    put(&s, 0xE128F00Cu);                              /* msr cpsr_f, r12 */
    put(&s, 0xE8BD900Fu);                              /* pop {r0-r3, r12, pc} */
    g_used = (u32)(s.at - s.start);
    mg_icache_flush(g_code, g_used);
}

/*
 * A jump to what one instruction gave, which wrote it to the pc: `add pc, r1, r0` and `ldr pc, [r2, r3, lsl #2]` of a table's or of a state machine's, `tbb`. The instruction stands with a register
 * of ours in the pc's place, one that it does not name, whose own value is on the stack meanwhile, and the dispatcher goes on from there (AppsFlyer's libsdk_bc_lib.so is one machine of 3004 states: a
 * fault for each step of it before, a million and a half while it was loaded). Two words of the stack are taken: a load that faults is marked (place_open), and mg_shadow_fault gives both back.
 */
static u32 t_opened(sh_state *s, u32 a, u32 b)
{
    u32 t = 0;
    while (t == a || t == b) t++;
    t_put(s, 0xB082u);                                 /* sub sp, #8 */
    t_put(s, 0x9000u | t << 8);                        /* str t, [sp] */
    return t;
}

static void t_goes(sh_state *s, u32 t)
{
    t_put(s, 0x9001u | t << 8);                        /* str t, [sp, #4] */
    t_put(s, 0xBC00u | 1u << t);                       /* pop {t} */
    jump(s, 16);
}

/* A branch over what follows where `cond` fails; land() says where it goes. NULL: no condition. */
static u8 *over(sh_state *s, u32 cond)
{
    u8 *at = s->at;
    if (cond >= 14) return NULL;
    if (s->thumb) t_put(s, 0xD000u | (cond ^ 1) << 8);
    else put(s, 0x0A000000u | (cond ^ 1) << 28);
    return at;
}

static void land(sh_state *s, u8 *at)
{
    if (!at) return;
    if (s->thumb) mg_wr16(at, (u16)(mg_rd16(at) | ((u32)(s->at - (at + 4)) >> 1 & 0xFF)));
    else mg_wr32(at, mg_rd32(at) | ((u32)(s->at - (at + 8)) >> 2 & 0xFFFFFF));
}

/* ------------------------------------------------------------- Thumb */

static i32 sext(u32 v, int bits) { return (i32)(v << (32 - bits)) >> (32 - bits); }

/* The condition the instruction being translated is under: 14, none. */
static u32 t_cond(const sh_state *s) { return s->it ? s->it >> 4 : 14; }

/* As it is, in an IT of its own where it is in one. */
static void t_same(sh_state *s, u32 h1, u32 h2, bool wide)
{
    if (s->it) t_put(s, 0xBF08u | (s->it & 0xF0));
    place(s);
    t_put(s, h1);
    if (wide) t_put(s, h2);
}

/* A load of a literal that is not to be read as a constant (a floating-point register's): from a copy of it beside. */
static void t_vldr(sh_state *s, u32 h1, u32 h2, mg_addr lit)
{
    u32 n = (h2 & 0x0F00) == 0x0B00 ? 8 : 4, i;
    if (!((mg_addr)s->at & 2)) t_put(s, T_NOP);
    t_put(s, 0xE000u | (n - 2) / 2);                   /* over it */
    for (i = 0; i < n; i += 4) put(s, mg_rd32((const void *)(lit + i)));
    place(s);
    t_put2(s, h1 & ~0x80u, (h2 & 0xFF00) | (n + 4) / 4);
}

/* One of 16 bits. True: the block ends with it. */
static bool t16(sh_state *s, u32 h)
{
    const mg_addr pc = s->pc, base = (pc + 4) & ~(mg_addr)3;
    const u32 cond = t_cond(s);
    const bool always = cond >= 14;
    u8 *o;
    if ((h & 0xFC00) == 0x4400) {
        const u32 rm = h >> 3 & 15, rd = (h & 7) | (h >> 4 & 8);
        switch (h >> 8 & 3) {
        case 0:                                        /* add rd, rm */
            if (rd == 15 && g_ways && rm != 13 && rm != 15) {
                u32 t;
                o = over(s, cond);
                place(s);
                t = t_opened(s, rm, rm);
                t_const(s, t, (u32)pc + 4);
                t_put(s, 0x4400u | rm << 3 | t);       /* add t, rm */
                t_put2(s, 0xF040u | t, t << 8 | 1);    /* orr.w t, t, #1 */
                t_goes(s, t);
                land(s, o);
                return always;
            }
            if (rd == 15 || (rm == 15 && rd == 13)) {
                o = over(s, cond);
                trap(s, rd == 15 ? TRAP_DO : TRAP_GUEST);
                land(s, o);
                return always;
            }
            if (rm != 15) break;
            o = over(s, cond);
            t_add(s, rd, (u32)pc + 4);
            land(s, o);
            return false;
        case 2:                                        /* mov rd, rm */
            if (rm == 15) {
                o = over(s, cond);
                if (rd == 15) exit_to(s, (pc + 4) | 1);
                else if (rd == 13) trap(s, TRAP_GUEST);
                else t_const(s, rd, (u32)pc + 4);
                land(s, o);
                return always && (rd == 15 || rd == 13);
            }
            if (rd != 15) break;
            if (g_ways && rm != 13) {                  /* a jump, in Thumb code whatever the lowest bit */
                u32 t;
                o = over(s, cond);
                place(s);
                t = t_opened(s, rm, rm);
                t_put2(s, 0xF040u | rm, t << 8 | 1);   /* orr.w t, rm, #1 */
                t_goes(s, t);
                land(s, o);
                return always;
            }
            t_same(s, h, 0, false);                    /* a jump to the library's address */
            return always;
        case 3:                                        /* bx rm, blx rm */
            o = NULL;
            if (h & 0x80) {
                o = over(s, cond);
                if (rm == 14 || rm == 15) {
                    trap(s, rm == 14 ? TRAP_DO : TRAP_GUEST);
                } else {
                    t_const(s, 14, (u32)(pc + 2) | 1);
                    place(s);
                    if (g_ways && rm != 13) jump(s, rm);
                    else t_put(s, 0x4700u | rm << 3);
                }
            } else if (g_ways && rm < 15 && rm != 13) {
                o = over(s, cond);
                place(s);
                jump(s, rm);
            } else if (rm == 15) {
                o = over(s, cond);
                exit_to(s, base);                      /* to ARM code */
            } else {
                t_same(s, h, 0, false);
            }
            land(s, o);
            return always;
        default: break;                                /* cmp */
        }
    } else if ((h & 0xF800) == 0x4800) {               /* ldr rd, [pc, #n] */
        const mg_addr lit = base + 4 * (h & 0xFF);
        o = over(s, cond);
        if (readable(s, lit, 4)) t_const(s, h >> 8 & 7, mg_rd32((const void *)lit));
        else trap(s, TRAP_GUEST);
        land(s, o);
        return false;
    } else if ((h & 0xF800) == 0xA000) {               /* adr */
        o = over(s, cond);
        t_const(s, h >> 8 & 7, (u32)base + 4 * (h & 0xFF));
        land(s, o);
        return false;
    } else if ((h & 0xF000) == 0xD000) {
        const u32 c = h >> 8 & 15;
        if (c < 14) {                                  /* b<c> */
            o = over(s, c);
            exit_to(s, (pc + 4 + (mg_addr)(2 * sext(h & 0xFF, 8))) | 1);
            land(s, o);
            return false;
        }
        o = over(s, cond);
        trap(s, c == 15 && !(h & 0xFF) ? TRAP_SVC : TRAP_GUEST);
        land(s, o);
        return false;
    } else if ((h & 0xF800) == 0xE000) {               /* b */
        o = over(s, cond);
        exit_to(s, (pc + 4 + (mg_addr)(2 * sext(h & 0x7FF, 11))) | 1);
        land(s, o);
        return always;
    } else if ((h & 0xF500) == 0xB100) {               /* cbz, cbnz: the other one, over the way out */
        u32 n;
        o = s->at;
        t_put(s, (h & 0xFD07) ^ 0x0800);
        exit_to(s, (pc + 4 + ((h >> 9 & 1) << 6 | (h >> 3 & 31) << 1)) | 1);
        n = (u32)(s->at - (o + 4));
        mg_wr16(o, (u16)(mg_rd16(o) | (n >> 6 & 1) << 9 | (n >> 1 & 31) << 3));
        return false;
    } else if ((h & 0xFF00) == 0xBD00) {               /* pop {..., pc} */
        if (!g_ways) {
            t_same(s, h, 0, false);
            return always;
        }
        o = over(s, cond);
        place(s);
        if (h & 0xFF) t_put(s, 0xBC00u | (h & 0xFF));
        jump(s, 16);
        land(s, o);
        return always;
    } else if ((h & 0xFF00) == 0xBE00) {               /* bkpt: under no condition, in an IT block or not */
        trap(s, TRAP_GUEST);
        return true;
    }
    t_same(s, h, 0, false);
    return false;
}

/* One of 32 bits. */
static bool t32(sh_state *s, u32 h1, u32 h2)
{
    const mg_addr pc = s->pc, base = (pc + 4) & ~(mg_addr)3;
    const u32 cond = t_cond(s), rn = h1 & 15;
    const bool always = cond >= 14;
    u8 *o;
    if ((h1 & 0xF800) == 0xF000 && (h2 & 0x8000)) {
        const u32 sign = h1 >> 10 & 1, j1 = h2 >> 13 & 1, j2 = h2 >> 11 & 1;
        if (h2 & 0x5000) {                             /* b.w, bl, blx */
            const u32 i1 = (j1 ^ sign) ^ 1, i2 = (j2 ^ sign) ^ 1;
            const i32 off = sext(sign << 24 | i1 << 23 | i2 << 22 | (h1 & 0x3FF) << 12 | (h2 & 0x7FF) << 1, 25);
            o = over(s, cond);
            if (h2 & 0x4000) t_const(s, 14, (u32)(pc + 4) | 1);
            exit_to(s, h2 & 0x1000 ? (pc + 4 + (mg_addr)off) | 1 : (base + (mg_addr)off) & ~(mg_addr)3);
            land(s, o);
            return always;
        }
        if ((h1 >> 6 & 15) < 14) {                     /* b<c>.w */
            const i32 off = sext(sign << 20 | j2 << 19 | j1 << 18 | (h1 & 0x3F) << 12 | (h2 & 0x7FF) << 1, 21);
            o = over(s, h1 >> 6 & 15);
            exit_to(s, (pc + 4 + (mg_addr)off) | 1);
            land(s, o);
            return false;
        }
        /* udf.w, hvc, smc; bxj; subs pc, lr: none a program's. The rest (msr, mrs, the barriers, the hints) as they are. */
        if ((h1 & 0xFFE0) == 0xF7E0 || (h1 & 0xFFE0) == 0xF3C0) {
            trap(s, TRAP_GUEST);
            return true;
        }
    } else if (rn == 15 && ((h1 & 0xFBF0) == 0xF200 || (h1 & 0xFBF0) == 0xF2A0)) {     /* adr.w */
        const u32 imm = (h1 >> 10 & 1) << 11 | (h2 >> 12 & 7) << 8 | (h2 & 0xFF);
        o = over(s, cond);
        t_const(s, h2 >> 8 & 15, (u32)((h1 & 0xF0) == 0xA0 ? base - imm : base + imm));
        land(s, o);
        return false;
    } else if ((h1 & 0xFE10) == 0xF810) {              /* loads of one register */
        const u32 rt = h2 >> 12, size = h1 >> 5 & 3;
        const bool minus = !(h1 & 0x80), with_sign = (h1 & 0x100) != 0;
        if (rn == 15 && size < 3) {
            const mg_addr lit = minus ? base - (h2 & 0xFFF) : base + (h2 & 0xFFF);
            u32 v = 0;
            if (rt == 15 && size != 2) return false;   /* pld, pli: a hint */
            o = over(s, cond);
            if (!readable(s, lit, 1u << size)) {
                trap(s, TRAP_GUEST);
            } else {
                v = size == 2 ? mg_rd32((const void *)lit) : size == 1 ? mg_rd16((const void *)lit) : *(const u8 *)lit;
                if (with_sign && size < 2) v = (u32)sext(v, size ? 16 : 8);
                if (rt == 15) exit_to(s, v);
                else t_const(s, rt, v);
            }
            land(s, o);
            return always && rt == 15;
        }
        if (rt == 15 && size == 2 && !with_sign) {     /* ldr pc, [rn...] */
            if (g_ways && h1 == 0xF85D && h2 == 0xFB04) {                              /* pop {pc} */
                o = over(s, cond);
                place(s);
                jump(s, 16);
                land(s, o);
                return always;
            }
            if (g_ways && rn != 13 && ((h1 & 0x80) || (h2 & 0x800) || ((h2 & 15) != 13 && (h2 & 15) != 15))) {
                u32 t;
                o = over(s, cond);
                t = t_opened(s, rn, (h1 & 0x80) || (h2 & 0x800) ? rn : h2 & 15);
                place_open(s);
                t_put2(s, h1, (h2 & 0x0FFF) | t << 12);
                t_goes(s, t);
                land(s, o);
                return always;
            }
            t_same(s, h1, h2, true);
            return always;
        }
    } else if (g_ways && h1 == 0xE8BD && (h2 & 0xA000) == 0x8000) {                    /* pop {..., pc} */
        const u32 list = h2 & 0x5FFF;
        u32 r = 0;
        o = over(s, cond);
        place(s);
        while (r < 15 && !(list >> r & 1)) r++;
        if (list & (list - 1)) t_put2(s, 0xE8BD, list);
        else if (list) t_put2(s, 0xF85D, r << 12 | 0x0B04);                            /* (one alone: ldr.w r, [sp], #4) */
        jump(s, 16);
        land(s, o);
        return always;
    } else if ((h1 & 0xFE50) == 0xE810) {              /* ldm, pop: with pc, a jump */
        t_same(s, h1, h2, true);
        return always && (h2 & 0x8000) != 0;
    } else if (g_ways && (h1 & 0xFFF0) == 0xE8D0 && (h2 & 0xFFE0) == 0xF000 && rn != 13 && (h2 & 15) < 13) {     /* tbb, tbh */
        const u32 rm = h2 & 15, wide = h2 >> 4 & 1;
        u32 t;
        o = over(s, cond);
        t = t_opened(s, rn, rm);
        if (rn == 15) t_const(s, t, (u32)pc + 4);
        place_open(s);
        t_put2(s, (wide ? 0xF830u : 0xF810u) | (rn == 15 ? t : rn), t << 12 | wide << 4 | rm);             /* ldrb.w t, [rn, rm]; ldrh.w t, [rn, rm, lsl #1] */
        t_put2(s, 0xEB00u | t, t << 8 | t);            /* add.w t, t, t */
        t_add(s, t, (u32)(pc + 4) | 1);
        t_goes(s, t);
        land(s, o);
        return always;
    } else if ((h1 & 0xFFF0) == 0xE8D0 && (h2 & 0xFFE0) == 0xF000) {
        o = over(s, cond);
        trap(s, TRAP_DO);
        land(s, o);
        return always;
    } else if ((h1 & 0xFE50) == 0xE850 && rn == 15 && (h1 & 0x0120)) {                 /* ldrd rt, rt2, [pc, #n] */
        const mg_addr lit = h1 & 0x80 ? base + 4 * (h2 & 0xFF) : base - 4 * (h2 & 0xFF);
        o = over(s, cond);
        if (readable(s, lit, 8)) {
            t_const(s, h2 >> 12, mg_rd32((const void *)lit));
            t_const(s, h2 >> 8 & 15, mg_rd32((const void *)(lit + 4)));
        } else {
            trap(s, TRAP_GUEST);
        }
        land(s, o);
        return false;
    } else if (h1 == 0xEE1D && (h2 & 0x0FFF) == 0x0F70) {                              /* the thread pointer */
        u32 n;
        o = over(s, cond);
        n = mg_patch_tp_code(s->at, true, (int)(h2 >> 12));
        s->at += n;
        if (!n) {
            trap(s, TRAP_DO);
            t_put(s, T_NOP);
        }
        land(s, o);
        return false;
    } else if ((h1 & 0xFE00) == 0xEC00 && rn == 15) {  /* the coprocessors' loads and stores with pc: vldr alone */
        const mg_addr lit = h1 & 0x80 ? base + 4 * (h2 & 0xFF) : base - 4 * (h2 & 0xFF);
        const bool vldr = (h1 & 0xFF30) == 0xED10 && (h2 & 0x0E00) == 0x0A00;
        o = over(s, cond);
        if (vldr && readable(s, lit, (h2 & 0x0F00) == 0x0B00 ? 8 : 4)) t_vldr(s, h1, h2, lit);
        else trap(s, TRAP_GUEST);
        land(s, o);
        return false;
    }
    t_same(s, h1, h2, true);
    return false;
}

/* ------------------------------------------------------------- ARM */

static void a_same(sh_state *s, u32 w)
{
    place(s);
    put(s, w);
}

/* A jump through a register, or off the stack (jump). */
static bool a_jump(sh_state *s, u32 cond, u32 rm)
{
    u8 *o = over(s, cond);
    place(s);
    jump(s, rm);
    land(s, o);
    return cond == 14;
}

/* A jump to what `w` gives, data processing or a load, which names sp nowhere (t_opened): pc_in is where it names the pc it reads, 16 or 0, and 32 where it does not. */
static bool a_goes(sh_state *s, u32 cond, u32 w, u32 pc_in)
{
    u8 *o = over(s, cond);
    u32 t = 0;
    while (t == (w >> 16 & 15) || t == (w & 15)) t++;  /* (an immediate's bits may rule one out for nothing) */
    put(s, 0xE24DD008u);                               /* sub sp, sp, #8 */
    put(s, 0xE58D0000u | t << 12);                     /* str t, [sp] */
    if (pc_in < 32) {
        a_const(s, 14, t, (u32)s->pc + 8);
        w = (w & ~(15u << pc_in)) | t << pc_in;
    }
    place_open(s);
    put(s, (w & 0x0FFF0FFFu) | 0xE0000000u | t << 12);
    put(s, 0xE58D0004u | t << 12);                     /* str t, [sp, #4] */
    put(s, 0xE49D0004u | t << 12);                     /* pop {t} */
    jump(s, 16);
    land(s, o);
    return cond >= 14;
}

/* One that a trap or a jump stands for, under its condition: `to` where it goes, 0 a trap of `kind`. */
static bool a_trap(sh_state *s, u32 cond, u32 kind)
{
    u8 *o = over(s, cond);
    trap(s, kind);
    land(s, o);
    return false;
}

static bool a_exit(sh_state *s, u32 cond, mg_addr to, bool link)
{
    u8 *o = over(s, cond);
    if (link) a_const(s, 14, 14, (u32)s->pc + 4);
    exit_to(s, to);
    land(s, o);
    return cond >= 14;
}

static bool a32(sh_state *s, u32 w)
{
    const mg_addr pc = s->pc, base = pc + 8;
    const u32 cond = w >> 28, rn = w >> 16 & 15, rd = w >> 12 & 15, rm = w & 15;
    const bool always = cond == 14, load = (w >> 20 & 1) != 0, up = (w >> 23 & 1) != 0;
    if (cond == 15) {
        if ((w & 0xFE000000u) == 0xFA000000u)          /* blx: to Thumb code */
            return a_exit(s, 14, (base + (mg_addr)(4 * sext(w & 0xFFFFFF, 24)) + (w >> 23 & 2)) | 1, true);
        if (rn == 15 && ((w & 0xFD70F000u) == 0xF550F000u || (w & 0xFD70F000u) == 0xF450F000u)) return false;   /* pld, pli: hints */
        a_same(s, w);
        return false;
    }
    switch (w >> 25 & 7) {
    case 0:
        if ((w & 0x90) == 0x90) {                      /* multiplies, exclusives, swp; loads and stores of halfwords, signed bytes, pairs */
            if ((w & 0x60) && rn == 15) {
                const u32 imm = (w >> 4 & 0xF0) | (w & 15), kind = w >> 5 & 3;
                const mg_addr lit = up ? base + imm : base - imm;
                const u32 size = load ? (kind == 2 ? 1 : 2) : 8;
                if (!(w & (1u << 22)) || (!load && kind != 2) || !readable(s, lit, size)) return a_trap(s, cond, TRAP_GUEST);
                if (!load) {
                    a_const(s, cond, rd, mg_rd32((const void *)lit));
                    a_const(s, cond, rd + 1, mg_rd32((const void *)(lit + 4)));
                } else {
                    a_const(s, cond, rd, kind == 1 ? mg_rd16((const void *)lit) : (u32)sext(kind == 2 ? *(const u8 *)lit : mg_rd16((const void *)lit), kind == 2 ? 8 : 16));
                }
                return false;
            }
            if ((w & 0x0FB00FF0u) == 0x01000090u && !always) {       /* swp under a condition, which QNX runs whatever it is */
                u8 *o = over(s, cond);
                a_same(s, (w & 0x0FFFFFFFu) | 0xE0000000u);
                land(s, o);
                return false;
            }
            a_same(s, w);
            return false;
        }
        if ((w & 0x01900000u) == 0x01000000u) {
            if ((w & 0x0FFFFFF0u) == 0x012FFF10u) {    /* bx */
                if (rm == 15) return a_exit(s, cond, base, false);
                if (g_ways && rm != 13) return a_jump(s, cond, rm);
                a_same(s, w);
                return always;
            }
            if ((w & 0x0FFFFFF0u) == 0x012FFF30u) {    /* blx */
                u8 *o;
                if (rm >= 14) {
                    a_trap(s, cond, rm == 14 ? TRAP_DO : TRAP_GUEST);
                    return always;
                }
                o = over(s, cond);
                a_const(s, 14, 14, (u32)pc + 4);
                if (g_ways && rm != 13) a_jump(s, 14, rm);
                else a_same(s, 0xE12FFF10u | rm);
                land(s, o);
                return always;
            }
            if ((w & 0x0FF000F0u) == 0x01200070u) {    /* bkpt */
                a_trap(s, 14, TRAP_GUEST);
                return true;
            }
            a_same(s, w);                              /* msr, mrs, clz, the saturating and the halfword multiplies */
            return false;
        }
        {
            /* Data processing. mov and mvn have no rn, the comparisons no rd. */
            const u32 op = w >> 21 & 15;
            const bool has_n = op != 13 && op != 15, has_d = op < 8 || op > 11;
            const bool pc_n = has_n && rn == 15, pc_m = rm == 15, pc_d = has_d && rd == 15, plain = !(w & 0xFF0) && !load;
            if (g_ways && pc_d && !load && !(w & 0x10) && !(pc_n && pc_m) && rm != 13 && !(has_n && rn == 13) && !(plain && op == 13))
                return a_goes(s, cond, w, pc_n ? 16 : pc_m ? 0 : 32);                 /* add pc, r1, r0 */
            if (!pc_n && !pc_m) {
                if (g_ways && pc_d && plain && op == 13 && rm != 13) return a_jump(s, cond, rm);             /* mov pc, rm */
                a_same(s, w);
                return pc_d && always;
            }
            if (!pc_d && plain && op == 4 && pc_n != pc_m) {         /* add rd, pc, rm; add rd, rn, pc */
                a_add(s, cond, rd, pc_n ? rm : rn, (u32)base);
                return false;
            }
            if (!pc_d && plain && op == 13) {                        /* mov rd, pc */
                a_const(s, cond, rd, (u32)base);
                return false;
            }
            a_trap(s, cond, TRAP_DO);
            return pc_d && always;
        }
    case 1:
        if ((w & 0x01900000u) == 0x01000000u) {        /* movw, movt, msr, the hints */
            a_same(s, w);
            return false;
        }
        {
            const u32 op = w >> 21 & 15, rot = w >> 7 & 30, imm = rot ? (w & 0xFF) >> rot | (w & 0xFF) << (32 - rot) : w & 0xFF;
            const bool pc_n = op != 13 && op != 15 && rn == 15, pc_d = (op < 8 || op > 11) && rd == 15;
            if (pc_n && pc_d && !load && (op == 4 || op == 2)) return a_exit(s, cond, op == 4 ? base + imm : base - imm, false);
            if (g_ways && pc_d && !load && op != 13 && op != 15 && rn != 13) return a_goes(s, cond, w, pc_n ? 16 : 32);
            if (!pc_n) {
                a_same(s, w);
                return pc_d && always;
            }
            if (!pc_d && !load && (op == 4 || op == 2)) {            /* adr */
                a_const(s, cond, rd, (u32)(op == 4 ? base + imm : base - imm));
                return false;
            }
            a_trap(s, cond, TRAP_DO);
            return pc_d && always;
        }
    case 2:
    case 3:
        if ((w >> 25 & 1) && (w & 0x10)) {             /* the media instructions; udf */
            if ((w & 0x0FF000F0u) == 0x07F000F0u) {
                a_trap(s, 14, TRAP_GUEST);
                return true;
            }
            a_same(s, w);
            return false;
        }
        if (rn == 15 && !(w >> 25 & 1) && load) {      /* ldr rd, [pc, #n] */
            const u32 imm = w & 0xFFF, byte = w >> 22 & 1;
            const mg_addr lit = up ? base + imm : base - imm;
            u32 v;
            if (!readable(s, lit, byte ? 1 : 4)) return a_trap(s, cond, TRAP_GUEST);
            v = byte ? *(const u8 *)lit : mg_rd32((const void *)lit);
            if (rd == 15) return a_exit(s, cond, v, false);
            a_const(s, cond, rd, v);
            return false;
        }
        if (g_ways && load && rd == 15 && !(w >> 22 & 1) && rn != 13 && (!(w >> 25 & 1) || (rm != 13 && rm != 15)) && (rn != 15 || ((w >> 24 & 1) && !(w >> 21 & 1))))
            return a_goes(s, cond, w, rn == 15 ? 16 : 32);                             /* ldr pc, [r2, r3, lsl #2] */
        if (rn == 15) {                                /* [pc, rm]; a store beside the code */
            if ((w >> 25 & 1) && load && rd != 15 && rm != 15 && !(w & 0xFF0) && up && (w >> 24 & 1) && !(w >> 21 & 1)) {
                a_add(s, cond, rd, rm, (u32)base);     /* ldr rd, [pc, rm]: rd made the address first */
                a_same(s, (w & 0xF0400000u) | 0x05900000u | rd << 16 | rd << 12);
                return false;
            }
            a_trap(s, cond, load ? TRAP_DO : TRAP_GUEST);
            return load && rd == 15 && always;
        }
        if (g_ways && (w & 0x0FFFFFFFu) == 0x049DF004u) return a_jump(s, cond, 16);   /* pop {pc} */
        a_same(s, w);
        return load && rd == 15 && always;
    case 4:
        if (g_ways && (w & 0x0FFFA000u) == 0x08BD8000u) {                              /* pop {..., pc} */
            u8 *o = over(s, cond);
            place(s);
            if (w & 0x5FFF) put(s, 0xE8BD0000u | (w & 0x5FFF));
            jump(s, 16);
            land(s, o);
            return always;
        }
        a_same(s, w);
        return load && (w & 0x8000) && always;
    case 5:
        return a_exit(s, cond, base + (mg_addr)(4 * sext(w & 0xFFFFFF, 24)), (w >> 24 & 1) != 0);
    case 6:
        if (rn == 15) {
            const mg_addr lit = up ? base + 4 * (w & 0xFF) : base - 4 * (w & 0xFF);
            const u32 n = (w & 0x0F00) == 0x0B00 ? 8 : 4;
            u32 i;
            if ((w & 0x0F300E00u) != 0x0D100A00u || !readable(s, lit, n)) return a_trap(s, cond, TRAP_GUEST);
            put(s, 0xEA000000u | (n - 4) / 4);         /* vldr: over a copy of the literal */
            for (i = 0; i < n; i += 4) put(s, mg_rd32((const void *)(lit + i)));
            a_same(s, (w & ~((1u << 23) | 0xFFu)) | (n + 8) / 4);
            return false;
        }
        a_same(s, w);
        return false;
    default:
        if (w & (1u << 24)) return a_trap(s, cond, w & 0xFFFFFF ? TRAP_GUEST : TRAP_SVC);
        if ((w & 0x0FFF0FFFu) == 0x0E1D0F70u) {
            u8 *o = over(s, cond);
            u32 n = mg_patch_tp_code(s->at, false, (int)rd);
            s->at += n;
            if (!n) trap(s, TRAP_DO);
            land(s, o);
            return false;
        }
        a_same(s, w);
        return false;
    }
}

/* ------------------------------------------------------- making a block */

/* The first `need` bytes of the code (0), the blocks (1), the places (2) made memory. False: that is more than there are addresses for, or there is none. */
static bool memory(int which, u32 need)
{
    static const u32 all[3] = { CODE_SIZE, BLOCKS * sizeof(sh_block), PLACES * sizeof(sh_place) };
    u8 *const base = which == 0 ? g_code : which == 1 ? (u8 *)g_blocks : (u8 *)g_places;
    while (g_there[which] < need && g_there[which] < all[which]) {
        u8 *at = base + g_there[which];
        if (!mg_mem_commit(at, STEP, MG_PROT_RW) || (!which && !mg_mem_protect(at, STEP, MG_PROT_RWX))) break;
        g_there[which] += STEP;
    }
    return g_there[which] >= need;
}

static void full(const char *what)
{
    if (g_full_said) return;
    g_full_said = true;
    mg_err("shadow: no room for more of %s: a library's code cannot go on", what);
}

/* The block that starts at `from` in IT state `it`, made. NULL: no room, or nothing to be read there. Under the lock. */
static sh_block *translate(mg_addr from, u32 it)
{
    const mg_addr pc = from & ~(mg_addr)1;
    const u32 mode = (u32)(from & 1);
    sh_state s;
    sh_block *b;
    u32 n;
    memset(&s, 0, sizeof(s));
    s.r = range_of(pc);
    if (!s.r) s.r = range_of(pc + 3);                  /* (one that ends in the page after its own) */
    if (!s.r) return NULL;
    s.thumb = mode != 0;
    s.first = s.pc = pc;
    s.it = it;
    /* (Room for the longest there is: twice INSNS, as an IT block at its end may go on, of MARGIN each.) */
    memory(0, g_used + (2 * INSNS + 2) * MARGIN);
    s.start = s.at = g_code + g_used;
    s.end = g_code + g_there[0];
    if (!memory(1, (u32)(g_nblocks + 1) * sizeof(sh_block)) || !memory(2, (g_nplaces + 2 * INSNS) * sizeof(sh_place))) {
        full("its places");
        return NULL;
    }
    for (n = 0;; n++) {
        const u32 was = s.it;
        u32 h1 = 0, h2 = 0, len = 4;
        bool ends;
        if (s.at + 2 * MARGIN > s.end) {
            full("its code");
            return NULL;
        }
        if (!readable(&s, s.pc, s.thumb ? 2 : 4)) {
            if (!n) return NULL;
            trap(&s, TRAP_GUEST);
            break;
        }
        if (s.thumb) {
            h1 = mg_rd16((const void *)s.pc);
            len = (h1 & 0xE000) == 0xE000 && (h1 & 0x1800) ? 4 : 2;
            if (len == 4) {
                if (!readable(&s, s.pc, 4)) {
                    trap(&s, TRAP_GUEST);
                    break;
                }
                h2 = mg_rd16((const void *)(s.pc + 2));
            }
        }
        if (n && !s.it && (n >= INSNS || !shut(s.pc, len) || block_find(s.pc | mode, 0))) {
            exit_to(&s, s.pc | mode);
            break;
        }
        if (s.thumb && len == 2 && (h1 & 0xFF00) == 0xBF00 && (h1 & 15)) {             /* IT: the state it starts */
            s.it = h1 & 0xFF;
            s.pc += 2;
            continue;
        }
        ends = !s.thumb ? a32(&s, mg_rd32((const void *)s.pc)) : len == 4 ? t32(&s, h1, h2) : t16(&s, h1);
        s.pc += len;
        if (was) s.it = was & 7 ? (was & 0xE0) | (was << 1 & 0x1F) : 0;
        if (ends) break;
    }
    b = &g_blocks[g_nblocks];
    b->from = from;
    b->it = (u8)it;
    b->hits = 0;
    b->code = g_used;
    b->size = (u32)MG_ALIGN_UP((mg_addr)(s.at - s.start), 4);
    b->places = g_nplaces;
    b->nplaces = s.nplaces;
    mg_icache_flush(s.start, b->size);
    g_used += b->size;
    g_nplaces += s.nplaces;
    b->next = g_hash[hash_of(from)];
    fence();
    g_nblocks++;
    g_hash[hash_of(from)] = (i32)(b - g_blocks);
    return b;
}

/* Where in the translation the library's `from` goes on, its block made if it is not there. 0: it cannot. Under the lock. */
static mg_addr enter(mg_addr from, u32 it, bool fetched)
{
    sh_block *b = block_find(from, it);
    if (!b) b = translate(from, it);
    if (!b) return 0;
    if (fetched) b->hits++;
    if (fetched && !it) way_add(from, (mg_addr)(g_code + b->code) | (from & 1));
    return (mg_addr)(g_code + b->code) | (from & 1);
}

/* ------------------------------------------- instructions done in their place */

/* The register a shift gives, and the carry out of it. */
static u32 shifted(u32 v, u32 type, u32 by, bool imm, u32 *carry)
{
    if (imm && !by) {
        if (!type) return v;
        if (type == 3) {                               /* rrx */
            const u32 r = *carry << 31 | v >> 1;
            *carry = v & 1;
            return r;
        }
        by = 32;
    }
    if (!by) return v;
    switch (type) {
    case 0:
        *carry = by <= 32 ? v >> (32 - by) & 1 : 0;
        return by < 32 ? v << by : 0;
    case 1:
        *carry = by <= 32 ? v >> (by - 1) & 1 : 0;
        return by < 32 ? v >> by : 0;
    case 2:
        if (by > 31) by = 32;
        *carry = by == 32 ? v >> 31 : v >> (by - 1) & 1;
        return by == 32 ? (u32)((i32)v >> 31) : (u32)((i32)v >> by);
    default:
        by &= 31;
        if (by) v = v >> by | v << (32 - by);
        *carry = v >> 31;
        return v;
    }
}

static u32 summed(u32 a, u32 b, u32 c, u32 *carry, u32 *over_)
{
    const u64 r = (u64)a + b + c;
    *carry = (u32)(r >> 32);
    *over_ = (~(a ^ b) & (a ^ (u32)r)) >> 31;
    return (u32)r;
}

/* ARM: data processing and loads that name the pc. *go: where to go on, 0 the next instruction. */
static bool a_do(mg_addr *r, u32 *psr, mg_addr pc, u32 w, mg_addr *go)
{
    const u32 rn = w >> 16 & 15, rd = w >> 12 & 15, rm = w & 15, op = w >> 21 & 15;
#define REG(n) ((n) == 15 ? (u32)pc + 8 : (u32)r[n])
    if ((w & 0x0FFF0FFFu) == 0x0E1D0F70u) {
        r[rd] = (mg_addr)mg_guest_tp_get();
        return true;
    }
    if ((w & 0x0FFFFFF0u) == 0x012FFF30u) {            /* blx lr */
        *go = r[rm];
        r[14] = pc + 4;
        return true;
    }
    if ((w & 0x0C000000u) == 0) {
        u32 c = *psr >> 29 & 1, v = *psr >> 28 & 1, a = REG(rn), b, res, cin = c;
        if (w & (1u << 25)) {
            const u32 rot = w >> 7 & 30;
            b = rot ? (w & 0xFF) >> rot | (w & 0xFF) << (32 - rot) : w & 0xFF;
            if (rot) c = b >> 31;
        } else {
            b = shifted(REG(rm), w >> 5 & 3, w & 0x10 ? (u32)r[w >> 8 & 15] & 0xFF : w >> 7 & 31, !(w & 0x10), &c);
        }
        switch (op) {
        case 0: case 8: res = a & b; break;
        case 1: case 9: res = a ^ b; break;
        case 2: case 10: res = summed(a, ~b, 1, &c, &v); break;
        case 3: res = summed(b, ~a, 1, &c, &v); break;
        case 4: case 11: res = summed(a, b, 0, &c, &v); break;
        case 5: res = summed(a, b, cin, &c, &v); break;
        case 6: res = summed(a, ~b, cin, &c, &v); break;
        case 7: res = summed(b, ~a, cin, &c, &v); break;
        case 12: res = a | b; break;
        case 13: res = b; break;
        case 14: res = a & ~b; break;
        default: res = ~b; break;
        }
        if (op >= 8 && op <= 11) {
            /* a comparison: the flags alone */
        } else if (rd == 15) {
            *go = res;
            return true;
        } else {
            r[rd] = res;
        }
        if (w & (1u << 20)) *psr = (*psr & 0x0FFFFFFFu) | (res & 0x80000000u) | (u32)!res << 30 | c << 29 | v << 28;
        return true;
    }
    if ((w & 0x0E100000u) == 0x06100000u && rn == 15) {                                /* ldr rd, [pc, +/-rm, shift] */
        u32 c = *psr >> 29 & 1, by = shifted(REG(rm), w >> 5 & 3, w >> 7 & 31, true, &c), at = (u32)pc + 8, v;
        at = w & (1u << 23) ? at + by : at - by;
        v = w & (1u << 22) ? *(const u8 *)(mg_addr)at : mg_rd32((const void *)(mg_addr)at);
        if (rd == 15) *go = v;
        else r[rd] = v;
        return true;
    }
#undef REG
    return false;
}

static bool t_do(mg_addr *r, mg_addr pc, mg_addr *go)
{
    const u32 h = mg_rd16((const void *)pc);
    if ((h & 0xFF87) == 0x4487) {                      /* add pc, rm */
        *go = (pc + 4 + ((h >> 3 & 15) == 15 ? pc + 4 : r[h >> 3 & 15])) | 1;
        return true;
    }
    if (h == 0x47F0) {                                 /* blx lr */
        *go = r[14];
        r[14] = (pc + 2) | 1;
        return true;
    }
    if ((h & 0xFFF0) == 0xE8D0) {                      /* tbb, tbh */
        const u32 h2 = mg_rd16((const void *)(pc + 2)), rn = h & 15, index = (u32)r[h2 & 15];
        const mg_addr table = rn == 15 ? pc + 4 : r[rn];
        *go = (pc + 4 + 2u * (h2 & 0x10 ? mg_rd16((const void *)(table + 2 * index)) : *(const u8 *)(table + index))) | 1;
        return true;
    }
    if (h == 0xEE1D) {
        r[mg_rd16((const void *)(pc + 2)) >> 12] = (mg_addr)mg_guest_tp_get();
        return true;
    }
    return false;
}

/* ---------------------------------------------------------------- faults */

static u32 it_of(u32 psr) { return (psr >> 25 & 3) | (psr >> 8 & 0xFC); }
static u32 with_it(u32 psr, u32 it) { return (psr & ~0x0600FC00u) | (it & 3) << 25 | (it & 0xFC) << 8; }

/* The thread on at `to` in the library, in the translation where that is among the pages. Under no lock. */
static bool go_on(mg_fault *f, mg_addr to, u32 it, bool fetched)
{
    if (range_of(to & ~(mg_addr)1) || fetched) {
        mg_addr at;
        bool told;
        mg_lock_acquire(&g_lock);
        at = enter(to, it, fetched);
        told = fetched && !(++g_stats.fetches & 0x3FFF) && g_told;
        mg_lock_release(&g_lock);
        if (told) mg_shadow_report();
        if (!at) return false;
        to = at;
    }
    mg_fault_resume_at(f, to);
    *f->cpsr = with_it(*f->cpsr, 0);
    return true;
}

bool mg_shadow_fault(mg_fault *f)
{
    mg_addr pc, at;
    bool thumb;
    u32 it, trap_ = 0;
    if (!g_nranges || !f->regs || !f->cpsr) return false;
    pc = f->regs[15] & ~(mg_addr)1;
    thumb = (f->regs[15] & 1) || (*f->cpsr & 0x20);
    if (!in_translation(pc)) {
        if (f->kind != MG_FAULT_ACCESS || !f->exec || !shut(pc, thumb ? 4 : 1)) return false;
        return go_on(f, pc | (thumb ? 1u : 0u), thumb ? it_of(*f->cpsr) : 0, true);
    }
    if (f->kind == MG_FAULT_ILLEGAL) {
        const u32 insn = thumb ? mg_rd16((const void *)pc) : mg_rd32((const void *)pc);
        if (thumb ? (insn & 0xFFF0) == T_TRAP(0xE0) : (insn & 0xFFFFFFF0u) == A_TRAP(0xE0)) trap_ = insn & 0xF;
        if (trap_ == (TRAP_EXIT & 15) || (thumb ? insn == 0xF8DF : insn == 0xE51FF004u)) {
            /* A way out come to for the first time: its block made, and the way there from now on a jump. (One another thread
               has just made: the jump, which is there now.) */
            mg_lock_acquire(&g_lock);
            at = mg_rd32((const void *)(pc + 4));
            if (thumb ? mg_rd16((const void *)pc) == T_TRAP(TRAP_EXIT) : mg_rd32((const void *)pc) == A_TRAP(TRAP_EXIT)) {
                at = enter(at, 0, false);
                if (at) {
                    mg_wr32((void *)(pc + 4), (u32)at);
                    fence();
                    *(volatile u32 *)pc = thumb ? 0xF000F8DFu : 0xE51FF004u;
                    mg_icache_flush((void *)pc, 8);
                    linked(pc);
                    g_stats.links++;
                }
            }
            mg_lock_release(&g_lock);
            if (at) {
                mg_fault_resume_at(f, at);
                return true;
            }
        }
        if (trap_ == (TRAP_SVC & 15)) return false;    /* (mg_shadow_svc_target) */
    }
    at = place_of(pc, &it);
    if (!at) return false;
    if (it & OPENED) {
        /* A load that stands for one that wrote the pc (t_opened): its register and the stack as the library has them. */
        const u32 t = (thumb ? mg_rd16((const void *)(pc + 2)) : mg_rd32((const void *)pc)) >> 12 & 15;
        f->regs[t] = mg_rd32((const void *)f->regs[13]);
        f->regs[13] += 8;
        it &= 0xFF;
    }
    if (trap_ == (TRAP_DO & 15)) {
        mg_addr go = 0;
        if (thumb ? t_do(f->regs, at, &go) : a_do(f->regs, f->cpsr, at, mg_rd32((const void *)at), &go)) {
            mg_atomic_add((volatile i32 *)&g_stats.done, 1);
            if (go) return go_on(f, go, 0, false);
            f->regs[15] = (pc + (thumb ? 2 : 4)) | (f->regs[15] & 1);
            return true;
        }
    }
    /* The library's own fault: told at its address. */
    f->regs[15] = at | (f->regs[15] & 1);
    if (thumb) *f->cpsr = with_it(*f->cpsr, it);
    return false;
}

bool mg_shadow_svc_target(mg_addr pc, mg_addr *target)
{
    if (!in_translation(pc)) return false;
    if (!(pc & 3) && mg_rd32((const void *)pc) == A_TRAP(TRAP_SVC)) {
        *target = pc + 4;
        return true;
    }
    if (mg_rd16((const void *)pc) == T_TRAP(TRAP_SVC)) {
        *target = (pc + 2) | 1;
        return true;
    }
    return false;
}

mg_addr mg_shadow_pc(mg_addr pc)
{
    u32 it;
    mg_addr at;                                        /* (The IT state, and OPENED, are nobody's here.) */
    if (!in_translation(pc & ~(mg_addr)1)) return pc;
    at = place_of(pc & ~(mg_addr)1, &it);
    return at ? at | (pc & 1) : pc;
}

/* --------------------------------------------------------- the pages noted */

/* The memory, on the first use (a library being loaded, no fault). */
static bool ready(void)
{
    static bool tried;
    i32 i;
    if (tried) return g_code != NULL;
    tried = true;
    if (mg_flag("no-shadow-code") || !mg_mem_rwx()) return false;
    g_told = mg_flag("shadow-stats");
    g_blocks = (sh_block *)mg_mem_reserve(BLOCKS * sizeof(*g_blocks));
    g_places = (sh_place *)mg_mem_reserve(PLACES * sizeof(*g_places));
    g_hash = (i32 *)malloc(HASH * sizeof(*g_hash));
    g_links = (u32 *)calloc(CODE_SIZE / 128, sizeof(*g_links));
    if (g_blocks && g_places && g_hash && g_links) {
        for (i = 0; i < HASH; i++) g_hash[i] = -1;
        g_code = (u8 *)mg_mem_reserve(CODE_SIZE);
        if (g_code && !(memory(0, 1) && memory(1, 1) && memory(2, 1))) g_code = NULL;
    }
    if (g_code && !mg_flag("no-shadow-ways")) {
        void *ways = calloc(WAYS + 1, sizeof(*g_ways));
        g_ways = (volatile i64 *)MG_ALIGN_UP((mg_addr)ways, (mg_addr)sizeof(*g_ways));
        if (g_ways) dispatcher();
    }
    if (!g_code) mg_warn("shadow: no memory for code run from a translation");
    return g_code != NULL;
}

#if MG_HOST_DARWIN
bool mg_shadow_can(void) { return false; }             /* (not tried there) */
#elif MG_HOST_WINDOWS
/*
 * Only where the flag shadow-code asks for it. A phone whose hardware breakpoints stop no thread (the Lumia 930) patches such
 * a library as any other, as before, and it may end the process; so does any phone one with more system calls than there
 * are breakpoints (AppsFlyer's, mg_patch.c): whether a library that guards itself is to be run from a translation here is
 * the project owner's to decide, and it has not been tried on such a phone.
 */
bool mg_shadow_can(void)
{
    static volatile i32 asked = -1;
    if (asked < 0) asked = mg_flag("shadow-code") ? 1 : 0;
    return asked > 0 && ready();
}
#else
bool mg_shadow_can(void) { return ready(); }
#endif

bool mg_shadow_add(const u8 *at, size_t size, const u8 *seg, size_t seg_size)
{
    mg_addr lo = MG_ALIGN_DOWN((mg_addr)at, (mg_addr)MG_PAGE), hi = MG_ALIGN_UP((mg_addr)at + size, (mg_addr)MG_PAGE);
    i32 i;
    bool done = false;
    if (!mg_shadow_can()) return false;
    mg_lock_acquire(&g_lock);
    for (i = 0; i < g_nranges && !done; i++) {
        sh_range *r = &g_ranges[i];
        if (r->text_lo != (mg_addr)seg || lo > r->hi || hi < r->lo) continue;
        if (lo < r->lo) g_stats.pages += (u32)((r->lo - lo) / MG_PAGE);
        if (hi > r->hi) g_stats.pages += (u32)((hi - r->hi) / MG_PAGE);
        if (lo < r->lo) r->lo = lo;
        if (hi > r->hi) r->hi = hi;
        done = true;
    }
    for (i = 0; i < g_nranges && !done; i++)
        if (!g_ranges[i].hi) break;                    /* (an unloaded library's) */
    if (!done && i < RANGES) {
        sh_range *r = &g_ranges[i];
        r->text_lo = (mg_addr)seg;
        r->text_hi = (mg_addr)seg + seg_size;
        r->lo = lo;
        r->hi = hi;
        fence();
        if (i == g_nranges) g_nranges = i + 1;
        g_stats.pages += (u32)((hi - lo) / MG_PAGE);
        done = true;
    }
    mg_lock_release(&g_lock);
    return done;
}

u32 mg_shadow_protect(const u8 *p, size_t size)
{
    u32 pages = 0;
    i32 i;
    for (i = 0; i < g_nranges; i++) {
        mg_addr lo = g_ranges[i].lo, hi = g_ranges[i].hi;
        if (lo < (mg_addr)p) lo = (mg_addr)p;
        if (hi > (mg_addr)p + size) hi = (mg_addr)p + size;
        if (lo < hi && mg_mem_protect((void *)lo, hi - lo, MG_PROT_R)) pages += (u32)((hi - lo) / MG_PAGE);
    }
    return pages;
}

mg_lock *mg_shadow_fork_lock(void) { return &g_lock; }

/* Whether a block may have something of [lo, hi): one that starts before may reach into it. */
static bool reaches(const sh_block *b, mg_addr lo, mg_addr hi) { return b->from + 4 * (INSNS + 4) > lo && b->from < hi; }

/*
 * The jumps of other blocks to those of [lo, hi) are the traps again that they were before (TRAP_EXIT), with the library's address behind them: a function that is written over once it has run -- one that
 * decrypts itself, say -- was gone to as it had been from wherever a call had been linked to it. The address first: a thread in the midst of the jump comes to the library's own page, which is shut, and from there to its new block.
 */
static void unlink_to(mg_addr lo, mg_addr hi)
{
    u32 i, k;
    for (i = 0; i <= g_used / 128 && i < CODE_SIZE / 128; i++) {
        for (k = 0; g_links[i] >> k && k < 32; k++) {
            const mg_addr at = (mg_addr)g_code + 128 * i + 4 * k;
            const sh_block *b;
            mg_addr to;
            if (!(g_links[i] >> k & 1)) continue;
            to = mg_rd32((const void *)(at + 4));
            b = block_at(to & ~(mg_addr)1);
            if (!b || (to & ~(mg_addr)1) != (mg_addr)g_code + b->code || !reaches(b, lo, hi)) continue;
            mg_wr32((void *)(at + 4), (u32)((b->from & ~(mg_addr)1) | (to & 1)));
            fence();
            *(volatile u32 *)at = *(volatile u32 *)at == 0xE51FF004u ? A_TRAP(TRAP_EXIT) : T_NOP << 16 | T_TRAP(TRAP_EXIT);
            mg_icache_flush((void *)at, 8);
            g_links[i] &= ~(1u << k);
        }
    }
}

void mg_shadow_drop(const u8 *p, size_t size, bool forget)
{
    const mg_addr lo = (mg_addr)p, hi = lo + size;
    i32 i, *at;
    bool any = false;
    for (i = 0; i < g_nranges; i++)
        if (g_ranges[i].lo < hi && lo < g_ranges[i].hi) any = true;
    if (!any) return;
    mg_lock_acquire(&g_lock);
    for (i = 0; g_ways && i < WAYS; i++)
        if ((u32)g_ways[i] + 4 * (INSNS + 4) > lo && (u32)g_ways[i] < hi && g_ways[i]) way_put(&g_ways[i], 0);
    unlink_to(lo, hi);
    /* (A thread in one of the blocks goes on in it: what is dropped is the way to it.) */
    for (i = 0; i < HASH; i++)
        for (at = &g_hash[i]; *at >= 0;) {
            sh_block *b = &g_blocks[*at];
            if (reaches(b, lo, hi)) {
                b->from &= ~(mg_addr)1;                /* (its places are still told) */
                *at = b->next;
            } else {
                at = &b->next;
            }
        }
    for (i = 0; i < g_nranges && forget; i++)
        if (g_ranges[i].lo < hi && lo < g_ranges[i].hi) memset(&g_ranges[i], 0, sizeof(g_ranges[i]));
    mg_lock_release(&g_lock);
}

void mg_shadow_get_stats(mg_shadow_stats *out)
{
    *out = g_stats;
    out->blocks = (u32)g_nblocks;
    out->bytes = g_used;
}

void mg_shadow_report(void)
{
    enum { TOP = 12 };
    i32 top[TOP], i, k, n = 0;
    if (!g_nblocks) return;
    mg_info("shadow: %u pages, %u blocks (%u bytes), %u fetches of them, %u ways out led on, %u instructions done in their place",
            (unsigned)g_stats.pages, (unsigned)g_nblocks, (unsigned)g_used, (unsigned)g_stats.fetches, (unsigned)g_stats.links, (unsigned)g_stats.done);
    for (i = 0; i < g_nblocks; i++) {
        if (!g_blocks[i].hits) continue;
        for (k = n; k > 0 && g_blocks[top[k - 1]].hits < g_blocks[i].hits; k--)
            if (k < TOP) top[k] = top[k - 1];
        if (k < TOP) {
            top[k] = i;
            if (n < TOP) n++;
        }
    }
    for (k = 0; k < n; k++) {
        const sh_block *b = &g_blocks[top[k]];
        const mg_lib *lib = mg_ld_lib_of((const void *)b->from);
        mg_info("shadow:   %u at %s+0x%x", (unsigned)b->hits, lib ? mg_ld_lib_name(lib) : "?", (unsigned)(b->from - (lib ? (mg_addr)lib->base : 0)));
    }
}

#endif /* MG_ARCH_ARM32 */
