/* What libvpx calls of POSIX's threads in the desktop packages' core, on the host's futexes and threads: mg_vpx_threads.h. */
#include "mg_vpx_threads.h"

#if defined(MG_CORE_ELF)
#undef pthread_once
#include "../host/mg_host.h"
#include "../mg_base.h"

#include <errno.h>

#define FOREVER 0                      /* (mg_futex_wait's: no time at which it gives up) */

/* Each object's first word: a mutex' 0 free, 1 taken, 2 taken with others waiting; a condition's count of its signals; a semaphore's value. */
#define WORD(object) ((volatile i32 *)(void *)(object))
_Static_assert(sizeof(pthread_mutex_t) >= sizeof(i32) && sizeof(pthread_cond_t) >= sizeof(i32) && sizeof(sem_t) >= sizeof(i32) && sizeof(pthread_once_t) >= sizeof(i32) &&
                   sizeof(pthread_t) >= sizeof(void *), "a word in each");

int mg_vpx_mutex_init(pthread_mutex_t *m, const pthread_mutexattr_t *a)
{
    (void)a;
    mg_atomic_xchg(WORD(m), 0);
    return 0;
}

int mg_vpx_mutex_destroy(pthread_mutex_t *m) { (void)m; return 0; }

int mg_vpx_mutex_trylock(pthread_mutex_t *m) { return mg_atomic_cas(WORD(m), 0, 1) == 0 ? 0 : EBUSY; }

int mg_vpx_mutex_lock(pthread_mutex_t *m)
{
    if (mg_atomic_cas(WORD(m), 0, 1) == 0) return 0;
    while (mg_atomic_xchg(WORD(m), 2) != 0) mg_futex_wait(WORD(m), 2, FOREVER);
    return 0;
}

int mg_vpx_mutex_unlock(pthread_mutex_t *m)
{
    if (mg_atomic_xchg(WORD(m), 0) == 2) mg_futex_wake(WORD(m), false);
    return 0;
}

int mg_vpx_cond_init(pthread_cond_t *c, const pthread_condattr_t *a)
{
    (void)a;
    mg_atomic_xchg(WORD(c), 0);
    return 0;
}

int mg_vpx_cond_destroy(pthread_cond_t *c) { (void)c; return 0; }

int mg_vpx_cond_wait(pthread_cond_t *c, pthread_mutex_t *m)
{
    const i32 seen = *WORD(c);
    mg_vpx_mutex_unlock(m);
    mg_futex_wait(WORD(c), seen, FOREVER);
    mg_vpx_mutex_lock(m);
    return 0;
}

int mg_vpx_cond_signal(pthread_cond_t *c)
{
    mg_atomic_add(WORD(c), 1);
    mg_futex_wake(WORD(c), false);
    return 0;
}

int mg_vpx_cond_broadcast(pthread_cond_t *c)
{
    mg_atomic_add(WORD(c), 1);
    mg_futex_wake(WORD(c), true);
    return 0;
}

typedef struct started {
    void *(*fn)(void *);
    void *arg;
} started;

static MG_HOSTCB void run(void *p)
{
    const started s = *(started *)p;
    free(p);
    s.fn(s.arg);
}

int mg_vpx_thread_create(pthread_t *t, const pthread_attr_t *a, void *(*fn)(void *), void *arg)
{
    started *s = (started *)malloc(sizeof(*s));
    mg_thread *made;
    (void)a;
    if (!s) return ENOMEM;
    s->fn = fn;
    s->arg = arg;
    made = mg_thread_start(run, s, (size_t)1 << 20, "libvpx");
    if (!made) {
        free(s);
        return EAGAIN;
    }
    *t = (pthread_t)(mg_addr)made;
    return 0;
}

int mg_vpx_thread_join(pthread_t t, void **value)
{
    if (value) *value = NULL;
    mg_thread_join((mg_thread *)(mg_addr)t);
    return 0;
}

int mg_vpx_once(pthread_once_t *once, void (*fn)(void))
{
    volatile i32 *w = WORD(once);
    i32 was = mg_atomic_cas(w, PTHREAD_ONCE_INIT, 1);
    if (was == PTHREAD_ONCE_INIT) {
        fn();
        mg_atomic_xchg(w, 2);
        mg_futex_wake(w, true);
    } else {
        while (*w != 2) mg_futex_wait(w, 1, FOREVER);
    }
    return 0;
}

int mg_vpx_sem_init(sem_t *s, int shared, unsigned value)
{
    (void)shared;
    mg_atomic_xchg(WORD(s), (i32)value);
    return 0;
}

int mg_vpx_sem_destroy(sem_t *s) { (void)s; return 0; }

int mg_vpx_sem_wait(sem_t *s)
{
    for (;;) {
        const i32 n = *WORD(s);
        if (n > 0) {
            if (mg_atomic_cas(WORD(s), n, n - 1) == n) return 0;
        } else {
            mg_futex_wait(WORD(s), n, FOREVER);
        }
    }
}

int mg_vpx_sem_post(sem_t *s)
{
    mg_atomic_add(WORD(s), 1);
    mg_futex_wake(WORD(s), false);
    return 0;
}

long mg_vpx_processors(void) { return mg_cpu_count(); }
#endif
