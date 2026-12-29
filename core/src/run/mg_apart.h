/*
 * Google Play services out of the process of an app that needs its addresses.
 *
 * On Android a game has Google Play services beside it, in a process of theirs. Here they run in the app's own as a rule
 * (docs/MICROG.md), their code, heap and threads some 250 MB of its 2 GB of addresses: Subway Surfers on an HP Elite x3 ended
 * 90 s after its start with them in it, 32 MB left, and plays on with 150 MB to spare where they run in their package's own
 * process (megler.MicroG.remote, the way of the flag gms-process). An app that has run out of addresses so has them there from
 * its next start on: that is noted in its data as it happens (gms-apart.txt), for the process seldom lives on.
 *
 * It is let go of where it does not do: three starts in a row that ended with a fault within a minute, and their addresses not the
 * reason, or twelve that were only short. Another version of Megler's tries again. The flag no-gms-process: never; nor where the
 * shell can start no other app's process.
 */
#ifndef MG_APART_H
#define MG_APART_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Whether this app is to have them so: its addresses ran out in an earlier run. */
bool mg_apart_wanted(void);
/* A run that has them so begins: counted, till it has lasted a minute (mg_apart_tick) or its own addresses ran short. */
void mg_apart_begins(void);
/* The app ends with a fault, or its own abort: counted for more than a start that was only short. */
void mg_apart_faulted(void);
/* They run in this process: from now on a want of addresses is theirs too. */
void mg_apart_hosted(void);
/* The addresses are out, or all but: an allocation of `kb` was refused, or (0) few are left. Noted once in a run. */
void mg_apart_short(const char *how, u32 kb);
/* Every few seconds. */
void mg_apart_tick(void);
/*
 * Whether the app, which is ending with a fault or its own abort, is to be started again at once: this run noted that its addresses
 * ran out, so the next one is another. Once in a run; what the user has put away stays away.
 */
bool mg_apart_starts_again(void);

/* For the tests: the note's file (NULL: the app's data), Megler's version, and how many seconds are a minute; all as at the process's start. */
void mg_apart_test(const char *file, const char *version, int minute);

#ifdef __cplusplus
}
#endif

#endif
