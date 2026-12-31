/*
 * How much of the storage an app takes, as Android's Storage page and an app's App info say it: its code, its data and its
 * cache (android.app.usage.StorageStatsManager; megler_storage_used in megler.h).
 *
 * An app's private files are in its own package's LocalState, which no other package can read: Android's Settings, a
 * package of its own, cannot measure them. So each app measures itself, on a thread of the lowest priority some time after
 * its start and again as it goes to the background, and leaves what it found in the shared storage's folder,
 * <storage_dir>/apps/<package>/storage.txt. What is in the shared folders -- its APK, its part of /sdcard -- anyone measures.
 *
 *   code    the APK and its splits; the native libraries, unpacked (data/lib); the code compiled from it (dalvik-cache, and
 *           the DEX files inflated beside the data)
 *   cache   what Clear Cache takes: data/cache, data/code_cache, jit-cache, ld-cache, Android/data/<package>/cache
 *   data    everything else of its private files and of its own part of the shared storage, its Android/obb in it
 */
#ifndef MEGLER_STORAGE_USE_H
#define MEGLER_STORAGE_USE_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct mg_storage_use {
    u64 apk;               /* the APK and its splits; part of code */
    u64 code, data, cache; /* data is without the cache */
    i64 measured_ms;       /* when the app's private files were measured (since 1970); 0: never, and what is above has none of them */
    u64 private_code, private_data, private_cache;   /* of the three, what is in its private files */
    u64 shared;            /* and of data and cache, what is in its part of the shared storage */
    bool elsewhere;        /* its private files are on another volume than the shared storage (a memory card) */
} mg_storage_use;

/* The sizes of a folder's files, all the way down; 0 where there is none. Links of the shell's are not followed. */
u64 mg_storage_tree(const char *path);
/*
 * What `package` takes. Its private files are measured now where they are this process's to read: under data_dir, or a Google
 * Play services' in the shared folder; else they are as the app's record says. `apk` its APK on the host, NULL where the
 * caller does not know it: as the record says. False when nothing at all is known of the package.
 */
bool mg_storage_use_read(const char *data_dir, const char *storage_dir, const char *package, const char *apk, mg_storage_use *out);
/* `package`, whose private files are under data_dir, measured now and its record written; `out` may be NULL. False where the record could not be written. */
bool mg_storage_use_measure(const char *data_dir, const char *storage_dir, const char *package, const char *apk, mg_storage_use *out);
/*
 * What Clear cache and Clear data asked of the app's next start (mg_run_clear_cache_if_asked, mg_run_clear_data_if_asked) done
 * now, in the app's own process, then measured. With `running`, its code runs here: its cache goes from under it, as
 * Android's does, and an ask for its data stays for its next start. True when nothing asked is left.
 */
bool mg_storage_use_settle(const char *data_dir, const char *storage_dir, const char *package, const char *apk, bool running);
/* The app starts here (mg_run_start): it is measured on a thread of its own, once a while after this and when it is out of sight (mg_storage_use_paused: `paused`; false, seen again). */
void mg_storage_use_watch(const char *package, const char *apk);
void mg_storage_use_paused(bool paused);
/*
 * How long until the watched app is to be measured, in nanoseconds, 0 now, MG_STORAGE_USE_NOT_YET until something of it changes (mg_storage_use.c, "When"). All on the monotonic clock: `started` when the app
 * was, `paused` since when it is out of sight (0: it is not), `measured` when it last was (0 never). `runs_on`: the host lets an app run on behind others.
 */
#define MG_STORAGE_USE_NOT_YET (~(u64)0)
u64 mg_storage_use_due(bool runs_on, u64 now, u64 started, u64 paused, u64 measured);
/* The watched app measured on this thread (its code compiled, and the process about to end). */
void mg_storage_use_now(void);

#ifdef __cplusplus
}
#endif

#endif
