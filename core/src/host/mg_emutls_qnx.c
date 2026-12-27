/*
 * gcc's emulated thread-local storage, made fast on QNX.
 *
 * QNX's gcc has no native TLS: every `__thread` variable of the core's (MG_THREAD_LOCAL: the Dalvik runtime's own thread,
 * the collector's flags, EGL's turns, ...) is reached through __emutls_get_address, which libgcc does with
 * pthread_getspecific -- 85 ns an access on the Leap (probe/tlsprobe.c), on paths the interpreter and the compiled code take
 * for every call and allocation. This is libgcc's function again, its layout kept (a variable's object, an index given on
 * first use, a per-thread array of pointers kept as a pthread key's value), with the per-thread array read straight from
 * QNX's thread storage: _cpupage_ptr->tls->__keydata[key], 12 ns (the same chain the guest's thread pointer is read by,
 * mg_host_posix.c, mg_guest_tp_chain). Defined here, it takes libgcc's place in the link.
 *
 * That is with all it reads in the nearest cache: ten words of as many lines of it, and in an app that starts most are not there -- 2.7% of the
 * processor's time in the Play Store's start, the calls themselves aside. So the way there is kept together: what is the same for every thread in one line of its own
 * (where the CPU page is, the key), and arrays all of one size, which need not be asked how long they are.
 */
#if defined(__QNXNTO__)

#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/storage.h>
#include <sys/syspage.h>

/* libgcc's own layout of a variable's control object (gcc/emutls.c). */
struct __emutls_object {
    size_t size;
    size_t align;
    union {
        uintptr_t offset;
        void *ptr;
    } loc;
    void *templ;
};

/* The per-thread array: arr[0] is how many slots follow it, SLOTS at least. */
#define SLOTS 480                                /* (more variables than the player has: one past them goes the long way) */
static struct {
    struct _thread_local_storage *volatile *tls; /* &_cpupage_ptr->tls, NULL until there is a key */
    unsigned key;
    int keyed;                                   /* 1 made, -1 could not be */
} g_way __attribute__((aligned(64)));
#define g_key g_way.key
#define g_keyed g_way.keyed
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static uintptr_t g_count;

static void thread_ended(void *p)
{
    void **arr = (void **)p;
    uintptr_t i, n;
    if (!arr) return;
    n = (uintptr_t)arr[0];
    for (i = 1; i <= n; i++)
        if (arr[i]) free(((void **)arr[i])[-1]);
    free(arr);
}

static void make_key(void)
{
    pthread_mutex_lock(&g_lock);
    if (!g_keyed) {
        pthread_key_t key;
        const int made = pthread_key_create(&key, thread_ended) == 0 ? 1 : -1;
        if (made > 0) g_key = (unsigned)key;
        g_keyed = made;
        __sync_synchronize();
        if (made > 0) g_way.tls = (struct _thread_local_storage *volatile *)&_cpupage_ptr->tls;
    }
    pthread_mutex_unlock(&g_lock);
}

/* A variable's storage for this thread, made the first time: aligned, its initial value copied (or zero). */
static void *made(struct __emutls_object *obj)
{
    size_t align = obj->align < sizeof(void *) ? sizeof(void *) : obj->align;
    char *raw = (char *)malloc(obj->size + align + sizeof(void *)), *p;
    if (!raw) abort();
    p = (char *)(((uintptr_t)raw + sizeof(void *) + align - 1) & ~(uintptr_t)(align - 1));
    ((void **)p)[-1] = raw;
    if (obj->templ) memcpy(p, obj->templ, obj->size);
    else memset(p, 0, obj->size);
    return p;
}

/* A variable's address where the short way did not find it: the key, the variable's index, the thread's array or the variable itself still to be made. */
static __attribute__((noinline)) void *long_way(struct __emutls_object *obj)
{
    uintptr_t index = __atomic_load_n(&obj->loc.offset, __ATOMIC_ACQUIRE);
    void **arr;
    if (g_keyed <= 0) make_key();
    if (g_keyed < 0) abort();
    if (!index) {
        pthread_mutex_lock(&g_lock);
        index = obj->loc.offset;
        if (!index) {
            index = ++g_count;
            __atomic_store_n(&obj->loc.offset, index, __ATOMIC_RELEASE);
        }
        pthread_mutex_unlock(&g_lock);
    }
    arr = (void **)pthread_getspecific(g_key);
    if (!arr || index > (uintptr_t)arr[0]) {
        uintptr_t old = arr ? (uintptr_t)arr[0] : 0, size = index + 32 < SLOTS ? SLOTS : index + 32;
        void **grown = (void **)realloc(arr, sizeof(void *) * (size + 1));
        if (!grown) abort();
        memset(grown + old + 1, 0, sizeof(void *) * (size - old));
        grown[0] = (void *)size;
        arr = grown;
        pthread_setspecific(g_key, arr);
    }
    if (!arr[index]) arr[index] = made(obj);
    return arr[index];
}

void *__emutls_get_address(struct __emutls_object *obj)
{
    /* (No barrier: with an index the array below is this thread's own, and what it holds this thread put there.) */
    const uintptr_t index = __atomic_load_n(&obj->loc.offset, __ATOMIC_RELAXED);
    struct _thread_local_storage *volatile *const at = g_way.tls;
    if (__builtin_expect(index - 1 < SLOTS && at != NULL, 1)) {
        struct _thread_local_storage *const t = *at;
        const unsigned key = g_way.key;
        if (__builtin_expect(key < t->__numkeys && t->__keydata != NULL, 1)) {
            void **const arr = (void **)t->__keydata[key];
            if (__builtin_expect(arr != NULL, 1)) {
                void *const v = arr[index];
                if (__builtin_expect(v != NULL, 1)) return v;
            }
        }
    }
    return long_way(obj);
}

#endif
