/*
 * Folders known by heart (mg_host_known.c), between it and mg_host_posix.c, which asks it before the system and tells it what
 * this process changes. BlackBerry 10 alone. The core declares such folders with mg_path_known (mg_host.h).
 */
#ifndef MG_HOST_KNOWN_H
#define MG_HOST_KNOWN_H

#include "mg_host.h"

#if defined(__QNXNTO__)
#include <pthread.h>

/* mg_host_posix.c's: a folder opened to be listed, and each entry but . and .. with its stat (NULL: gone meanwhile) until `fn` says no more. */
typedef bool (*mg_qnx_entry_fn)(const char *name, const mg_stat *st, void *ctx);
int mg_qnx_dir_open(const char *path, bool foreign, int *err);
void mg_qnx_dir_each(int dfd, const char *path, bool foreign, mg_qnx_entry_fn fn, void *ctx);

/* mg_host_common.c's: a folder was listed, for the flag trace-start. */
void mg_host_call_listed(const char *path, u64 began, u32 entries);

/* 1: what is there is *st; 0: nothing is, and *err says why; -1: the system is to be asked, and mg_known_told what it said, with *ticket (0: it need not be). */
int mg_known_stat(const char *path, mg_stat *st, int *err, u32 *ticket);
void mg_known_told(const char *path, u32 ticket, bool ok, const mg_stat *st, int err);
/* Whether it is known how the file is that is to be opened: *st, and the ticket for what the open says of it. No question to the system. */
bool mg_known_here(const char *path, mg_stat *st, u32 *ticket);
/* Before a file is opened that is not to be made: MG_E_NOENT or MG_E_ISDIR where that is known, else MG_E_OK. */
int mg_known_open(const char *path);
/* As mg_path_list_stat lists (cb with "." first where `self`): 1 done, 0 refused with *err, -1 the system is to be asked. */
int mg_known_list(const char *path, bool self, void (*cb)(const char *name, const mg_stat *st, void *user), void *user, int *err);

/* How often an entry was changed so far: taken before the system is asked how it is, and given back with the answer. */
u32 mg_known_ticket(const char *path);
/* What this process did, after it did it: a file open (its fstat), changed (its next question is the system's), taken away; a folder made; one moved to another name. */
void mg_known_is(const char *path, const mg_stat *st, int flags, u32 ticket);
void mg_known_closed(const char *path, const mg_stat *st, u32 ticket);
void mg_known_ask(const char *path);
void mg_known_refused(const char *path, int err, u32 ticket);        /* (an open's: the ticket of before it; else 0) */
void mg_known_gone(const char *path);
void mg_known_made_dir(const char *path);
void mg_known_moved(const char *from, const char *to);
/*
 * The file of that number was written, by this process; and how often it was by any of Megler's -- more often than it was, maybe, never
 * less --, for who keeps some of what is in it (mg_host_posix.c's reads ahead). False where another process's writes are not known.
 */
void mg_known_written(u64 id);
bool mg_known_writes(u64 id, u32 *n);
/* Whether a path lies in a folder that is known by heart. */
bool mg_known_root(const char *path);
/* fork: before it, the lock to be held over it; and in the copy (`whole`: it was held). */
pthread_mutex_t *mg_known_forking(void);
void mg_known_copied(bool whole);
#endif
#endif
