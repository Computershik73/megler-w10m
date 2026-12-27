/*
 * Android's shell and its commands for the app itself: Runtime.exec("getprop ro.product.model"), a ProcessBuilder's "sh", popen,
 * system. They are the adb daemon's own (mg_adb_shell.c, docs/ADB.md): there is no /system/bin with programs to start, so what an
 * app asks of one is done by the core, as the app itself, on a thread of the app's process, with the descriptors the program
 * would have had. A command that runs so has a pid (18000 and up), which the app waits for and kills as a child's.
 *
 * Android has these commands, and an app's use of them is ordinary: the phone's properties, a file of /proc, whether a host
 * answers (ping). A program that is not here is not there for the app either, su among them: exec's answer stays ENOENT.
 * The flag no-shell leaves all of it out: every program is ENOENT then, as up to 0.1.0.1014.
 */
#ifndef MG_SH_H
#define MG_SH_H

#include "../mg_base.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Whether a program an app names is one of these: "getprop", "/system/bin/sh". (Not another folder's of the same name.) */
bool mg_sh_has(const char *prog);
/*
 * Starts one: its words as exec has them ("sh", "-c", "ls | wc -l"), its standard input, output and error the guest's descriptors
 * (-1: none), which are its own from here on and are closed at its end (one given twice, once); `cwd` the folder it starts in, NULL
 * for the app's. Its pid; -1 with the guest's errno when it could not be started (the descriptors are closed then as well).
 */
int mg_sh_start(char *const *argv, int in, int out, int err, const char *cwd, const char *how);
/* The same on the calling thread, to its end, with descriptors that stay the caller's: its exit status (a forked child's exec). */
int mg_sh_main(char *const *argv, int in, int out, int err, const char *cwd);
/* waitpid's and kill's of such a pid. Wait: the pid with its wait status, 0 while it runs and `nohang`, -1 when it is none of these. */
int mg_sh_wait(int pid, bool nohang, int *status);
bool mg_sh_kill(int pid, int sig);
/* The API level "getprop ro.build.version.sdk" answers: the one the app's Java is told, where its native code is told another (mg_java.c, native_level). */
void mg_sh_set_sdk(int level);

#ifdef __cplusplus
}
#endif

#endif
