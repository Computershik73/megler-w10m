/*
 * The app's code compiled ahead of time, apart from ART itself (mg_aot.h): the plan by the phone's memory, the cut-off
 * compiles and the light compile after them, and the compile process's memory said as it goes.
 */
#include "mg_aot.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../bionic/mg_bionic.h"
#include "../host/mg_host.h"
#include "../mg_core.h"

#define MB(x) ((unsigned)((x) >> 20))

/* ------------------------------------------------------------------------------------------------ the plan */

/*
 * dex2oat as Android's installd runs it -- -Xms64m -Xmx512m (dalvik.vm.dex2oat-Xms, -Xmx), as many threads as there are
 * cores, here at most 4 but on a phone of MG_AOT_ROOMY_PHONE_MB or more, and a swap file for the code it compiles (installd
 * gives one always, kDefaultProvideSwapFile) -- but with 2 threads on a weak phone (MG_AOT_WEAK_PHONE_MB or less). Four of a
 * Lumia 950's six cores and of a 950 XL's eight were all a compile had there. Measured under qemu (Megler's own count of the
 * compile process's memory, the census's lines; 0.1.0.953 and this branch):
 *   - each thread compiling holds arenas of its own for the method it compiles, which go back to a pool that keeps them to
 *     the compile's end, and a stack committed whole (1 MB and Megler's 768 KB more, a Java thread's): Telegram 13.0.1
 *     (26 MB of DEX, filter speed) peaked at 159 MB with 4 threads and 141 with 2 (its arenas 53 MB and 37), in 57 s and
 *     95 s; on the HP Elite x3 Spotify's compile used 1.7 of the 4 cores on average (97 s of processor time in 56 s), its
 *     profile's layout of its DEX one thread's alone (no longer: dex2oat's stages are on all its threads since 2026-12-23,
 *     docs/ART-PLAN.md). One thread would save some 10 MB more and take twice as long again,
 *     past the shell's ten minutes on a Lumia 650 for a large app;
 *   - the heap stays as Android's: its start (-Xms) changed nothing -- Komi (16 MB of DEX) and Via (5 MB) the same to the
 *     megabyte with 32 MB and 64, their heaps 9 and 6 MB, Spotify's and Telegram's 66 and 52 MB of classes and strings
 *     past both -- and its most (-Xmx) is addresses alone now (ART's spaces are committed as touched, bionic/mg_libc_mem.c,
 *     zero_lazy_wanted), where a smaller one would fail a big app's compile that Android's does not.
 * The swap file is a view of a file (mg_libc_mem.c, mmap: the runtime's writable shared mappings), so the compiled code
 * dex2oat keeps to the end -- Telegram's 96 MB, Play Store 53.7's whole compile 187 MB of code -- is the file's pages, not
 * the process's commit: Telegram's compile at most 276 MB before (its DEX a copy, no swap file, ART's spaces committed
 * whole), 159 after. dex2oat takes it for 2 DEX files and 20 MB of DEX or more (UseSwap), as on Android, said so by
 * compile_app (artvm/mg_artvm.c, SWAP_DEX).
 * An app's DEX files that are only verified -- Google Play services' for every app, a very large app's without a profile --
 * dex2oat goes over one by one, so that the classes of one are in memory at a time: up to a quarter less memory at the most
 * (Google Play services' 308 MB for 422 under qemu-arm), for a tenth to a quarter more work. Where there is room it goes over
 * all at once (tools/android9-art/patch-art.py, togetherasked). It finds the same either way. (Until 2026-12-24 it did not:
 * for all files but the first it had not found Megler's framework, and left nearly every class for the running app to verify;
 * "parentsreleased" there.)
 */
void mg_aot_plan_for(u64 physical, u32 cores, mg_aot_plan *out)
{
    const bool roomy = physical >= ((u64)MG_AOT_ROOMY_PHONE_MB << 20);
    const u32 all = roomy ? 8 : 4;
    const u32 most = !cores ? 4 : cores < all ? cores : all;
    memset(out, 0, sizeof(*out));
    out->physical = physical;
    out->together = roomy;
    out->weak = physical && physical <= ((u64)MG_AOT_WEAK_PHONE_MB << 20);
    out->threads = out->weak && most > 2 ? 2 : most;
    out->heap_start_mb = 64;
    out->heap_max_mb = MG_AOT_HEAP_MOST_MB;
    out->swap = true;
    out->said = "the phone's";
}

static void mb_flag(const char *rest, void *user)
{
    char *end = NULL;
    long n = strtol(rest, &end, 10);
    if (end != rest && n > 0 && n <= 65536) *(u64 *)user = (u64)n << 20;
}

static void threads_flag(const char *rest, void *user)
{
    char *end = NULL;
    long n = strtol(rest, &end, 10);
    if (end != rest && n >= 1 && n <= 8) *(u32 *)user = (u32)n;
}

void mg_aot_plan_here(mg_aot_plan *out, char *said, size_t cap)
{
    u64 physical = mg_mem_physical(), flagged = 0;
    u32 threads = 0;
    const char *from = "the phone's";
    char memory[64];
    mg_flags_each("art-aot-memory-", mb_flag, &flagged);
    if (flagged) {
        physical = flagged;
        from = "the flag art-aot-memory-<MB>'s";
    }
    mg_aot_plan_for(physical, (u32)mg_cpu_count(), out);
    out->said = from;
    mg_flags_each("art-aot-threads-", threads_flag, &threads);
    if (threads) out->threads = threads;
    if (mg_flag("art-aot-no-swap")) out->swap = false;
    else if (mg_flag("art-aot-swap-always")) out->swap_always = true;
    if (physical) snprintf(memory, sizeof(memory), "%s %u MB of memory%s", from, MB(physical), out->weak ? ", a weak phone's" : "");
    else snprintf(memory, sizeof(memory), "the phone's memory not known");
    snprintf(said, cap, "%s: %u thread%s%s, its heap %u MB to start and %u at most, %s", memory, (unsigned)out->threads, out->threads == 1 ? "" : "s",
             threads ? " (the flag art-aot-threads-<n>)" : "", (unsigned)out->heap_start_mb, (unsigned)out->heap_max_mb,
             !out->swap ? "no swap file (the flag art-aot-no-swap)" : out->swap_always ? "a swap file for its code whatever its size (the flag art-aot-swap-always)"
                        : "a swap file for its code");
}

/*
 * The swap file is written to the phone's flash as the code is made, and once more as it goes: of Play Store's compile on a BlackBerry Leap that was 13 s of 115, and of 47
 * where the code of its last compile was taken. Without, it took 268 MB at the most for 215 (60 MB of DEX by a profile, an image of its classes). A whole compile makes up to four
 * times its DEX (Telegram's 96 MB of 26, Play Store 53.7's 187 of 49).
 */
#define BESIDE_CODE_MB 240u
bool mg_aot_room_for_code(u64 room, u64 dex, bool whole)
{
    return room != ~(u64)0 && room >= ((u64)BESIDE_CODE_MB << 20) + (whole ? 4 * dex : dex);
}

/* ------------------------------------------------------------------------------------- the cut-off compiles */

static bool ends_with(const char *text, size_t n, const char *tail)
{
    size_t k = strlen(tail);
    return n >= k && !memcmp(text + n - k, tail, k);
}

bool mg_aot_stamp_cut(const char *text, size_t n)
{
    if (!text) return false;
    while (n && (text[n - 1] == '\n' || text[n - 1] == '\r')) n--;
    return ends_with(text, n, ": started") || ends_with(text, n, ": started out of sight") || ends_with(text, n, ": started out of sight again") ||
           ends_with(text, n, "; splits started");
}

bool mg_aot_splits_left(const char *text, size_t n)
{
    if (!text) return false;
    while (n && (text[n - 1] == '\n' || text[n - 1] == '\r')) n--;
    return ends_with(text, n, "; splits started") || ends_with(text, n, "; the splits' compile ended unfinished");
}

u32 mg_aot_split_begins(const char *path, u64 dex, const char *name)
{
    char *mine = mg_sprintf(" %016llx %s\n", (unsigned long long)dex, name), *line;
    size_t size = 0;
    char *was = (char *)mg_file_read_all(path, &size);
    const char *at = was ? (const char *)memchr(was, ' ', size) : NULL;
    u32 begun = 0;
    if (at && (size_t)(was + size - at) == strlen(mine) && !memcmp(at, mine, strlen(mine)))
        for (line = was; line < at; line++) begun = begun < 1000 && *line >= '0' && *line <= '9' ? begun * 10 + (u32)(*line - '0') : begun;
    line = mg_sprintf("%u%s", (unsigned)begun + 1, mine);
    if (!mg_file_write_all(path, line, strlen(line))) mg_warn("art: %s could not be written", path);
    free(line);
    free(was);
    free(mine);
    return begun;
}

mg_aot_level mg_aot_level_for(u32 cutoffs, bool full, bool light, const char **why)
{
    if (full) {
        *why = "the flag art-aot-full";
        return MG_AOT_FULL;
    }
    if (light) {
        *why = "the flag art-aot-light";
        return MG_AOT_LIGHT;
    }
    if (cutoffs >= MG_AOT_NONE_AFTER) {
        *why = "its compiles were cut off by their process's end four times, the last two light ones";
        return MG_AOT_NONE;
    }
    if (cutoffs >= MG_AOT_LIGHT_AFTER) {
        *why = "its compiles were cut off by their process's end twice";
        return MG_AOT_LIGHT;
    }
    *why = cutoffs ? "its compile was cut off by its process's end once" : "";
    return MG_AOT_FULL;
}

/* How much of a stamp says of which DEX files the compile is, the base's or the splits' too; 0: it says it by times.
   ("apk <size> dex <id> splits <n> <their hash> libraries ...": compile_app.) */
static size_t stamp_dex(const char *stamp, bool splits)
{
    const char *upto = splits ? " libraries " : " splits ", *end = stamp ? strstr(stamp, upto) : NULL;
    return end ? (size_t)(end - stamp) + strlen(upto) : 0;
}

bool mg_aot_same_dex(const char *was, size_t n, const char *stamp, bool splits)
{
    const size_t same = stamp_dex(stamp, splits);
    return was && same && n > same && !memcmp(was, stamp, same);
}

size_t mg_aot_same_but_splits(const char *was, size_t n, const char *stamp)
{
    static const char next[] = " libraries ";
    const size_t base = stamp_dex(stamp, false), whole = stamp_dex(stamp, true), left = whole ? strlen(stamp + whole) : 0;
    size_t i;
    if (!was || !base || !whole || n <= base || memcmp(was, stamp, base)) return 0;
    if (mg_aot_same_dex(was, n, stamp, true)) return 0;
    for (i = base; i + sizeof(next) - 1 <= n; i++) {
        if (memcmp(was + i, next, sizeof(next) - 1)) continue;
        i += sizeof(next) - 1;
        return n - i > left && !memcmp(was + i, stamp + whole, left) ? i + left : 0;
    }
    return 0;
}

size_t mg_aot_stamp_light(const char *was, size_t n, const char *stamp)
{
    static const char filter[] = " filter ", light[] = "quicken: compiled in ";
    const char *at = stamp ? strstr(stamp, filter) : NULL;
    size_t same;
    if (!was || !at) return 0;
    same = (size_t)(at - stamp) + sizeof(filter) - 1;
    if (n < same + sizeof(light) - 1 || memcmp(was, stamp, same) || memcmp(was + same, light, sizeof(light) - 1)) return 0;
    return mg_aot_stamp_cut(was, n) || mg_aot_splits_left(was, n) ? 0 : same + sizeof("quicken") - 1;
}

bool mg_aot_verifier_same(const char *was, size_t n, const char *stamp, const char *rules, bool splits, u64 *sum)
{
    const size_t same = stamp_dex(stamp, splits);
    char *said;
    size_t len, i;
    *sum = 0;
    if (!rules || !rules[0] || !mg_aot_same_dex(was, n, stamp, splits)) return false;
    said = mg_sprintf("; verifier %s ", rules);
    len = strlen(said);
    for (i = same; i + len <= n; i++) {
        if (!memcmp(was + i, said, len)) {
            char line[40];
            unsigned long long base = 0, others = 0;
            const size_t left = n - (i + len);
            snprintf(line, sizeof(line), "%.*s", (int)(left < sizeof(line) - 1 ? left : sizeof(line) - 1), was + i + len);
            if (sscanf(line, "%llx %llx", &base, &others) == 2) *sum = splits ? others : base;
            break;
        }
    }
    free(said);
    return *sum != 0;
}

static u64 sum_of(const u8 *p, size_t n)
{
    u64 h = 0xcbf29ce484222325ull;
    while (n--) h = (h ^ *p++) * 0x100000001b3ull;
    return h ? h : 1;
}

/* A vdex whose DEX files stayed in the APK (VdexFile::VerifierDepsHeader: "vdex", the notes' version, the DEX section's --
   "000" where there is none -- and three numbers), or NULL. */
static u8 *vdex_notes(const char *path, size_t *n)
{
    u8 *d = path ? mg_file_read_all(path, n) : NULL;
    if (d && (*n < 24 || memcmp(d, "vdex", 4) || memcmp(d + 8, "000", 4))) {
        free(d);
        d = NULL;
    }
    return d;
}

u64 mg_aot_vdex_sum(const char *path)
{
    size_t n = 0;
    u8 *d = vdex_notes(path, &n);
    const u64 sum = d ? sum_of(d, n) : 0;
    free(d);
    return sum;
}

bool mg_aot_vdex_keep(const char *vdex, const char *to)
{
    size_t n = 0;
    u8 *d = vdex_notes(vdex, &n), *whole = d ? (u8 *)malloc(n + sizeof(u64)) : NULL;
    char *part = mg_sprintf("%s.part", to);
    bool ok = false;
    if (whole) {
        const u64 sum = sum_of(d, n);
        memcpy(whole, d, n);
        memcpy(whole + n, &sum, sizeof(sum));
        if (mg_file_write_all(part, whole, n + sizeof(sum))) {
            mg_path_remove(to, NULL);
            ok = mg_path_rename(part, to, NULL);
        }
        if (!ok) mg_path_remove(part, NULL);
    }
    free(whole);
    free(part);
    free(d);
    return ok;
}

bool mg_aot_vdex_kept(const char *path)
{
    size_t n = 0;
    u8 *d = vdex_notes(path, &n);
    u64 sum = 0;
    bool whole = false;
    if (d && n >= 24 + sizeof(sum)) {
        memcpy(&sum, d + n - sizeof(sum), sizeof(sum));
        whole = sum == sum_of(d, n - sizeof(sum));
    }
    free(d);
    return whole;
}

u64 mg_aot_framework_of(const char *path)
{
    /* (megler::MeglerCompiledBefore::Header and megler::FrameworkFacts::Header both begin so: 8 bytes that say what it is, and the id.) */
    u8 head[16];
    u64 id = 0;
    mg_file *f = path ? mg_file_open(path, MG_O_READ, NULL) : NULL;
    if (!f) return 0;
    if (mg_file_read(f, head, sizeof(head), NULL) == (i64)sizeof(head) && (!memcmp(head, "MGNOTES1", 8) || !memcmp(head, "MGFRAME1", 8)))
        memcpy(&id, head + 8, sizeof(id));
    mg_file_close(f);
    return id;
}

char *mg_aot_facts_path(const char *aot, u64 id) { return mg_sprintf("%s/framework-%016llx.facts", aot, (unsigned long long)id); }

static char *facts_named_path(const char *aot, const char *package) { return mg_sprintf("%s/%s.framework", aot, package); }

/* The facts in the folder that no package names, taken away. */
struct facts_named {
    const char *aot;
    char *names; /* "<id>\n" of each */
};

static MG_HOSTCB void facts_named_one(const char *name, bool is_dir, void *user)
{
    struct facts_named *f = (struct facts_named *)user;
    char *path, *more, *text;
    size_t n = 0;
    if (is_dir || !ends_with(name, strlen(name), ".framework")) return;
    path = mg_sprintf("%s/%s", f->aot, name);
    text = (char *)mg_file_read_all(path, &n);
    more = mg_sprintf("%s%.*s\n", f->names, (int)n, text ? text : "");
    free(f->names);
    f->names = more;
    free(text);
    free(path);
}

static MG_HOSTCB void facts_unnamed_one(const char *name, bool is_dir, void *user)
{
    const struct facts_named *f = (const struct facts_named *)user;
    char id[17];
    if (is_dir || strlen(name) != 10 + 16 + 6 || strncmp(name, "framework-", 10) || strcmp(name + 26, ".facts")) return;
    snprintf(id, sizeof(id), "%.16s", name + 10);
    if (!strstr(f->names, id)) {
        char *path = mg_sprintf("%s/%s", f->aot, name);
        mg_path_remove(path, NULL);
        free(path);
    }
}

static void facts_sweep(const char *aot)
{
    struct facts_named f;
    f.aot = aot;
    f.names = mg_strdup("");
    mg_path_list(aot, facts_named_one, &f, NULL);
    mg_path_list(aot, facts_unnamed_one, &f, NULL);
    free(f.names);
}

bool mg_aot_facts_keep(const char *facts, const char *aot, const char *package)
{
    const u64 id = mg_aot_framework_of(facts);
    char *to, *named, *text;
    u8 *all, *there;
    size_t n = 0, n_there = 0;
    bool ok;
    if (!id || !aot || !package || !(all = mg_file_read_all(facts, &n))) return false;
    to = mg_aot_facts_path(aot, id);
    named = facts_named_path(aot, package);
    text = mg_sprintf("%016llx", (unsigned long long)id);
    there = mg_file_read_all(to, &n_there);
    ok = there && n_there == n && !memcmp(there, all, n);
    if (!ok) {
        /* (Under another name until they are whole: two apps' compiles may both leave them.) */
        char *part = mg_sprintf("%s.%s", to, package);
        ok = mg_path_mkdirs(aot) && mg_file_write_all(part, all, n) && mg_path_rename(part, to, NULL);
        if (!ok) mg_path_remove(part, NULL);
        free(part);
    }
    ok = ok && mg_file_write_all(named, text, strlen(text));
    if (ok) facts_sweep(aot);
    free(there);
    free(all);
    free(text);
    free(named);
    free(to);
    return ok;
}

void mg_aot_facts_drop(const char *aot, const char *package)
{
    char *named;
    if (!aot || !package) return;
    named = facts_named_path(aot, package);
    if (mg_path_remove(named, NULL)) facts_sweep(aot);
    free(named);
}

u32 mg_aot_cutoffs_read(const char *path)
{
    size_t n = 0;
    char *text = path ? (char *)mg_file_read_all(path, &n) : NULL;
    unsigned v = 0;
    char line[32];
    if (!text) return 0;
    snprintf(line, sizeof(line), "%.*s", (int)(n < sizeof(line) - 1 ? n : sizeof(line) - 1), text);
    free(text);
    return sscanf(line, "cut off %u", &v) == 1 ? (u32)v : 0;
}

bool mg_aot_cutoffs_write(const char *path, u32 cutoffs, const char *last)
{
    char *text;
    bool ok;
    if (!path) return false;
    if (!cutoffs) {
        mg_stat st;
        return mg_path_remove(path, NULL) || !mg_path_stat(path, &st, NULL);
    }
    text = mg_sprintf("cut off %u\nthe last: %s\n", (unsigned)cutoffs, last ? last : "");
    ok = mg_file_write_all(path, text, strlen(text));
    free(text);
    return ok;
}

bool mg_aot_cutoffs_of_apk(const char *path, u64 apk_size)
{
    size_t n = 0;
    char *text = path ? (char *)mg_file_read_all(path, &n) : NULL, *z, *at;
    unsigned long long size = 0;
    bool same;
    if (!text) return false;
    if (!(z = (char *)malloc(n + 1))) {
        free(text);
        return false;
    }
    memcpy(z, text, n);
    z[n] = 0;
    free(text);
    at = strstr(z, "the last: apk ");
    same = at && sscanf(at + 14, "%llu", &size) == 1 && (u64)size == apk_size;
    free(z);
    return same;
}

/* ------------------------------------------------------------------------------------------ the census */

void mg_aot_census_take(mg_aot_census *c, bool largest)
{
    memset(c, 0, sizeof(*c));
    c->commit_shared = (u64)-1;
    c->commit_said = mg_mem_commit_charge(&c->commit_private, &c->commit_shared);
    c->peak_said = mg_mem_commit_peak(&c->commit_peak);
    c->limit = mg_mem_limit();
    mg_mmap_usage(&c->anon, &c->copies);
    mg_mmap_zero_lazy(&c->zero_mapped, &c->zero_touched);
    mg_mmap_view_usage(&c->views_shm, &c->views_files);
    c->shared_views = mg_mmap_shared_views();
    c->malloc_bytes = mg_g_malloc_bytes();
    if (largest) mg_mmap_census(c->largest, sizeof(c->largest));
}

u64 mg_aot_census_figure(const mg_aot_census *c)
{
    if (c->commit_said) return c->commit_private + (c->commit_shared != (u64)-1 ? c->commit_shared : 0);
    return c->anon + c->copies + c->malloc_bytes;
}

void mg_aot_census_say(char *out, size_t cap, const char *when, const mg_aot_census *c)
{
    char head[240];
    size_t n;
    if (!cap) return;
    if (c->commit_said) {
        if (c->commit_shared != (u64)-1)
            snprintf(head, sizeof(head), "committed %u MB of the process's own and %u MB of the sections it made", MB(c->commit_private), MB(c->commit_shared));
        else
            snprintf(head, sizeof(head), "committed %u MB of the process's own", MB(c->commit_private));
        n = strlen(head);
        if (c->peak_said) snprintf(head + n, sizeof(head) - n, " (at most %u MB of its own so far)", MB(c->commit_peak));
    } else {
        snprintf(head, sizeof(head), "%u MB as the layer counts it (the host says no commit)", MB(mg_aot_census_figure(c)));
    }
    n = strlen(head);
    if (c->limit) snprintf(head + n, sizeof(head) - n, ", of the %u MB Windows allows the app now", MB(c->limit));
    snprintf(out, cap,
             "the compile's memory %s, %.1f s in: %s; the app's mappings %u MB anonymous and %u MB copies of files, malloc %u MB; ART's spaces "
             "mapped as zero so far %u MB, %u MB of them touched; views, not committed: of files %u MB (%u writable ones made so far), of shared "
             "memory %u MB%s%s",
             when, c->seconds, head, MB(c->anon), MB(c->copies), MB(c->malloc_bytes), MB(c->zero_mapped), MB(c->zero_touched), MB(c->views_files),
             (unsigned)c->shared_views, MB(c->views_shm), c->largest[0] ? "; the largest mappings: " : "", c->largest);
}

/*
 * The watch: its thread asks the figure every 100 ms, and takes the whole census -- the largest mappings with it -- as the
 * figure has grown by a fiftieth and a megabyte since the last: the census goes over every page the app's mappings have, with
 * the lock held that each of the compiler's threads takes to map and unmap (a tenth of the host's code that ran as the
 * Play Store was compiled on the HP Elite x3 was that). So what the peak's line says each kind had may be that much short
 * of the most, as what lives a tenth of a second or less may be missed; Windows' own count of the most the process
 * committed (commit_peak) is in every line.
 */
static mg_lock g_watch_lock = MG_LOCK_INIT;   /* over W.peak and W.peak_figure */
static struct {
    mg_thread *thread;
    volatile i32 running;
    u64 t0;
    char what[96];
    mg_aot_census peak;
    u64 peak_figure;
} W;

static double watch_seconds(void) { return (double)(mg_time_monotonic_ns() - W.t0) / 1e9; }

static void watch_sample(void)
{
    mg_aot_census c;
    const u64 enough = W.peak_figure + W.peak_figure / 50 + (1u << 20);
    memset(&c, 0, sizeof(c));
    c.commit_shared = (u64)-1;
    c.commit_said = mg_mem_commit_charge(&c.commit_private, &c.commit_shared);
    if (!c.commit_said) mg_aot_census_take(&c, false);
    if (mg_aot_census_figure(&c) < enough) return;
    mg_aot_census_take(&c, true);
    c.seconds = watch_seconds();
    mg_lock_acquire(&g_watch_lock);
    if (mg_aot_census_figure(&c) > W.peak_figure) {
        W.peak = c;
        W.peak_figure = mg_aot_census_figure(&c);
    }
    mg_lock_release(&g_watch_lock);
}

static void watch_say(const char *when, const mg_aot_census *c);

/* (The flag trace-aot-memory: the census every 5 s as well, the compile's course.) */
static MG_HOSTCB void watch_loop(void *unused)
{
    const bool trace = mg_flag("trace-aot-memory");
    u32 ticks = 0;
    (void)unused;
    while (W.running) {
        mg_sleep_ns(100000000ull);
        if (!W.running) break;
        watch_sample();
        if (trace && ++ticks % 50 == 0) {
            mg_aot_census c;
            mg_aot_census_take(&c, true);
            c.seconds = watch_seconds();
            watch_say("as it goes", &c);
        }
    }
}

static void watch_say(const char *when, const mg_aot_census *c)
{
    char line[1400], at[160];
    snprintf(at, sizeof(at), "of %s %s", W.what, when);
    mg_aot_census_say(line, sizeof(line), at, c);
    mg_info("art: %s", line);
}

void mg_aot_watch_begin(const char *what)
{
    mg_aot_census c;
    if (W.running) return;
    W.t0 = mg_time_monotonic_ns();
    snprintf(W.what, sizeof(W.what), "%s", what ? what : "");
    mg_aot_census_take(&c, true);
    watch_say("at its start", &c);
    mg_lock_acquire(&g_watch_lock);
    W.peak = c;
    W.peak_figure = mg_aot_census_figure(&c);
    mg_lock_release(&g_watch_lock);
    W.running = 1;
    W.thread = mg_thread_start(watch_loop, NULL, 64u << 10, "aot memory");
    if (!W.thread) W.running = 0;
}

/* How far the compile is (mg_aot.h). Written by the compile's thread, read by any. */
static mg_lock g_progress_lock = MG_LOCK_INIT;
static struct {
    bool on;
    u64 whole, before, one;            /* the work of all runs, of those over, of the one under way */
    const volatile u32 *permille;
    int most;                          /* said so far */
} A;

u64 mg_aot_work(u64 dex_bytes, const char *filter)
{
    const char *f = filter ? strrchr(filter, '=') : NULL;
    f = f ? f + 1 : "";
    return (dex_bytes >> 10) * (!strcmp(f, "speed") ? 10u : !strcmp(f, "speed-profile") ? 4u : 2u) + 1u;
}

void mg_aot_progress_plan(u64 work)
{
    mg_lock_acquire(&g_progress_lock);
    memset(&A, 0, sizeof(A));
    A.on = true;
    A.whole = work ? work : 1;
    mg_lock_release(&g_progress_lock);
}

void mg_aot_progress_one(const volatile u32 *permille, u64 work)
{
    mg_lock_acquire(&g_progress_lock);
    A.before += A.one;
    A.one = work;
    A.permille = permille;
    mg_lock_release(&g_progress_lock);
}

void mg_aot_progress_one_done(void) { mg_aot_progress_one(NULL, 0); }

void mg_aot_progress_end(void)
{
    mg_lock_acquire(&g_progress_lock);
    A.on = false;
    A.permille = NULL;
    mg_lock_release(&g_progress_lock);
}

int mg_aot_progress(void)
{
    int said = -1;
    mg_lock_acquire(&g_progress_lock);
    if (A.on) {
        const u32 one = A.permille ? *A.permille : 0;
        const u64 done = A.before * 1000u + A.one * (one > 1000u ? 1000u : one);
        /* (The whole is a guess -- a split's DEX counted, a run left out: never past the end, and never back.) */
        const u64 now = done / A.whole;
        if ((int)(now > 999u ? 999u : now) > A.most) A.most = (int)(now > 999u ? 999u : now);
        said = A.most;
    }
    mg_lock_release(&g_progress_lock);
    return said;
}

void mg_aot_watch_end(void)
{
    mg_aot_census c, peak;
    if (!W.thread) return;
    W.running = 0;
    mg_thread_join(W.thread);
    W.thread = NULL;
    watch_sample();
    mg_lock_acquire(&g_watch_lock);
    peak = W.peak;
    mg_lock_release(&g_watch_lock);
    watch_say("at its peak", &peak);
    mg_aot_census_take(&c, true);
    c.seconds = watch_seconds();
    watch_say("at its end", &c);
}
