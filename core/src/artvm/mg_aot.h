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

/* ------------------------------------------------------------------------------------------------ the plan */

/*
 * What dex2oat is given (mg_aot_plan_for): its threads (-j), its heap's start and most (-Xms, -Xmx, MB), and a swap file for
 * the code it compiles (--swap-fd), which it takes for an app of 2 DEX files and 20 MB of DEX or more, or for any where
 * `swap_always` (the flag art-aot-swap-always: a test app's small compile tries it); and where the DEX is only verified,
 * its files `together` rather than one by one (--megler-dex-files-together). `weak`: a phone of WEAK_PHONE_MB or less. `physical`: the memory it went by, bytes (0: not known); `said`: where that came from ("the phone's", "the flag
 * art-aot-memory-<MB>'s").
 */
typedef struct mg_aot_plan {
    u32 threads;
    u32 heap_start_mb, heap_max_mb;
    bool swap, swap_always;
    bool together;
    bool weak;
    u64 physical;
    const char *said;
} mg_aot_plan;

/* A weak phone: 1.5 GB or less, as Windows counts it (the Lumia 650's 1 GB is 927 MB; the Lumia 930's 2 GB, 1.88 GB). */
#define MG_AOT_WEAK_PHONE_MB 1536u
/* A phone with room: for a thread on each of its cores, up to 8, where one of less has 4 at most, and for all classes of an
   app at once where they are only verified. 2.5 GB or more (the Lumia 950's six cores and 950 XL's eight, 3 GB each, 2.86
   as Windows counts them). */
#define MG_AOT_ROOMY_PHONE_MB 2560u

/*
 * The most the compile's heap may grow to: Android's, but for 32-bit iOS, whose process has some 500 MB of free addresses with ART
 * in it, the largest stretch 250, and ART asks for all of the heap at once and as much again to compact it into ("Failed
 * anonymous mmap", AIDA64 on the iPad 2). Reddit's 91 MB of DEX took 60.
 */
#if defined(__APPLE__)
#define MG_AOT_HEAP_MOST_MB 160u
#else
#define MG_AOT_HEAP_MOST_MB 512u
#endif

/* The plan for a phone of `physical` bytes (0: not known, as a phone of more) with `cores` processors (0: not known). */
void mg_aot_plan_for(u64 physical, u32 cores, mg_aot_plan *out);
/*
 * The plan here: by the machine's memory (mg_mem_physical; the flag art-aot-memory-<MB> to try another's), then the flags
 * art-aot-threads-<n> (1 to 8) and art-aot-no-swap. Said in `said` (one clause, for the log).
 */
void mg_aot_plan_here(mg_aot_plan *out, char *said, size_t cap);
/*
 * Whether the phone has memory for the code of a compile that has no swap file: `room` is what may be taken yet before the system ends an app for want of it (mg_mem_room; ~0
 * where the host does not say, and then the file is what it was), `dex` the bytes of the DEX files, `whole` whether all their code is made or what a profile names of it. Asked with
 * twice the DEX, whether it also has the memory for the file of that code, and for the last compile's, which are else read from its flash (--megler-in-memory).
 */
bool mg_aot_room_for_code(u64 room, u64 dex, bool whole);

/* ------------------------------------------------------------------------------------- the cut-off compiles */

/*
 * Whether a stamp file's text (compile_app's .megler) says a compile began and never ended: its process ended during it --
 * ": started", ": started out of sight", ": started out of sight again", or the base compiled and its splits not ("; splits
 * started"). An unfinished compile of another APK's counts as well.
 */
bool mg_aot_stamp_cut(const char *text, size_t n);
/* Whether it says that the app's base was compiled and its splits not all of them: "...; splits started", or as a start after it said so before ("...; the splits' compile ended unfinished"). */
bool mg_aot_splits_left(const char *text, size_t n);
/*
 * A split's compile begins: how many times it began before and its process ended in it, noted in the file `path` with one more (which goes as the compile ends). One that
 * ends every process it is compiled in is left out after two, and the splits after it are compiled.
 */
u32 mg_aot_split_begins(const char *path, u64 dex, const char *name);

/* How heavy the app's compile is: as the app's DEX and profile say (full), quickened only (light), or none any more. */
typedef enum { MG_AOT_FULL, MG_AOT_LIGHT, MG_AOT_NONE } mg_aot_level;

/* The light compile after this many cut off, and none after this many (two light ones cut off as well). */
#define MG_AOT_LIGHT_AFTER 2u
#define MG_AOT_NONE_AFTER 4u

/*
 * The level for an app whose compiles were cut off `cutoffs` times, by the flags art-aot-full and art-aot-light (`full`,
 * `light`; full wins); `why` says it, for the log (a literal).
 */
mg_aot_level mg_aot_level_for(u32 cutoffs, bool full, bool light, const char **why);

/* The app's count of cut-off compiles, kept in the file at `path` (beside its code); 0 where there is none. */
u32 mg_aot_cutoffs_read(const char *path);
bool mg_aot_cutoffs_write(const char *path, u32 cutoffs, const char *last);
/* Whether the last compile cut off was of an APK of `apk_size` bytes (its stamp, "apk <size> ...", said in the file). */
bool mg_aot_cutoffs_of_apk(const char *path, u64 apk_size);

/* ---------------------------------------------------------------------------- what the last compile's verifier found */

/*
 * An app is compiled again where Megler's framework or the boot image is another and its APK the same. What the verifier
 * found of its classes the last time is taken then where it still holds, by the notes that compile's vdex has (dex2oat's
 * --megler-verified-before; tools/android9-art/include/megler/verified_before.h) -- by the same rules of the verifier's
 * alone (gMeglerVerifierRules, libdex2oat's), and only as they were written: a class said verified that is not would run
 * unchecked. Where the vdex has the APK's DEX files too, those an APK holds compressed, the notes are in a file dex2oat
 * leaves for that beside it (--megler-verified; ".checks"), in the form of a vdex without them, with what else the next
 * compile needs. The app's stamp says both: "; verifier <rules> <the sum of the base's notes> <of the splits'>".
 *
 * mg_aot_verifier_same: whether the stamp file's text `was` (`n` bytes) speaks of such notes for a compile that `stamp`
 * begins -- of the same APK, and with `splits` of the same splits as well --, and in `sum` what their sum is to be (not 0).
 * Where it says that compile ended, they are beside the code; where it was cut off (mg_aot_stamp_cut), in the file put
 * aside for it.
 */
bool mg_aot_verifier_same(const char *was, size_t n, const char *stamp, const char *rules, bool splits, u64 *sum);
/* The sum (FNV-1a, 64 bits) of the vdex at `path`; 0 where there is none, or the APK's DEX files are in it, which does not
   say all the next compile needs. */
u64 mg_aot_vdex_sum(const char *path);
/* Such a vdex copied to `to` with its sum behind it (nothing of ART's reads past what its header names); and whether the
   file at `path` is one, whole. */
bool mg_aot_vdex_keep(const char *vdex, const char *to);
bool mg_aot_vdex_kept(const char *path);

/* ------------------------------------------------------------------------------- what the last compile's code still is */

/*
 * After an update of Megler's an app is compiled again: its APK is the same, the compiler and the boot image mostly as well,
 * and Megler's framework is another one, whose changes come to few of the app's methods. The others' code is taken from
 * what the last compile wrote (dex2oat's --megler-compiled-before; tools/android9-art/include/megler/compiled_before.h): by
 * the notes it left beside the code (--megler-notes), and by the facts of the framework it was compiled against and of
 * today's. dex2oat looks itself whether all of that fits; what it does not take it compiles.
 *
 * A framework's facts are in Megler's Android root (framework/arm/framework.facts, tools/android9-art-image.sh), and go with
 * it. So an app's compile leaves them for its next one in the folder that every app's compile has, <shared>/aot, as
 * framework-<their id>.facts, and beside them, in <package>.framework, which ones they are (mg_aot_facts_keep); what no
 * package names any more goes.
 */

/* Whether the last compile, of which `was` (`n` bytes) is the stamp file's text, was of the same DEX files as the one that
   `stamp` begins: the base's, or with `splits` the splits' too. */
bool mg_aot_same_dex(const char *was, size_t n, const char *stamp, bool splits);
/*
 * An app that is given another of its splits after it was compiled -- a feature module Google Play brings when the app asks
 * for it, TikTok Lite's own code among them -- has the base it had, and so that base's code. How much of the stamp file's
 * text `was` (`n` bytes) is what `stamp` says, where the splits' words alone are others; 0 where more is, or nothing.
 */
size_t mg_aot_same_but_splits(const char *was, size_t n, const char *stamp);
/*
 * Light code (MG_AOT_LIGHT: quickened alone), whole, of the very things `stamp` is of -- the DEX files, the splits, the libraries, the framework --, which a shell may have made before the whole: it is there in
 * half the time, and the verifier's finds in it are the whole compile's too. How much of the stamp file's text `was` (`n` bytes) says of what it is; 0 where it is no such code.
 */
size_t mg_aot_stamp_light(const char *was, size_t n, const char *stamp);
/* The id of the framework that a file of notes is of, or a file of facts; 0 where the file is neither. */
u64 mg_aot_framework_of(const char *path);
/* Where the facts of the framework `id` are for every app, in `aot`. */
char *mg_aot_facts_path(const char *aot, u64 id);
/* The facts at `facts` left in `aot` for the next compile of `package`; false where they could not be. */
bool mg_aot_facts_keep(const char *facts, const char *aot, const char *package);
/* `package` has no code that any are needed for. */
void mg_aot_facts_drop(const char *aot, const char *package);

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
 * The watch over a compile (compile_app's, compile_gms's): its census at its start said now, and then its figure asked
 * every 100 ms on a thread of its own until mg_aot_watch_end, which says the census at its peak and at its end. `what`:
 * which compile.
 */
void mg_aot_watch_begin(const char *what);
void mg_aot_watch_end(void);

/* ---------------------------------------------------------------------------------------- how far it is */

/*
 * How far the process's compile is (megler_compile_progress): its runs of dex2oat one after another -- the app's base, its
 * splits, Google Play services' APKs -- each a share of the whole by its work (mg_aot_work), and within one by dex2oat's own
 * count (gMeglerDex2oatProgress, thousandths, which it writes as its threads go over the classes).
 */
void mg_aot_progress_plan(u64 work);
/* A run of `work` begins, its count at `permille` (NULL: dex2oat says none); and is over, whatever came of it. */
void mg_aot_progress_one(const volatile u32 *permille, u64 work);
void mg_aot_progress_one_done(void);
/* None any more: the compile is over. */
void mg_aot_progress_end(void);
/* Thousandths of the whole, never less than said before; -1 where nothing compiles. */
int mg_aot_progress(void);
/* The work of a run by its DEX's bytes and its filter ("--compiler-filter=..."): compiled whole takes some five times what
   verified and quickened does, compiled by a profile some twice (under qemu: Telegram, the Play Store). */
u64 mg_aot_work(u64 dex_bytes, const char *filter);

#ifdef __cplusplus
}
#endif

#endif
