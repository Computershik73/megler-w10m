/*
 * The app's code compiled ahead of time (artvm/mg_artvm.c, compile_app): what dex2oat is given by the phone's memory, the
 * compiles that their process's end cut off, counted, and the lighter compile after them, and the compile process's memory
 * said as it goes. Apart from mg_artvm.c, which is 32-bit ARM's alone, so that every host's tests try it.
 */
#ifndef MG_AOT_H
#define MG_AOT_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ------------------------------------------------------------------------------------------ the census */

/* The compile process's memory at a moment (mg_aot_census_take). */
typedef struct mg_aot_census {
    double seconds;                    /* since the watch began */
    bool commit_said;                  /* the host says the process's commit (Windows) */
    u64 commit_private, commit_shared; /* the process's own, and of the sections it made ((u64)-1: not said) */
    bool peak_said;
    u64 commit_peak;                   /* the most of its own so far, as Windows keeps it */
    u64 limit;                         /* what Windows allows the app now (0: not said) */
    u64 anon, copies;                  /* the app's mappings committed: anonymous, and copies of files */
    u64 zero_mapped, zero_touched;     /* ART's spaces committed as touched: mapped so, and touched */
    u64 views_files, views_shm;        /* views of files and of shared memory: addresses, not commit */
    u32 shared_views;                  /* writable views of files made so far */
    u64 malloc_bytes;                  /* the app's malloc */
    char largest[700];                 /* the largest mappings (mg_mmap_census), or empty */
} mg_aot_census;

void mg_aot_census_take(mg_aot_census *c, bool largest);
/* The figure the peak goes by: the process's commit where the host says it, the layer's own count elsewhere. */
u64 mg_aot_census_figure(const mg_aot_census *c);
/* The census said in `out`: "the compile's memory <when>, <seconds> s in: ..." (`when`: "of com.spotify.music at its peak"). */
void mg_aot_census_say(char *out, size_t cap, const char *when, const mg_aot_census *c);

/*
 * The watch over a compile (compile_app's, compile_gms's): its census at its start said now, and then sampled every 100 ms
 * on a thread of its own until mg_aot_watch_end, which says it at its peak and at its end. `what`: which compile.
 */
void mg_aot_watch_begin(const char *what);
void mg_aot_watch_end(void);

#ifdef __cplusplus
}
#endif

#endif
