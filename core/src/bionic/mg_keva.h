/* Keva, the store of settings of ByteDance's apps, asked for a name (mg_keva.c). */
#ifndef MG_KEVA_H
#define MG_KEVA_H

struct mg_lib;

/* The app's libkeva.so is mapped and about to be linked: from now on this is where it is asked for a name. */
void mg_keva_meets(struct mg_lib *lib);

/* The names gone through so far, and how often a store was. (The tests'.) */
void mg_keva_count(unsigned *asked, unsigned long long *names);

#endif
