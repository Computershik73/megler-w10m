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
 * The watch: its thread samples the figure every 100 ms, and takes the whole census -- the largest mappings with it -- at
 * each new most. What lives a tenth of a second or less may fall between two samples; Windows' own count of the most the
 * process committed (commit_peak) is in every line.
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
    mg_aot_census_take(&c, false);
    if (mg_aot_census_figure(&c) <= W.peak_figure) return;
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
