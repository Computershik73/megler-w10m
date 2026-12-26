/*
 * libvpx's threads in the desktop packages' core (MG_CORE_ELF): that ELF is compiled for Android's ABI, so that libvpx takes
 * it for a system with POSIX's threads, and there is none under it, only the host layer Megler.exe has (docs/DESKTOP.md).
 * What libvpx calls of <pthread.h>, <semaphore.h> and sysconf is here, on the host's futexes and threads (mg_vpx_threads.c),
 * each object in the memory its Android type has: a word is enough. Included first by each of libvpx's files
 * (mg_vpx_config.h); in the other builds, which have such threads or are Windows', it is nothing.
 */
#ifndef MG_VPX_THREADS_H
#define MG_VPX_THREADS_H

#if defined(MG_CORE_ELF)
#include <pthread.h>
#include <semaphore.h>

int mg_vpx_mutex_init(pthread_mutex_t *m, const pthread_mutexattr_t *a);
int mg_vpx_mutex_destroy(pthread_mutex_t *m);
int mg_vpx_mutex_lock(pthread_mutex_t *m);
int mg_vpx_mutex_trylock(pthread_mutex_t *m);
int mg_vpx_mutex_unlock(pthread_mutex_t *m);
int mg_vpx_cond_init(pthread_cond_t *c, const pthread_condattr_t *a);
int mg_vpx_cond_destroy(pthread_cond_t *c);
int mg_vpx_cond_wait(pthread_cond_t *c, pthread_mutex_t *m);
int mg_vpx_cond_signal(pthread_cond_t *c);
int mg_vpx_cond_broadcast(pthread_cond_t *c);
int mg_vpx_thread_create(pthread_t *t, const pthread_attr_t *a, void *(*fn)(void *), void *arg);
int mg_vpx_thread_join(pthread_t t, void **value);
int mg_vpx_once(pthread_once_t *once, void (*fn)(void));
int mg_vpx_sem_init(sem_t *s, int shared, unsigned value);
int mg_vpx_sem_destroy(sem_t *s);
int mg_vpx_sem_wait(sem_t *s);
int mg_vpx_sem_post(sem_t *s);
long mg_vpx_processors(void);

#define pthread_mutex_init mg_vpx_mutex_init
#define pthread_mutex_destroy mg_vpx_mutex_destroy
#define pthread_mutex_lock mg_vpx_mutex_lock
#define pthread_mutex_trylock mg_vpx_mutex_trylock
#define pthread_mutex_unlock mg_vpx_mutex_unlock
#define pthread_cond_init mg_vpx_cond_init
#define pthread_cond_destroy mg_vpx_cond_destroy
#define pthread_cond_wait mg_vpx_cond_wait
#define pthread_cond_signal mg_vpx_cond_signal
#define pthread_cond_broadcast mg_vpx_cond_broadcast
#define pthread_create mg_vpx_thread_create
#define pthread_join mg_vpx_thread_join
#define pthread_once mg_vpx_once
#define pthread_self() ((pthread_t)0)
#define pthread_setname_np(thread, name) ((void)(name), 0)     /* (each is named as it is made) */
#define sem_init mg_vpx_sem_init
#define sem_destroy mg_vpx_sem_destroy
#define sem_wait mg_vpx_sem_wait
#define sem_post mg_vpx_sem_post
#define sysconf(what) mg_vpx_processors()                      /* (asked for the processors alone) */
#endif

#endif
