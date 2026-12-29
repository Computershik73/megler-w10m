/* Google Play services out of the process of an app that needs its addresses: see mg_apart.h. */
#include "mg_apart.h"
#include "mg_run.h"
#include "../host/mg_host.h"
#include "../mg_core.h"
#include "../../include/megler.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

const char *megler_data_dir(void);

/*
 * How much is too much: a start that did not last a minute counts one, and three more where the app ended with a fault or its own abort -- three of those in a row, or twelve that
 * whoever plays cut short. (Three short ones of any kind were enough until 2026-12-29: a game looked at and put away three times had them in its own process again, for good, and
 * ended at every start of an evening; Arknights on an HP Elite x3.)
 */
#define STARTS_MOST 12u
#define A_FAULT 3u

static struct {
    const char *file, *version;        /* the tests' (mg_apart_test) */
    u64 minute;
    volatile i32 hosted, noted;
    volatile i32 again;                /* noted in this run, and not started again for it yet */
    volatile u64 began;                /* a run that has them in their own process, not a minute old yet */
} A = { NULL, NULL, 60000000000ull, 0, 0, 0, 0 };

typedef struct {
    bool wanted, refused;
    u32 starts;                        /* those in a row that did not last */
    char version[32];                  /* Megler's, that noted it */
    char why[200];
} apart_note;

/* (The package's own: megler_version() is "0.1" for all of them, and what one Megler had refused every later one refused as well.) */
static const char *version(void)
{
    const char *package = mg_run_config()->package_version;
    return A.version ? A.version : package && package[0] ? package : megler_version();
}

/* Whether another app's process can be started from here at all (megler_system_host.background_app; the tests' other process is there by itself). */
static bool can(void) { return A.file || mg_run_config()->system.background_app || mg_flag("ipc-host-scan"); }

static char *note_path(void)
{
    const char *dir = megler_data_dir();
    if (A.file) return mg_strdup(A.file);
    return dir && dir[0] ? mg_sprintf("%s/gms-apart.txt", dir) : NULL;
}

static void note_read(apart_note *n)
{
    char *path = note_path(), state[16] = "", *line;
    size_t size = 0;
    u8 *text = path ? mg_file_read_all(path, &size) : NULL;
    memset(n, 0, sizeof(*n));
    if (text && size && size < 4096) {
        char *s = (char *)mg_alloc(size + 1);
        memcpy(s, text, size);
        if (sscanf(s, "apart %15s starts %u megler %31s", state, &n->starts, n->version) == 3) {
            n->wanted = !strcmp(state, "wanted");
            n->refused = !strcmp(state, "refused");
            line = strchr(s, '\n');
            if (line) snprintf(n->why, sizeof(n->why), "%.*s", (int)strcspn(line + 1, "\r\n"), line + 1);
        }
        free(s);
    }
    free(text);
    free(path);
}

static void note_write(const apart_note *n)
{
    char *path = note_path(), *s;
    if (!path) return;
    s = mg_sprintf("apart %s starts %u megler %s\n%s\n", n->refused ? "refused" : "wanted", (unsigned)n->starts, n->version[0] ? n->version : version(), n->why);
    if (!mg_file_write_all(path, s, strlen(s))) mg_warn("gms: that Google Play services are to run in a process of their own could not be noted (%s)", path);
    free(s);
    free(path);
}

bool mg_apart_wanted(void)
{
    apart_note n;
    if (!can() || mg_flag("no-gms-process")) return false;
    note_read(&n);
    if (n.refused && strcmp(n.version, version()) != 0) {
        /* (Written at once: what that start comes to is counted by the note.) */
        n.refused = false;
        n.wanted = true;
        n.starts = 0;
        snprintf(n.version, sizeof(n.version), "%s", version());
        note_write(&n);
    }
    if (!n.wanted) return false;
    if (n.starts >= STARTS_MOST) {
        n.wanted = false;
        n.refused = true;
        snprintf(n.version, sizeof(n.version), "%s", version());
        note_write(&n);
        mg_info("gms: Google Play services run in this app's process again, until another Megler comes: with them in their own it did not last a minute time after time");
        return false;
    }
    mg_info("gms: Google Play services are to run in a process of their own for this app, which needs its addresses: %s", n.why);
    return true;
}

void mg_apart_begins(void)
{
    apart_note n;
    note_read(&n);
    if (!n.wanted) return;
    n.starts++;
    note_write(&n);
    A.began = mg_time_monotonic_ns();
}

void mg_apart_hosted(void) { mg_atomic_xchg(&A.hosted, 1); }

/* The run that began so has done what it was to: its next start is not counted against it. */
static void lasted(void)
{
    apart_note n;
    A.began = 0;
    note_read(&n);
    if (!n.wanted || !n.starts) return;
    n.starts = 0;
    note_write(&n);
}

void mg_apart_faulted(void)
{
    apart_note n;
    if (!A.began) return;
    A.began = 0;
    note_read(&n);
    if (!n.wanted) return;
    n.starts += A_FAULT;
    note_write(&n);
}

void mg_apart_tick(void)
{
    const u64 began = A.began;
    if (began && mg_time_monotonic_ns() - began >= A.minute) lasted();
}

void mg_apart_short(const char *how, u32 kb)
{
    u32 free_mb = 0, largest = 0, reserved = 0, committed = 0;
    apart_note n;
    /* (With them elsewhere already: the addresses were the reason, whatever comes now.) */
    if (A.began) lasted();
    if (!A.hosted || mg_atomic_xchg(&A.noted, 1)) return;
    if (!can() || mg_flag("no-gms-process")) return;
    note_read(&n);
    if (n.wanted || (n.refused && !strcmp(n.version, version()))) return;
    mg_host_address_space(&free_mb, &largest, &reserved, &committed);
    memset(&n, 0, sizeof(n));
    n.wanted = true;
    snprintf(n.version, sizeof(n.version), "%s", version());
    if (kb) snprintf(n.why, sizeof(n.why), "%s of %u KB was refused, with %u MB of addresses free in stretches of %u MB at most", how, (unsigned)kb, (unsigned)free_mb, (unsigned)largest);
    else snprintf(n.why, sizeof(n.why), "%s: %u MB of addresses free in stretches of %u MB at most", how, (unsigned)free_mb, (unsigned)largest);
    note_write(&n);
    mg_atomic_xchg(&A.again, 1);
    mg_info("gms: %s, Google Play services in the app's process: from its next start on they run in their own (gms-apart.txt; the flag no-gms-process: never)", n.why);
}

bool mg_apart_starts_again(void) { return mg_atomic_xchg(&A.again, 0) && !mg_run_paused(); }

void mg_apart_test(const char *file, const char *ver, int minute)
{
    A.file = file;
    A.version = ver;
    A.minute = minute > 0 ? (u64)minute * 1000000000ull : 60000000000ull;
    A.hosted = A.noted = A.again = 0;
    A.began = 0;
}
