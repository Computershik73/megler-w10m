/*
 * Megler's Java API over Android's ART: handles for ART's objects, and ART's calls of Megler's C natives (mg_artvm.h).
 */
#include "../run/mg_run.h"
#include "mg_artvm.h"
#include "../../include/megler.h"

#include <stdlib.h>
#include <string.h>

#include <stdio.h>

#include "../bionic/mg_bionic.h"
#include "../bionic/mg_fd.h"
#include "../mg_core.h"
#include "../host/mg_host.h"
#include "../ld/mg_ld.h"
#include "../ld/mg_ld_internal.h"
#include "../zip/mg_zip.h"
#include "../apk/mg_apk.h"
#include "mg_aot.h"
#if defined(__APPLE__)
#include "../host/darwin/mg_darwin_malloc.h"
#endif

/* mg_libc_mem.c: the boot image's addresses held again after dex2oat's runtime (compile_app). */
void mg_mmap_hold_for_art_again(void);
/* mg_libc_mem.c: the boot image's addresses given back where ART is not chosen (mg_artvm_set_root). */
void mg_mmap_hold_for_art_drop(void);
/* The boot image's code of ART's files at `root` copied to its place now, on another thread, where the host is one for which that saves the main thread the time (bionic/mg_libc_mem.c). */
void mg_mmap_art_ahead(const char *root);
/* The places the app's own image (beside its compiled code) was made for, its own and the code's, held for ART from now on; and what of them it has not asked for given back. */
void mg_mmap_art_app(const char *host_code, const char *code);
bool mg_mmap_art_gms(const char *host_code, const char *code);
void mg_mmap_art_app_opened(void);
/* What was held so for the framework's own images and not asked for by the time ART has started: anyone's again. */
void mg_mmap_art_started(void);
#if MG_ARCH_ARM32
static void own_profile_begin(void);
#endif

#if MG_ARCH_ARM32

/* ---------------------------------------------------------------- JNI, by index (libnativehelper/include_jni/jni.h) */

typedef void *jref;

enum {
    J_FindClass = 6, J_GetSuperclass = 10, J_Throw = 13, J_ThrowNew = 14, J_ExceptionOccurred = 15, J_ExceptionDescribe = 16,
    J_ExceptionClear = 17, J_PushLocalFrame = 19, J_PopLocalFrame = 20, J_NewGlobalRef = 21, J_DeleteGlobalRef = 22,
    J_DeleteLocalRef = 23, J_IsSameObject = 24, J_NewLocalRef = 25, J_AllocObject = 27, J_NewObjectA = 30, J_GetObjectClass = 31,
    J_IsInstanceOf = 32, J_GetMethodID = 33, J_CallMethodA0 = 36, J_GetFieldID = 94, J_GetField0 = 95, J_SetField0 = 104,
    J_GetStaticMethodID = 113, J_CallStaticMethodA0 = 116, J_GetStaticFieldID = 144, J_GetStaticField0 = 145,
    J_SetStaticField0 = 154, J_NewString = 163, J_GetStringLength = 164, J_NewStringUTF = 167,
    J_GetStringUTFLength = 168, J_GetArrayLength = 171, J_NewObjectArray = 172, J_GetObjectArrayElement = 173,
    J_SetObjectArrayElement = 174, J_NewPrimArray0 = 175, J_GetPrimArrayRegion0 = 199, J_SetPrimArrayRegion0 = 207,
    J_RegisterNatives = 215, J_MonitorExit = 218, J_GetStringRegion = 220, J_GetStringUTFRegion = 221,
    J_GetPrimitiveArrayCritical = 222, J_ReleasePrimitiveArrayCritical = 223, J_NewWeakGlobalRef = 226, J_DeleteWeakGlobalRef = 227, J_ExceptionCheck = 228,
    J_NewDirectByteBuffer = 229, J_GetDirectBufferAddress = 230, J_GetDirectBufferCapacity = 231,
};
/* JNIInvokeInterface: the JavaVM's. */
enum { V_AttachCurrentThread = 4, V_DetachCurrentThread = 5, V_GetEnv = 6, V_AttachCurrentThreadAsDaemon = 7 };

/* The order JNI's typed families follow: Object, Boolean, Byte, Char, Short, Int, Long, Float, Double, Void. */
static int type_index(char t)
{
    switch (t) {
    case 'L': case '[': return 0;
    case 'Z': return 1; case 'B': return 2; case 'C': return 3; case 'S': return 4; case 'I': return 5;
    case 'J': return 6; case 'F': return 7; case 'D': return 8; default: return 9;
    }
}
static const char k_prims[] = "ZBCSIJFD";                 /* a primitive's index in the array families */
static int prim_index(char t) { const char *p = strchr(k_prims, t); return p && t ? (int)(p - k_prims) : -1; }
static int prim_size(char t)
{
    switch (t) { case 'Z': case 'B': return 1; case 'C': case 'S': return 2; case 'J': case 'D': return 8; default: return 4; }
}

#define FN(env, i) (((mg_addr *)*(mg_addr *)(env))[i])
#define VMFN(vm, i) (((mg_addr *)*(mg_addr *)(vm))[i])
/* Floats and doubles cross as their bits (softfp): every function below takes and returns words. */
typedef u32 (*f_w_e)(void *);
typedef jref (*f_r_es)(void *, const char *);
typedef jref (*f_r_er)(void *, jref);
typedef void (*f_v_pp)(void *, void *);
typedef void (*f_v_ii)(int, int);
typedef void (*f_v_er)(void *, jref);
typedef u32 (*f_w_err)(void *, jref, jref);
typedef jref (*f_r_errs)(void *, jref, const char *, const char *);
typedef u32 (*f_w_errs)(void *, jref, const char *);
typedef u32 (*f_w_erra)(void *, jref, jref, const void *);
typedef u64 (*f_d_erra)(void *, jref, jref, const void *);
typedef void (*f_v_erra)(void *, jref, jref, const void *);
typedef u32 (*f_w_err0)(void *, jref, jref);
typedef u64 (*f_d_err0)(void *, jref, jref);
typedef void (*f_v_errw)(void *, jref, jref, u32);
typedef void (*f_v_errd)(void *, jref, jref, u64);
typedef jref (*f_r_ew)(void *, u32);
typedef jref (*f_r_ewrr)(void *, u32, jref, jref);
typedef jref (*f_r_erra)(void *, jref, jref, const void *);
typedef jref (*f_r_erw)(void *, jref, u32);
typedef void (*f_v_erwr)(void *, jref, u32, jref);
typedef void (*f_v_erwwp)(void *, jref, u32, u32, void *);
typedef jref (*f_r_epw)(void *, const u16 *, u32);
typedef u32 (*f_w_erpw)(void *, jref, const void *, u32);
typedef u32 (*f_w_vpp)(void *, void **, void *);
typedef u32 (*f_w_vpw)(void *, void **, u32);
typedef jref (*f_r_epd)(void *, void *, u64);
typedef void *(*f_p_er)(void *, jref);
typedef u64 (*f_d_er)(void *, jref);
typedef void *(*f_p_erp)(void *, jref, u8 *);
typedef void (*f_v_erpw)(void *, jref, void *, u32);

/* ---------------------------------------------------------------- the layer's state */

/*
 * A handle's life: made with a global reference (strong), it keeps its object while it is used. A sweep (sweep(), when
 * many are strong) lets go of the strong reference of each not used for two sweeps and not in a root C keeps
 * (mg_artvm_add_root), keeping a weak one; used again, it is strong again; when ART has collected the object (the weak
 * reference cleared), the handle is freed. As the dvm collected what C held without a root, so does this.
 */
typedef struct art_obj {
    mg_jobj o;                     /* first: an mg_jobj * is an art_obj * */
    jref ref;                      /* the reference JNI calls are given: `strong` or `weak` */
    jref strong, weak;             /* a global reference while used; a weak global one once let go of */
    u32 used;                      /* the sweep count when last used */
    i32 hash;                      /* System.identityHashCode */
    struct art_obj *next;          /* in its bucket */
    char etype;                    /* an array's element type ('L' for objects), 0 otherwise */
    bool dirty;                    /* in the thread's list of arrays to write back */
    bool in_place;                 /* an array of numbers whose `data` is the Java heap's own (array_at) */
    bool of_call;                  /* a call's own (call_handle): gone as the native call it was made in ends */
    volatile i32 pins;             /* native calls running that used it (each thread's outermost call, once) */
} art_obj;

typedef struct art_native {
    mg_jhle_fn fn;
    char *cls, *name, *sig;
    char shorty[64];               /* return type first, then each parameter's ('L' for any reference) */
    char kinds[64];                /* and of each a call's own handle does for, which (ref_kind) */
    bool is_static;
    mg_jclass *jc;
} art_native;

#define MG_ART_SLOTS 2048
#define BUCKETS 4096

static struct {
    bool on;
    void *vm;
    mg_lock lock;
    art_obj *buckets[BUCKETS];
    const mg_jhle **tables;
    int ntables;
    art_native natives[MG_ART_SLOTS];
    int nnatives;
    jref c_system, c_class, c_object;
    u32 sweeps;                              /* how many sweeps so far: a handle's `used` */
    int nstrong, nhandles, nweak;            /* handles holding a strong reference; all; those holding a weak one */
    u32 released_live;                       /* handles of live strings and arrays let go of, unused (sweep) */
    int sweep_handles;                       /* all handles past which the next sweep is made */
    bool sweeping;
    volatile i32 reading;                    /* arrays of objects being read (array_read): their elements' handles are not freed meanwhile */
    /* Slots C keeps objects in (mg_artvm_add_root), in blocks that stay where they are: calls_end looks through them without the lock while another
       thread adds one. (One array, made longer: Arknights ended 3 s after its start on the HP Elite x3, 0.1.0.1018, reading the array of before, freed.) */
    mg_jobj ***volatile root_blocks[256];
    volatile i32 nroots;
    jref app_loader, m_load_class;           /* the app's PathClassLoader (AppRunner's), ClassLoader.loadClass */
    mg_addr set_app_loader;                  /* libart's MeglerSetAppLoader (tools/android9-art/patch-art.py), or 0 */
    mg_addr share_code;                      /* its MeglerShareCode, or 0 */
    mg_addr first_frame;                     /* its MeglerFirstFrame, or 0 */
    mg_addr may_leave, leave_wait;           /* its MeglerMayLeave and MeglerLeaveWait, or 0 */
    mg_addr forget_frames;                   /* its MeglerForgetFrames, or 0 */
    mg_addr gc_totals;                       /* and its MeglerGcTotals, or 0 */
    mg_addr object_address;                  /* and its MeglerObjectAddress, or 0 */
    mg_addr throwable_loader;                /* and its MeglerThrowableLoader, or 0 */
    jref m_identity, m_get_name, m_get_declared_field, m_field_get_type, m_get_superclass_reflect;
    jref runtime, vmruntime, c_vmruntime, m_gc, m_run_finalization, m_register_native;  /* the collector asked (mg_artvm_gc) */
    jref m_get_declared_methods, m_method_name, m_method_modifiers, m_method_params, m_method_return, m_is_static_field;
} A = { .lock = MG_LOCK_NAMED("ART's handles lock") };

/* The app's shared libraries ahead of its APK on its class loader (mg_artvm_add_app_library): their guest paths joined by
   ':', as the class loader has them, and their host paths, one a line. */
static char *g_app_libraries, *g_app_library_hosts;

/* The driver's start, put off until ART is needed (mg_artvm_prepare). */
static struct {
    bool routed, starting, failed, app;
    mg_addr art_lo, art_hi;            /* libart.so, where it lies */
    bool fill_standins;                /* an app of the platform's own: Megler's stand-ins give their names to Android 9's */
    char *apk;                         /* the app's APK, the first the driver adds once the app follows (its host path) */
    char *root;
    char **paths;                  /* guest paths of the class path, in order */
    int npaths;
    char *split_hosts[32], *split_names[32];   /* the app's splits on its class loader after its base (mg_artvm_note_split) */
    int nsplits;
} P;

static bool create_vm(void);

/*
 * What each thread has of its own here, one variable: each of a thread's is looked up apart where the compiler has none of
 * the system's to give it (QNX: host/mg_emutls_qnx.c), and a native call goes to these twenty times.
 */
typedef struct art_thread {
    void *env;
    art_obj **dirty;
    int ndirty, dirty_cap;
    /*
     * The handles the thread's native calls have used, pinned (strong) until its outermost call returns, when each no other
     * call has pinned and no root holds is let go of (weak): what C holds of an object is the call's, as the dvm's natives
     * held theirs, and an object only Java keeps is collected as Java lets go of it. A thread not in a native call (a
     * driver's) pins nothing: what it uses is let go of by a sweep, two sweeps after its last use.
     */
    art_obj **pins;
    int npins, pins_cap, depth;
    u32 copy_fails;
    art_obj **calls;               /* the calls' own handles (call_handle), the innermost call's last */
    int ncalls, calls_cap;
} art_thread;
static MG_THREAD_LOCAL art_thread t_art;
#define t_env (t_art.env)
#define t_dirty (t_art.dirty)
#define t_ndirty (t_art.ndirty)
#define t_dirty_cap (t_art.dirty_cap)
#define t_pins (t_art.pins)
#define t_npins (t_art.npins)
#define t_pins_cap (t_art.pins_cap)
#define t_depth (t_art.depth)
#define t_copy_fails (t_art.copy_fails)
static void pin(art_obj *a);
static char ref_kind(const char *type);
static mg_jobj *call_handle(void *env, jref ref, char kind);

bool mg_artvm_on(void) { return A.on; }

/*
 * The thread's JNIEnv as ART has it now, NULL when ART has no thread here. t_env is only a hint:
 * native code may detach a thread from ART itself (DetachCurrentThread, or a Java thread's end)
 * and attach it again later, and ART then frees the old env, its local reference table with it.
 * TikTok Lite's native thread pools do just that; a t_env kept past it wrote into freed memory
 * (IndirectReferenceTable::Add). ART's GetEnv is a read of the thread's slot, cheap enough to ask
 * each time.
 *
 * Of a thread that has run Android code, that is: the slot is one of bionic's, behind the thread
 * pointer, and a thread of Megler's own or the shell's has none. Megler's render thread, which
 * makes a bitmap now and then and counts its pixels toward ART's next collection, read the slot
 * of address 0 when the count was full at that moment: Google's app ended so, 41 s after it was
 * opened, and YouTube's (HP Elite x3, 0.1.0.994 and 995; the fault at 0x1c in libart.so).
 */
static void *live_env(void)
{
    void *env = NULL;
    if (!A.vm) return t_env;
    if (!mg_guest_tp_get()) return t_env = NULL;
    if (MG_GFN(f_w_vpw, VMFN(A.vm, V_GetEnv))(A.vm, &env, 0x00010006) != 0) env = NULL;
    t_env = env;
    return env;
}

/*
 * Whether this thread is known to ART only because the layer called Java on it: native code's own call that is Java's here
 * (AMediaCodec's, drivers/mg_java_nmedia.c), on a thread of the app's that never asked for a JNIEnv. ART ends the app for a
 * thread that goes and has not been made unknown to it ("Native thread exited without calling DetachCurrentThread"), and
 * that thread's code knows nothing of it: the layer does it (mg_artvm_thread_ends, as the thread's keys are let go of).
 */
static MG_THREAD_LOCAL bool t_lent;

void mg_artvm_thread_ends(void)
{
    if (!t_lent) return;
    t_lent = false;
    mg_artvm_detach();
}

void *mg_artvm_env(void)
{
    void *env = NULL;
    if (live_env()) return t_env;
    if (!A.vm && P.routed && !P.starting && !P.failed) create_vm();
    if (live_env()) return t_env;
    if (!A.vm) return NULL;
    mg_tls_thread_pointer(); /* (this thread's first step towards Android code, if it had taken none) */
    if (MG_GFN(f_w_vpw, VMFN(A.vm, V_GetEnv))(A.vm, &env, 0x00010006) != 0 || !env) {
        env = NULL;
        if (MG_GFN(f_w_vpp, VMFN(A.vm, V_AttachCurrentThread))(A.vm, &env, NULL) != 0) return NULL;
        t_lent = true;
    }
    t_env = env;
    return env;
}

/* ---------------------------------------------------------------- small JNI helpers */

static bool exc(void *env) { return (MG_GFN(f_w_e, FN(env, J_ExceptionCheck))(env) & 0xFF) != 0; }
static void exc_clear(void *env) { MG_GFN(f_w_e, FN(env, J_ExceptionClear))(env); }
static void del_local(void *env, jref r) { if (r) MG_GFN(f_v_er, FN(env, J_DeleteLocalRef))(env, r); }
static jref new_global(void *env, jref r) { return r ? MG_GFN(f_r_er, FN(env, J_NewGlobalRef))(env, r) : NULL; }
static jref new_local(void *env, jref r) { return r ? MG_GFN(f_r_er, FN(env, J_NewLocalRef))(env, r) : NULL; }
static bool same(void *env, jref a, jref b) { return (MG_GFN(f_w_err, FN(env, J_IsSameObject))(env, a, b) & 0xFF) != 0; }

/* A class by its JNI name ("java/lang/String"), a local reference; NULL (nothing pending) when there is none. */
static u64 call_a(void *env, jref self, jref method, char ret, const void *args, bool is_static);

/*
 * A class by its name (a/b/C): FindClass, which from C finds the boot and system class loaders' (libcore, the framework),
 * then the app's loader (mg_artvm_set_app_loader), as Megler's runtime has one namespace for all.
 */
static jref find_class(void *env, const char *name)
{
    jref c = MG_GFN(f_r_es, FN(env, J_FindClass))(env, name);
    if (exc(env)) exc_clear(env);
    if (c || !A.app_loader || !A.m_load_class || name[0] == '[') return c;
    {
        char *dots = mg_strdup(name), *d;
        jref s;
        u64 arg;
        for (d = dots; *d; d++) if (*d == '/') *d = '.';
        s = MG_GFN(f_r_es, FN(env, J_NewStringUTF))(env, dots);
        free(dots);
        arg = (u64)(mg_addr)s;
        c = (jref)(mg_addr)call_a(env, A.app_loader, A.m_load_class, 'L', &arg, false);
        del_local(env, s);
        if (exc(env)) { exc_clear(env); c = NULL; }
    }
    return c;
}

static u64 call_a(void *env, jref self, jref method, char ret, const void *args, bool is_static)
{
    int base = is_static ? J_CallStaticMethodA0 : J_CallMethodA0, i = base + 3 * type_index(ret);
    switch (ret) {
    case 'V': MG_GFN(f_v_erra, FN(env, i))(env, self, method, args); return 0;
    case 'J': case 'D': return MG_GFN(f_d_erra, FN(env, i))(env, self, method, args);
    default: return MG_GFN(f_w_erra, FN(env, i))(env, self, method, args);
    }
}

/* A Java string's modified UTF-8, malloc'd. */
static char *string_chars(void *env, jref s)
{
    u32 len = MG_GFN(f_w_err0, FN(env, J_GetStringLength))(env, s, NULL);
    u32 bytes = MG_GFN(f_w_err0, FN(env, J_GetStringUTFLength))(env, s, NULL);
    char *out = (char *)malloc(bytes + 1);
    MG_GFN(f_v_erwwp, FN(env, J_GetStringUTFRegion))(env, s, 0, len, out);
    out[bytes] = 0;
    return out;
}

/* A class's JNI name ("java/lang/String", "[I", "[Ljava/lang/String;"), malloc'd. */
static char *class_name_of(void *env, jref cls)
{
    jref s = (jref)(mg_addr)call_a(env, cls, A.m_get_name, 'L', NULL, false);
    char *n, *p;
    if (!s) { exc_clear(env); return mg_strdup("?"); }
    n = string_chars(env, s);
    del_local(env, s);
    for (p = n; *p; p++) if (*p == '.') *p = '/';
    return n;
}

/* A java.lang.Class's descriptor ("I", "Ljava/lang/String;", "[I"), malloc'd. */
static char *descriptor_of(void *env, jref cls)
{
    char *n = class_name_of(env, cls), *d;
    static const char *const prims[][2] = { { "int", "I" }, { "long", "J" }, { "boolean", "Z" }, { "byte", "B" }, { "char", "C" },
                                            { "short", "S" }, { "float", "F" }, { "double", "D" }, { "void", "V" } };
    size_t i;
    for (i = 0; i < MG_COUNT(prims); i++) if (!strcmp(n, prims[i][0])) { free(n); return mg_strdup(prims[i][1]); }
    if (n[0] == '[') return n;
    d = mg_sprintf("L%s;", n);
    free(n);
    return d;
}

/* ---------------------------------------------------------------- handles */

static void dirty(art_obj *a)
{
    if (a->dirty) return;
    if (t_ndirty == t_dirty_cap) {
        t_dirty_cap = t_dirty_cap ? t_dirty_cap * 2 : 64;
        t_dirty = (art_obj **)realloc(t_dirty, sizeof(*t_dirty) * (size_t)t_dirty_cap);
    }
    a->dirty = true;
    t_dirty[t_ndirty++] = a;
}

/* The array's elements read into its handle's copy, and the handle marked to be written back. */
/*
 * A Java array's copy for a native that found no memory: the copy left empty, counted and said (t_copy_fails, t_copy_failed),
 * and bridge throws OutOfMemoryError to the caller as the native returns -- the native not run at all where an argument's
 * copy failed -- as an Android app's runtime does where it cannot get an array for JNI. Not thrown here: the JNI calls that
 * follow (the next arguments' handles, a sweep, the write-backs) may not run with an exception pending.
 * Before, the copy's NULL went to GetPrimitiveArrayRegion as its buffer and ART ended the app: "JNI DETECTED ERROR IN
 * APPLICATION: buf == null ... from int megler.Audio.trackWriteBytes" (Facebook's ExoPlayer on 0.1.0.951, its addresses
 * short: the largest free stretch 8-35 MB for ten minutes).
 */
static MG_THREAD_LOCAL char t_copy_failed[160];

static void array_copy_failed(art_obj *a, u32 len, int esz)
{
    static volatile i32 said;
    snprintf(t_copy_failed, sizeof(t_copy_failed), "Megler could not copy a Java array of %u elements (%u KB) for a native method: out of memory",
             (unsigned)len, (unsigned)(((u64)len * (u64)esz) >> 10));
    t_copy_fails++;
    if (mg_atomic_add(&said, 1) <= 10) mg_warn("art: %s; OutOfMemoryError thrown to its caller", t_copy_failed);
    if (a->etype == 'L') {
        free(a->o.u.oarr.v);
        a->o.u.oarr.v = NULL;
        a->o.u.oarr.len = 0;
    } else {
        free(a->o.u.arr.data);
        a->o.u.arr.data = NULL;
        a->o.u.arr.len = 0;
    }
}

/*
 * Where an array's elements are in the Java heap: nothing moves there under the collector ART is run with (CMS, for the foreground and the background), and
 * GetPrimitiveArrayCritical gives the place itself. NULL where it gave a copy. A native then reads and writes the array itself, as an app's own natives do through
 * that call: each array that came to one of Megler's natives, or was made by one, was copied out of the heap and back again however little of it was used. A resource
 * table of 9.6 MB read from its file for Java was so in memory four times, 38 MB of pages touched on the way to Play Store's first frame. The flag art-array-copies: as before.
 */
static void *array_at(void *env, jref ref)
{
    static int wanted = -1;
    u8 copy = 0;
    void *at;
    if (wanted < 0) wanted = mg_flag("art-array-copies") ? 0 : 1;
    if (!wanted) return NULL;
    at = MG_GFN(f_p_erp, FN(env, J_GetPrimitiveArrayCritical))(env, ref, &copy);
    if (!at) {
        if (exc(env)) exc_clear(env);
        return NULL;
    }
    /* (JNI_ABORT: a copy, had ART made one, dropped.) */
    MG_GFN(f_v_erpw, FN(env, J_ReleasePrimitiveArrayCritical))(env, ref, at, copy ? 2 : 0);
    return copy ? NULL : at;
}

static void array_read(void *env, art_obj *a)
{
    u32 len = MG_GFN(f_w_err0, FN(env, J_GetArrayLength))(env, a->ref, NULL), i;
    if (a->etype == 'L') {
        if (a->o.u.oarr.len != len || !a->o.u.oarr.v) {
            mg_jobj **v = (mg_jobj **)realloc(a->o.u.oarr.v, sizeof(mg_jobj *) * (len ? len : 1));
            if (!v) {
                array_copy_failed(a, len, (int)sizeof(mg_jobj *));
                return;
            }
            a->o.u.oarr.v = v;
            a->o.u.oarr.len = len;
        }
        /*
         * Each element gets a handle, and each past SWEEP_AT has the handles swept (mg_artvm_handle): thousands of elements, several times. Outside a native,
         * where nothing is pinned, the array's own handle was let go of by the second sweep and freed by the fourth, as one unused since, while it was being
         * filled: a StackOverflowError's trace, read for the sentence the app's end is told by, ended the app on a write into freed memory at its element 8175
         * of 16366 (NetEase Music and IThome on 0.1.0.980 and 0.1.0.989), and nothing said where the recursion was. The array is pinned while it is read, no
         * live element's handle is freed meanwhile, and all count as used when the last is.
         */
        mg_atomic_add(&a->pins, 1);
        mg_atomic_add(&A.reading, 1);
        for (i = 0; i < len; i++) {
            jref e = MG_GFN(f_r_erw, FN(env, J_GetObjectArrayElement))(env, a->ref, i);
            a->o.u.oarr.v[i] = mg_artvm_handle(e);
            del_local(env, e);
        }
        mg_lock_acquire(&A.lock);
        a->used = A.sweeps;
        for (i = 0; i < len; i++) if (a->o.u.oarr.v[i]) ((art_obj *)a->o.u.oarr.v[i])->used = A.sweeps;
        mg_atomic_add(&a->pins, -1);
        mg_atomic_add(&A.reading, -1);
        mg_lock_release(&A.lock);
    } else {
        int esz = prim_size(a->etype);
        void *at = array_at(env, a->ref);
        if (at || a->in_place) {
            if (!a->in_place) free(a->o.u.arr.data);
            a->o.u.arr.data = at;
            a->o.u.arr.len = len;
            a->in_place = at != NULL;
        }
        if (!a->in_place && (a->o.u.arr.len != len || !a->o.u.arr.data)) {
            void *data = calloc(len ? len : 1, (size_t)esz);
            if (!data) {
                array_copy_failed(a, len, esz);
                return;
            }
            free(a->o.u.arr.data);
            a->o.u.arr.data = data;
            a->o.u.arr.len = len;
        }
        a->o.u.arr.esz = (u8)esz;
        a->o.u.arr.etype = a->etype;
        if (len && !a->in_place) MG_GFN(f_v_erwwp, FN(env, J_GetPrimArrayRegion0 + prim_index(a->etype)))(env, a->ref, 0, len, a->o.u.arr.data);
    }
    dirty(a);
}

static void array_write(void *env, art_obj *a)
{
    u32 i;
    if (a->etype == 'L') {
        for (i = 0; i < a->o.u.oarr.len; i++)
            MG_GFN(f_v_erwr, FN(env, J_SetObjectArrayElement))(env, a->ref, i, a->o.u.oarr.v[i] ? ((art_obj *)a->o.u.oarr.v[i])->ref : NULL);
    } else if (a->o.u.arr.len && !a->in_place) {
        MG_GFN(f_v_erwwp, FN(env, J_SetPrimArrayRegion0 + prim_index(a->etype)))(env, a->ref, 0, a->o.u.arr.len, a->o.u.arr.data);
    }
}

/* Written back, and kept in the list: what C called may change them, and they are read again after (reread). */
void mg_artvm_flush(void)
{
    void *env = mg_artvm_env();
    int i;
    if (!env) return;
    for (i = 0; i < t_ndirty; i++) array_write(env, t_dirty[i]);
}

/* Written back and out of the list: a native's end. */
static void flush_and_forget(void *env)
{
    int i;
    for (i = 0; i < t_ndirty; i++) {
        array_write(env, t_dirty[i]);
        t_dirty[i]->dirty = false;
    }
    t_ndirty = 0;
}

/* After C called into Java, which may have changed them: the arrays C is looking at read again. */
static void reread(void *env)
{
    int n = t_ndirty, i;
    art_obj **list;
    if (!n) return;
    list = (art_obj **)malloc(sizeof(*list) * (size_t)n);
    memcpy(list, t_dirty, sizeof(*list) * (size_t)n);
    for (i = 0; i < n; i++) list[i]->dirty = false;
    t_ndirty = 0;
    for (i = 0; i < n; i++) array_read(env, list[i]);
    free(list);
}

static i32 identity(void *env, jref r)
{
    const u64 arg = (u64)(mg_addr)r;
    return (i32)call_a(env, A.c_system, A.m_identity, 'I', &arg, true);
}

#define SWEEP_AT 4096           /* strong handles past which a sweep is made (ART allows 51200 global references) */
#define WEAK_BUDGET 16384       /* handles past which a sweep is made at the latest (ART allows 51200 weak global references) */

/*
 * The handle used, the lock held: pinned, and strong again if it had been let go of (its object still there). The pin and
 * the look at `strong` are one step under the lock, as the sweep's and unpin_all's look at `pins` and their letting go
 * are. Pinned first and looked at outside the lock, a handle another thread's native let go of as it ended -- its pin
 * counted down to none just before this one's, its global reference deleted after this thread had read `strong` as still
 * set -- went on with the deleted reference, and ART ended the app over the next JNI call with it: "JNI ERROR (app bug):
 * accessed deleted Global" (Facebook on 0.1.0.949, after five minutes, megler.Native.threadNiceGet of a Thread that
 * Process.getThreadPriority is asked about from Facebook's pool threads). (Outside a native -- a thread of Megler's own --
 * nothing is pinned, as before.)
 */
static void touch_locked(void *env, art_obj *a)
{
    a->used = A.sweeps;
    pin(a);
    if (!a->strong && a->weak) {
        jref r = new_global(env, a->weak);       /* NULL where the object is gone */
        if (r) {
            a->strong = a->ref = r;
            A.nstrong++;
        }
    }
}

static void touch(void *env, art_obj *a)
{
    mg_lock_acquire(&A.lock);
    touch_locked(env, a);
    mg_lock_release(&A.lock);
}

/* A handle let go of (weak), the lock held: what readers outside it take is the weak reference before the strong one goes. */
static void let_go_locked(void *env, art_obj *a)
{
    jref strong = a->strong;
    if (!a->weak && (a->weak = MG_GFN(f_r_er, FN(env, J_NewWeakGlobalRef))(env, strong)) != NULL) A.nweak++;
    a->strong = NULL;
    a->ref = a->weak;
    MG_GFN(f_v_er, FN(env, J_DeleteGlobalRef))(env, strong);
    A.nstrong--;
}

static void pin(art_obj *a)
{
    int i, from;
    if (!t_depth) return;
    /* (Once a call: the last few looked at, where a native's repeated uses of one object are.) */
    from = t_npins > 8 ? t_npins - 8 : 0;
    for (i = t_npins - 1; i >= from; i--) if (t_pins[i] == a) return;
    if (t_npins == t_pins_cap) {
        t_pins_cap = t_pins_cap ? t_pins_cap * 2 : 64;
        t_pins = (art_obj **)realloc(t_pins, sizeof(*t_pins) * (size_t)t_pins_cap);
    }
    t_pins[t_npins++] = a;
    mg_atomic_add(&a->pins, 1);
}

static bool in_root(const art_obj *a);

/* The outermost native call's end: its handles let go of (weak), save those another call pinned or a root holds. */
static void unpin_all(void *env)
{
    int i;
    if (!t_npins) return;
    mg_lock_acquire(&A.lock);
    for (i = 0; i < t_npins; i++) {
        art_obj *a = t_pins[i];
        if (mg_atomic_add(&a->pins, -1) > 0 || !a->strong || a->dirty || in_root(a)) continue;
        let_go_locked(env, a);
    }
    mg_lock_release(&A.lock);
    t_npins = 0;
}

void mg_artvm_call_begin(mg_artvm_call *c)
{
    c->arrays = t_dirty;
    c->n = t_ndirty;
    c->cap = t_dirty_cap;
    t_dirty = NULL;
    t_ndirty = t_dirty_cap = 0;
    t_depth++;
}

void mg_artvm_call_end(mg_artvm_call *c)
{
    void *env = live_env();
    if (env) flush_and_forget(env);
    free(t_dirty);
    t_dirty = (art_obj **)c->arrays;
    t_ndirty = c->n;
    t_dirty_cap = c->cap;
    if (--t_depth == 0 && env) unpin_all(env);
}

static void free_handle(art_obj *a)
{
    if (a->o.kind == MG_J_STRING) { free(a->o.u.str.utf8); free(a->o.u.str.u16); }
    else if (a->etype == 'L') free(a->o.u.oarr.v);
    else if (a->etype && !a->in_place) free(a->o.u.arr.data);
    free(a);
}

#define ROOT_BLOCK 256
/* (NULL: added this moment by another thread, and not seen whole yet.) */
static mg_jobj **root_at(int i)
{
    mg_jobj ***const block = A.root_blocks[i / ROOT_BLOCK];
    return block ? block[i % ROOT_BLOCK] : NULL;
}

static bool in_root(const art_obj *a)
{
    const int n = A.nroots;
    int i;
    for (i = 0; i < n; i++) {
        mg_jobj **const slot = root_at(i);
        if (slot && *slot == &a->o) return true;
    }
    return false;
}

/*
 * Lets go of the strong references of the handles not used for two sweeps (each keeps a weak one) and frees those whose
 * object ART has collected. On the thread that made a handle past SWEEP_AT; handles any thread is using now were used
 * this sweep or the last, and are kept.
 *
 * And frees the handles of strings and arrays not used for RELEASE_SWEEPS sweeps though their objects live: a handle
 * holds a weak global reference while its object lives, ART allows 51200 of them, and the strings a text's natives
 * measured once, the arrays a drawing call was handed once, stay alive in the app's views for as long as it shows them.
 * Spotify on 0.1.0.937 ended in "weak global reference table overflow (max=51200)" after five minutes of playback, 14965
 * of them strings and 7209 arrays. A string's or an array's handle holds copies of what it read, and is made again (read
 * again) when the object comes to a native again; a plain object's handle is kept, as C code may hold it unreferenced
 * (jni/mg_jni.c, mg_jni_unref), and so is anything a root holds or a running native uses.
 */
#define RELEASE_SWEEPS 4

static void sweep(void *env)
{
    int b, demoted = 0, freed = 0, released = 0;
    mg_lock_acquire(&A.lock);
    if (A.sweeping) { mg_lock_release(&A.lock); return; }
    A.sweeping = true;
    A.sweeps++;
    for (b = 0; b < BUCKETS; b++) {
        art_obj **link = &A.buckets[b], *a;
        while ((a = *link) != NULL) {
            if (a->strong && !a->pins && A.sweeps - a->used >= 2 && !a->dirty && !in_root(a)) {
                let_go_locked(env, a);
                demoted++;
            } else if (!a->strong && !a->pins && a->weak &&
                       (same(env, a->weak, NULL) ||
                        (A.sweeps - a->used >= RELEASE_SWEEPS && !a->dirty && !A.reading &&
                         (a->o.kind == MG_J_STRING || a->o.kind == MG_J_PRIM_ARRAY || a->o.kind == MG_J_OBJ_ARRAY) && !in_root(a)))) {
                if (A.sweeps - a->used >= RELEASE_SWEEPS && !same(env, a->weak, NULL)) released++;
                else freed++;
                MG_GFN(f_v_er, FN(env, J_DeleteWeakGlobalRef))(env, a->weak);
                A.nweak--;
                *link = a->next;
                A.nhandles--;
                free_handle(a);
                continue;
            }
            link = &a->next;
        }
    }
    A.sweeping = false;
    mg_lock_release(&A.lock);
    A.released_live += (u32)released;
    {
        /* (The first sweeps said, and the first that let unused ones go, then one in fifty: the handles' count is what ART's weak global table holds.) */
        static u32 said, said_released;
        if (said++ < 4 || said % 50 == 0 || (released && said_released++ < 4))
            mg_info("art: handles swept (%u): %d let go of, %d freed (objects collected), %d unused strings and arrays freed; %d of %d strong, "
                    "%d weak global references", (unsigned)A.sweeps, demoted, freed, released, A.nstrong, A.nhandles, A.nweak);
    }
}

void mg_artvm_add_root(mg_jobj **slot)
{
    int n, b, i;
    mg_lock_acquire(&A.lock);
    n = A.nroots;
    b = n / ROOT_BLOCK;
    for (i = 0; i < n && root_at(i) != slot; i++) { }
    if (i < n) {
        b = 0;                             /* (there already) */
    } else if (b < (int)MG_COUNT(A.root_blocks)) {
        if (!A.root_blocks[b]) A.root_blocks[b] = (mg_jobj ***)calloc(ROOT_BLOCK, sizeof(mg_jobj **));
        A.root_blocks[b][n % ROOT_BLOCK] = slot;
        mg_atomic_add(&A.nroots, 1);       /* (a full barrier: the slot is there before the count says so) */
    }
    mg_lock_release(&A.lock);
    if (b >= (int)MG_COUNT(A.root_blocks)) mg_err("art: no room for one more of the slots C keeps objects in, %d there are", n);
}

/*
 * What a Java thread's stack gets beyond what it asks for: 512 KB, not ART's 1 MB (create_vm). The deepest of any app's Java
 * threads went 120 KB in 311 censuses of fifteen apps on the HP Elite x3 (0.1.0.1013 to 1015), and 244 KB in 126 of the users'
 * reports, an app's interpreter of WebAssembly, the next of them 156; the natives test's deep-callbacks -- native code and
 * Java calling each other 150 levels deep, as Meta's FlexLayout measures a layout -- takes 3008 bytes a level under ART
 * (ART's own frames: the interpreter's, JNI's), 451 KB, and ended in StackOverflowError at 384 KB ("stack size 412KB"). It was
 * 768 KB up to 0.1.0.1016: with some 150 Java threads at an app's start, 37 MB more of its 2 GB of addresses. The threads that
 * run a game's own native main -- Unity's, SDL's -- have 1 MB more, as GL and render threads have (patch-art.py,
 * stackextrakeep). The flag art-stack-kb-<N> (64 to 1024), or art-stack-1m.
 *
 * And 384 KB for those made while the addresses run short (under 384 MB of them free, until 512 are again: drivers/mg_java.c,
 * memory_look): still more than any thread of an app's was seen to use. Subway Surfers ended for want of addresses on the HP
 * Elite x3 with 281 Java threads, 194 MB of stacks. Not where a flag chose the size.
 */
#if defined(__APPLE__)
/* (A 32-bit iOS process: 256 KB, a little over the deepest seen; Reddit's 120 threads had 67 of its 750 MB of addresses, and ended for want of them.) */
#define STACK_EXTRA_KB 256u
#define STACK_EXTRA_SHORT_KB 256u
#else
#define STACK_EXTRA_KB 512u
#define STACK_EXTRA_SHORT_KB 384u
#endif
static mg_addr g_set_stack_extra;           /* ART's MeglerSetNativeStackExtra; 0: none, or a flag chose the size */
static volatile i32 g_stacks_short;

void mg_artvm_stacks_short(bool is_short)
{
    static i32 said;
    if (!g_set_stack_extra || g_stacks_short == (is_short ? 1 : 0)) return;
    if (mg_atomic_xchg(&g_stacks_short, is_short ? 1 : 0) == (is_short ? 1 : 0)) return;
    MG_GFN(void (*)(u32), g_set_stack_extra)((is_short ? STACK_EXTRA_SHORT_KB : STACK_EXTRA_KB) << 10);
    if (mg_atomic_add(&said, 1) < 6)
        mg_info("art: a Java thread made from now on gets %u KB more than it asks for: the addresses %s", (unsigned)(is_short ? STACK_EXTRA_SHORT_KB : STACK_EXTRA_KB),
                is_short ? "run short" : "are there again");
}
static void stack_kb_flag(const char *rest, void *user)
{
    const int n = atoi(rest);
    if (n >= 64 && n <= 1024) *(u32 *)user = (u32)n;
}

mg_jobj *mg_artvm_handle(void *ref)
{
    void *env = mg_artvm_env();
    art_obj *a;
    jref cls;
    char *name;
    i32 h;
    if (!ref || !env) return NULL;
    h = identity(env, ref);
    mg_lock_acquire(&A.lock);
    for (a = A.buckets[(u32)h % BUCKETS]; a; a = a->next)
        if (a->hash == h && same(env, a->ref, ref)) break;
    /* (Found and pinned in one step: a sweep between the two could free it, or let it go.) */
    if (a) touch_locked(env, a);
    mg_lock_release(&A.lock);
    if (a) {
        if (a->etype) array_read(env, a);
        return &a->o;
    }
    a = (art_obj *)calloc(1, sizeof(*a));
    a->ref = a->strong = new_global(env, ref);
    a->used = A.sweeps;
    a->hash = h;
    pin(a);
    a->o.refs = 1;
    a->o.permanent = true;
    cls = MG_GFN(f_r_er, FN(env, J_GetObjectClass))(env, ref);
    name = class_name_of(env, cls);
    del_local(env, cls);
    if (!strcmp(name, "java/lang/Class")) {
        char *own = class_name_of(env, ref);
        a->o.kind = MG_J_CLASS;
        a->o.u.klass.jc = mg_jni_class(own, NULL);
        free(own);
    } else if (!strcmp(name, "java/lang/String")) {
        u32 len = MG_GFN(f_w_err0, FN(env, J_GetStringLength))(env, ref, NULL);
        a->o.kind = MG_J_STRING;
        a->o.u.str.utf8 = string_chars(env, ref);
        a->o.u.str.u16 = (u16 *)malloc(sizeof(u16) * (len + 1));
        MG_GFN(f_v_erwwp, FN(env, J_GetStringRegion))(env, ref, 0, len, a->o.u.str.u16);
        a->o.u.str.u16[len] = 0;
        a->o.u.str.len16 = (i32)len;
    } else if (name[0] == '[') {
        a->etype = name[1] == 'L' || name[1] == '[' ? 'L' : name[1];
        a->o.kind = a->etype == 'L' ? MG_J_OBJ_ARRAY : MG_J_PRIM_ARRAY;
    } else {
        a->o.kind = MG_J_OBJECT;
    }
    a->o.cls = mg_jni_class(name, NULL);
    free(name);
    mg_lock_acquire(&A.lock);
    a->next = A.buckets[(u32)h % BUCKETS];
    A.buckets[(u32)h % BUCKETS] = a;
    A.nstrong++;
    A.nhandles++;
    mg_lock_release(&A.lock);
    if (a->etype) array_read(env, a);
    if ((A.nstrong > SWEEP_AT || A.nhandles > A.sweep_handles) && !A.sweeping) {
        sweep(env);
        /*
         * Next when the handles have doubled, weak ones too: each holds a weak global reference, of which ART allows 51200 --
         * but never past WEAK_BUDGET (then a thousand more at a time): doubled from 25000, the next sweep came at 50000 and
         * the table filled before it (Spotify, 0.1.0.937), most of it the weak references of objects ART had collected.
         */
        A.sweep_handles = A.nhandles * 2 > SWEEP_AT ? A.nhandles * 2 : SWEEP_AT;
        if (A.sweep_handles > WEAK_BUDGET) A.sweep_handles = A.nhandles + 1024 > WEAK_BUDGET ? A.nhandles + 1024 : WEAK_BUDGET;
    }
    return &a->o;
}

void *mg_artvm_ref(const mg_jobj *o)
{
    art_obj *a = (art_obj *)o;
    void *env;
    if (!a) return NULL;
    if (!a->strong && (env = mg_artvm_env()) != NULL) touch(env, a);
    else a->used = A.sweeps;
    return a->ref;
}

/* A local reference's handle, the local reference let go of. */
static mg_jobj *handle_local(void *env, jref r)
{
    mg_jobj *o = mg_artvm_handle(r);
    del_local(env, r);
    return o;
}

/*
 * A call's own handles: of the strings and the arrays of numbers that come to a native as its arguments, or are made in it or given
 * to it by Java. Such a handle holds the call's own reference and ends with the call. An ordinary one is found again by its
 * object: made, it asks for the object's identity, its class's name and a global reference, and as the call ends for a weak one in its
 * place, 50 us in all on a BlackBerry Leap -- a cell of text read from a database, two calls and one string made, took 52 (0.1.0.43): the Play Store's
 * main thread waited half a second before its first frame for a table of the apps it knows. Nothing looks for a string or an array by its object
 * afterwards: what C keeps of one it keeps in a root (mg_artvm_add_root), which gets an ordinary handle as the call ends (calls_end), or as a copy of what it holds.
 *
 * A string's characters are read when they are asked for, in the form they are asked for in. The flag art-handles-all: ordinary handles, as before.
 */
#define CALLS_MOST 1024            /* past so many in a thread's calls the ordinary ones, whose references go at once: a native that makes them by the thousand */
static int g_handles_all = -1;
static mg_jclass *g_call_class[128];         /* by kind: java/lang/String's, [B's ... */

/* What of a call's own handles a declared type's is: 's' a string's, an element's type an array of numbers', 0 none. */
static char ref_kind(const char *type)
{
    if (type[0] == '[') return prim_index(type[1]) >= 0 ? type[1] : 0;
    return !strncmp(type, "Ljava/lang/String;", 18) ? 's' : 0;
}

static bool call_handles(void)
{
    if (g_handles_all < 0) g_handles_all = mg_flag("art-handles-all") ? 1 : 0;
    return !g_handles_all;
}

static mg_jobj *call_handle(void *env, jref ref, char kind)
{
    art_thread *const t = &t_art;
    const int k = kind & 127;
    art_obj *a;
    if (!ref) return NULL;
    a = (art_obj *)calloc(1, sizeof(*a));
    a->of_call = true;
    a->ref = a->strong = ref;
    a->o.refs = 1;
    a->o.permanent = true;
    if (!g_call_class[k]) {
        const char array[3] = { '[', kind, 0 };
        g_call_class[k] = mg_jni_class(kind == 's' ? "java/lang/String" : array, NULL);
    }
    a->o.cls = g_call_class[k];
    if (t->ncalls == t->calls_cap) {
        t->calls_cap = t->calls_cap ? t->calls_cap * 2 : 32;
        t->calls = (art_obj **)realloc(t->calls, sizeof(*t->calls) * (size_t)t->calls_cap);
    }
    t->calls[t->ncalls++] = a;
    if (kind == 's') {
        a->o.kind = MG_J_STRING;
        a->o.u.str.len16 = -1;
    } else {
        a->o.kind = MG_J_PRIM_ARRAY;
        a->etype = kind;
        array_read(env, a);
    }
    return &a->o;
}

/* A string's or an array's local reference, made in a native or given to it by Java: the call's own handle where there is a call, else as handle_local. */
static mg_jobj *handle_new(void *env, jref r, char kind)
{
    if (kind && t_art.depth > 0 && t_art.ncalls < CALLS_MOST && call_handles()) return call_handle(env, r, kind);
    return handle_local(env, r);
}

/* A native call's end: the handles made in it, from the `from`th on. */
static void calls_end(void *env, int from)
{
    art_thread *const t = &t_art;
    while (t->ncalls > from) {
        art_obj *a = t->calls[--t->ncalls];
        if (A.nroots && in_root(a)) {
            /* (Something kept: an ordinary handle there in its place. Its making calls Java, which may not be with an exception pending.) */
            const jref thrown = exc(env) ? (jref)(mg_addr)MG_GFN(f_w_e, FN(env, J_ExceptionOccurred))(env) : NULL;
            mg_jobj *o;
            int i;
            if (thrown) exc_clear(env);
            o = mg_artvm_handle(a->ref);
            if (thrown) {
                MG_GFN(f_w_err0, FN(env, J_Throw))(env, thrown, NULL);
                del_local(env, thrown);
            }
            mg_lock_acquire(&A.lock);
            for (i = 0; i < A.nroots; i++) {
                mg_jobj **const slot = root_at(i);
                if (slot && *slot == &a->o) *slot = o;
            }
            mg_lock_release(&A.lock);
        }
        free_handle(a);
    }
}

/* ---------------------------------------------------------------- values */

static u64 to_jvalue(char t, mg_jvalue v)
{
    switch (t) {
    case 'Z': return v.z; case 'B': return (u64)(i64)v.b; case 'C': return v.c; case 'S': return (u64)(i64)v.s;
    case 'I': return (u64)(i64)v.i; case 'J': return (u64)v.j;
    case 'F': { u32 b; memcpy(&b, &v.f, 4); return b; }
    case 'D': { u64 b; memcpy(&b, &v.d, 8); return b; }
    default: return (u64)(mg_addr)mg_artvm_ref(v.l);
    }
}

static mg_jvalue from_word(void *env, char t, u64 w, bool local)
{
    mg_jvalue v;
    memset(&v, 0, sizeof(v));
    switch (t) {
    case 'Z': v.z = (u8)w; break; case 'B': v.b = (i8)w; break; case 'C': v.c = (u16)w; break; case 'S': v.s = (i16)w; break;
    case 'I': v.i = (i32)w; break; case 'J': v.j = (i64)w; break;
    case 'F': { u32 b = (u32)w; memcpy(&v.f, &b, 4); break; }
    case 'D': memcpy(&v.d, &w, 8); break;
    case 'V': break;
    default: v.l = local ? handle_local(env, (jref)(mg_addr)w) : mg_artvm_handle((jref)(mg_addr)w); break;
    }
    return v;
}

/* A method signature's parameter types and return type, as shorty characters; false when it is not one. */
static bool shorty_of(const char *sig, char *out, size_t n)
{
    const char *p = sig;
    size_t k = 1;
    if (!p || *p++ != '(') return false;
    while (*p && *p != ')') {
        char t = *p;
        if (k + 1 >= n) return false;
        while (*p == '[') p++;
        if (*p == 'L') { p = strchr(p, ';'); if (!p) return false; }
        p++;
        out[k++] = t == '[' ? 'L' : t;
    }
    if (*p != ')') return false;
    out[0] = p[1] == '[' ? 'L' : p[1];
    out[k] = 0;
    return true;
}

/* The kind of a call's own handle for each of a signature's parameters (ref_kind), after the return type's place, as shorty_of has them. */
static void kinds_of(const char *sig, char *out, size_t n)
{
    const char *p = sig + 1;
    size_t k = 1;
    memset(out, 0, n);
    while (*p && *p != ')' && k < n) {
        out[k++] = ref_kind(p);
        while (*p == '[') p++;
        if (*p == 'L' && !(p = strchr(p, ';'))) return;
        p++;
    }
}

static u64 *args_of(const char *sig, const mg_jvalue *args, u64 *buf, int cap)
{
    char sh[64];
    int i;
    if (!shorty_of(sig, sh, sizeof(sh))) return buf;
    for (i = 1; sh[i] && i - 1 < cap; i++) buf[i - 1] = to_jvalue(sh[i], args[i - 1]);
    return buf;
}

/* ---------------------------------------------------------------- calls from C */

static bool after_call(void *env)
{
    reread(env);
    return !exc(env);
}

bool mg_artvm_call_static(const char *cls, const char *name, const char *sig, const mg_jvalue *args, mg_jvalue *ret)
{
    void *env = mg_artvm_env();
    jref c, m;
    u64 buf[32], w;
    char sh[64];
    if (!env || !shorty_of(sig, sh, sizeof(sh))) return false;
    if (!(c = find_class(env, cls))) return mg_artvm_throw_msg("java/lang/NoClassDefFoundError", cls), false;
    m = MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, c, name, sig);
    if (!m) { del_local(env, c); return false; }
    mg_artvm_flush();
    w = call_a(env, c, m, sh[0], args_of(sig, args, buf, 32), true);
    del_local(env, c);
    if (!after_call(env)) return false;
    if (ret && sh[0] == 'L') ret->l = handle_new(env, (jref)(mg_addr)w, ref_kind(strchr(sig, ')') + 1));
    else if (ret) *ret = from_word(env, sh[0], w, true);
    return true;
}

bool mg_artvm_call_virtual(mg_jobj *self, const char *name, const char *sig, const mg_jvalue *args, mg_jvalue *ret)
{
    void *env = mg_artvm_env();
    jref c, m;
    u64 buf[32], w;
    char sh[64];
    if (!env || !self || !shorty_of(sig, sh, sizeof(sh))) return false;
    c = MG_GFN(f_r_er, FN(env, J_GetObjectClass))(env, mg_artvm_ref(self));
    m = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, name, sig);
    del_local(env, c);
    if (!m) return false;
    mg_artvm_flush();
    w = call_a(env, mg_artvm_ref(self), m, sh[0], args_of(sig, args, buf, 32), false);
    if (!after_call(env)) return false;
    if (ret && sh[0] == 'L') ret->l = handle_new(env, (jref)(mg_addr)w, ref_kind(strchr(sig, ')') + 1));
    else if (ret) *ret = from_word(env, sh[0], w, true);
    return true;
}

mg_jobj *mg_artvm_new(const char *cls, const char *ctor_sig, const mg_jvalue *args)
{
    void *env = mg_artvm_env();
    jref c, m, o;
    u64 buf[32];
    if (!env || !(c = find_class(env, cls))) return NULL;
    m = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "<init>", ctor_sig ? ctor_sig : "()V");
    if (!m) { del_local(env, c); return NULL; }
    mg_artvm_flush();
    o = MG_GFN(f_r_erra, FN(env, J_NewObjectA))(env, c, m, args_of(ctor_sig ? ctor_sig : "()V", args, buf, 32));
    del_local(env, c);
    if (!after_call(env)) return NULL;
    return handle_local(env, o);
}

mg_jobj *mg_artvm_class_object(const char *cls)
{
    void *env = mg_artvm_env();
    jref c;
    if (!env || !(c = find_class(env, cls))) return NULL;
    return handle_local(env, c);
}

const char *mg_artvm_class_name(const mg_jobj *o) { return mg_jni_class_name(o); }

bool mg_artvm_instance_of(mg_jobj *o, const char *cls)
{
    void *env = mg_artvm_env();
    jref c;
    bool r;
    if (!env || !o || !(c = find_class(env, cls))) return false;
    r = (MG_GFN(f_w_err, FN(env, J_IsInstanceOf))(env, mg_artvm_ref(o), c) & 0xFF) != 0;
    del_local(env, c);
    return r;
}

mg_jobj *mg_artvm_new_string(const char *utf8)
{
    void *env = mg_artvm_env();
    if (!env || !utf8) return NULL;
    return handle_new(env, MG_GFN(f_r_es, FN(env, J_NewStringUTF))(env, utf8), 's');
}

mg_jobj *mg_artvm_new_string_utf16(const u16 *chars, i32 len)
{
    void *env = mg_artvm_env();
    if (!env) return NULL;
    return handle_new(env, MG_GFN(f_r_epw, FN(env, J_NewString))(env, chars, (u32)len), 's');
}

const u16 *mg_artvm_string_utf16(mg_jobj *s, i32 *len)
{
    if (!s || s->kind != MG_J_STRING) { if (len) *len = 0; return NULL; }
    if (((art_obj *)s)->of_call && !s->u.str.u16) {
        void *const env = t_env;
        const u32 n = MG_GFN(f_w_err0, FN(env, J_GetStringLength))(env, ((art_obj *)s)->ref, NULL);
        s->u.str.u16 = (u16 *)malloc(sizeof(u16) * ((size_t)n + 1));
        MG_GFN(f_v_erwwp, FN(env, J_GetStringRegion))(env, ((art_obj *)s)->ref, 0, n, s->u.str.u16);
        s->u.str.u16[n] = 0;
        s->u.str.len16 = (i32)n;
    }
    if (len) *len = s->u.str.len16;
    return s->u.str.u16;
}

const char *mg_artvm_string_utf8(mg_jobj *s)
{
    if (!s || s->kind != MG_J_STRING) return NULL;
    if (((art_obj *)s)->of_call && !s->u.str.utf8) s->u.str.utf8 = string_chars(t_env, ((art_obj *)s)->ref);
    return s->u.str.utf8;
}

void *mg_artvm_vm(void) { return A.vm; }

/* A thread of the host's (a driver's render thread) as one of the app's, named, a daemon or not (JavaVMAttachArgs). */
bool mg_artvm_attach(const char *name, bool daemon)
{
    struct { i32 version; const char *name; jref group; } args;
    void *env = NULL;
    if (live_env()) return true;
    if (!A.vm && P.routed && !P.starting && !P.failed) create_vm();
    if (!A.vm) return false;
    if (live_env()) return true;
    args.version = 0x00010006;
    args.name = name;
    args.group = NULL;
    mg_tls_thread_pointer();
    if (MG_GFN(f_w_vpp, VMFN(A.vm, daemon ? V_AttachCurrentThreadAsDaemon : V_AttachCurrentThread))(A.vm, &env, &args) != 0 || !env) return false;
    t_env = env;
    return true;
}

/* The thread's end as one of the app's: what it threw and nothing caught said, as the dvm's detach does, then detached. */
void mg_artvm_detach(void)
{
    void *env = live_env();
    if (!env || !A.vm) return;
    if (exc(env)) MG_GFN(f_w_e, FN(env, J_ExceptionDescribe))(env);
    MG_GFN(f_w_e, FN(env, J_ExceptionClear))(env);
    unpin_all(env);
    MG_GFN(u32 (*)(void *), VMFN(A.vm, V_DetachCurrentThread))(A.vm);
    t_env = NULL;
}

/*
 * Where the app's main thread is under ART (tools/android9-art/patch-art.py, "hotsampler"): Megler's own sampler of it
 * (drivers/mg_java.c, hot_main) reads the method its runtime's interpreter writes, which ART never writes -- under ART it
 * said "outside Java 100%" every ten seconds, while the Play Store's main thread left frames undrawn for 12 s (0.1.0.957).
 * A thread of ART's own takes the main thread's state and the top frames of its Java stack every HOT_MS ms (at its next
 * suspend point while it runs Java, at once while it does not); hot_main says the ten seconds' lines (mg_artvm_hot_say) and
 * rests it while the app rests (mg_artvm_hot_rest). The flag no-hot-art leaves it off, hot-art-ms-<N> samples every N ms.
 */
#define HOT_MS 10
static struct {
    mg_addr start, report, interval;   /* libart's MeglerHotStart, MeglerHotReport, MeglerHotInterval, or 0 */
    u32 ms;                            /* its interval once started, 0 before */
} HS;

static void hot_ms_flag(const char *rest, void *user)
{
    const int n = atoi(rest);
    if (n >= 1 && n <= 1000) *(u32 *)user = (u32)n;
}

bool mg_artvm_hot_start(void)
{
    u32 ms = HOT_MS;
    if (!A.on || !HS.start || HS.ms) return false;
    if (mg_flag("no-hot-art")) {
        mg_info("hot: the main thread is not sampled (the flag no-hot-art)");
        return false;
    }
    mg_flags_each("hot-art-ms-", hot_ms_flag, &ms);
    if (!MG_GFN(u32 (*)(u32), HS.start)(ms)) return false;
    HS.ms = ms;
    mg_info("hot: the main thread is sampled by ART every %u ms: its state and the top 8 frames of its Java stack, taken at its "
            "next suspend point while it runs Java and at once while it does not; while it waits for a message, every %u ms, "
            "each sample counting 4; a line every 10 s (the flags no-hot-art, hot-art-ms-<N>)", (unsigned)ms, (unsigned)(ms * 4));
    return true;
}

/*
 * The flag art-trace-<from>-<to>: every Java thread's stack sampled by ART itself (what android.os.Debug.startMethodTracingSampling does) every 4 ms, from
 * so many ms after ART has started to so many: megler-art.trace in the app's data folder, which tools/art-trace.py adds up -- which thread was in which
 * methods, and when. Every thread is stopped for each sample: what it shows is where the time goes, not how much of it.
 */
static int g_trace_ms[2];

static void trace_flag(const char *rest, void *user)
{
    int from = 0, to = 0;
    (void)user;
    if (sscanf(rest, "%d-%d", &from, &to) == 2 && from >= 0 && to > from) {
        g_trace_ms[0] = from;
        g_trace_ms[1] = to;
    }
}

static MG_HOSTCB void trace_main(void *package)
{
    char *path = mg_sprintf("/data/data/%s/megler-art.trace", (const char *)package);
    mg_jvalue v[5];
    mg_sleep_ns((u64)g_trace_ms[0] * 1000000);
    if (mg_run_over() || !mg_artvm_attach("Megler trace", true)) return;
    memset(v, 0, sizeof(v));
    v[0].l = mg_artvm_new_string(path);
    v[1].i = 24 << 20;
    v[3].z = 1;
    v[4].i = 4000;
    if (mg_artvm_call_static("dalvik/system/VMDebug", "startMethodTracingFilename", "(Ljava/lang/String;IIZI)V", v, NULL)) {
        mg_info("art: every Java thread's stack sampled every 4 ms into %s, for %d ms (the flag art-trace-<from>-<to>)", path, g_trace_ms[1] - g_trace_ms[0]);
        mg_sleep_ns((u64)(g_trace_ms[1] - g_trace_ms[0]) * 1000000);
        mg_artvm_call_static("dalvik/system/VMDebug", "stopMethodTracing", "()V", NULL, NULL);
        mg_info("art: ... sampled");
    } else {
        mg_warn("art: the stacks could not be sampled (the flag art-trace-<from>-<to>)");
    }
    mg_artvm_detach();
    free(path);
}

static void trace_when_flagged(void)
{
    mg_thread *t;
    mg_flags_each("art-trace-", trace_flag, NULL);
    if (g_trace_ms[1] && (t = mg_thread_start(trace_main, mg_strdup(mg_fs_package()), 256u << 10, "art-trace")) != NULL) mg_thread_detach(t);
}

/*
 * The flag say-views-<s>: every so many seconds the trees of the app's windows are said: each view's class, its name in the resources, its place in the view above it and its size, what
 * keeps it from being seen, and its text. A thread of its own reads them while the main thread goes on, so what changes just then may be said askew. For what an app's screen lacks.
 */
static int g_views_s;
static void views_flag(const char *rest, void *user)
{
    const int n = atoi(rest);
    (void)user;
    if (n >= 1 && n <= 3600) g_views_s = n;
}

static u64 view_asked(void *env, jref v, const char *name, const char *sig, const void *args)
{
    jref c = MG_GFN(f_r_er, FN(env, J_GetObjectClass))(env, v), m = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, name, sig);
    const char back = strrchr(sig, ')')[1];
    u64 r = 0;
    if (!exc(env) && m) r = call_a(env, v, m, back == '[' ? 'L' : back, args, false);
    if (exc(env)) { exc_clear(env); r = 0; }
    del_local(env, c);
    return r;
}
static float view_float(void *env, jref v, const char *name)
{
    const u32 bits = (u32)view_asked(env, v, name, "()F", NULL);
    float f;
    memcpy(&f, &bits, sizeof(f));
    return f;
}

static void view_said(void *env, jref v, jref group, jref text, int depth, int *left)
{
    static const char *const kept[3] = { "", ", INVISIBLE", ", GONE" };
    const int seen = (int)view_asked(env, v, "getVisibility", "()I", NULL) / 4, id = (int)view_asked(env, v, "getId", "()I", NULL);
    const float alpha = view_float(env, v, "getAlpha"), tx = view_float(env, v, "getTranslationX"), ty = view_float(env, v, "getTranslationY"), scale = view_float(env, v, "getScaleX");
    char line[600];
    size_t at = 0;
    jref c = MG_GFN(f_r_er, FN(env, J_GetObjectClass))(env, v);
    char *name = class_name_of(env, c);
    if ((*left)-- <= 0) { free(name); return; }
    at += mg_put(line + at, sizeof(line) - at, "views: %*s%s", depth * 2, "", name);
    free(name);
    if (id > 0) {
        const u64 arg = (u32)id;
        jref res = (jref)(mg_addr)view_asked(env, v, "getResources", "()Landroid/content/res/Resources;", NULL);
        jref s = res ? (jref)(mg_addr)view_asked(env, res, "getResourceEntryName", "(I)Ljava/lang/String;", &arg) : NULL;
        char *n = s ? string_chars(env, s) : NULL;
        at += mg_put(line + at, sizeof(line) - at, " %s", n ? n : "#?");
        free(n);
    }
    at += mg_put(line + at, sizeof(line) - at, " %d,%d %dx%d%s", (int)view_asked(env, v, "getLeft", "()I", NULL), (int)view_asked(env, v, "getTop", "()I", NULL), (int)view_asked(env, v, "getWidth", "()I", NULL),
                 (int)view_asked(env, v, "getHeight", "()I", NULL), seen >= 0 && seen < 3 ? kept[seen] : "");
    if (alpha != 1.0f) at += mg_put(line + at, sizeof(line) - at, ", alpha %.2f", (double)alpha);
    if (tx != 0 || ty != 0) at += mg_put(line + at, sizeof(line) - at, ", moved %.0f,%.0f", (double)tx, (double)ty);
    if (scale != 1.0f) at += mg_put(line + at, sizeof(line) - at, ", scale %.2f", (double)scale);
    if (text && (MG_GFN(f_w_err, FN(env, J_IsInstanceOf))(env, v, text) & 0xFF)) {
        jref t = (jref)(mg_addr)view_asked(env, v, "getText", "()Ljava/lang/CharSequence;", NULL), s = t ? (jref)(mg_addr)view_asked(env, t, "toString", "()Ljava/lang/String;", NULL) : NULL;
        char *n = s ? string_chars(env, s) : NULL;
        if (n && n[0]) at += mg_put(line + at, sizeof(line) - at, " \"%.60s\"", n);
        free(n);
    }
    if (group && (MG_GFN(f_w_err, FN(env, J_IsInstanceOf))(env, v, group) & 0xFF)) {
        const int n = (int)view_asked(env, v, "getChildCount", "()I", NULL);
        int i;
        if (n) at += mg_put(line + at, sizeof(line) - at, ", %d in it", n);
        mg_info("%s", line);
        for (i = 0; seen != 2 && i < n && *left > 0; i++) {
            const u64 arg = (u32)i;
            jref w;
            if (MG_GFN(u32 (*)(void *, u32), FN(env, J_PushLocalFrame))(env, 32) != 0) { exc_clear(env); return; }
            w = (jref)(mg_addr)view_asked(env, v, "getChildAt", "(I)Landroid/view/View;", &arg);
            if (w && depth < 60) view_said(env, w, group, text, depth + 1, left);
            MG_GFN(f_r_er, FN(env, J_PopLocalFrame))(env, NULL);
        }
    } else mg_info("%s", line);
}

static MG_HOSTCB void views_main(void *unused)
{
    void *env;
    (void)unused;
    mg_sleep_ns((u64)g_views_s * 1000000000);
    if (mg_run_over() || !mg_artvm_attach("Megler views", true) || !(env = live_env())) return;
    while (!mg_run_over()) {
        int left = 3000, i, n;
        jref c, m, list;
        if (MG_GFN(u32 (*)(void *, u32), FN(env, J_PushLocalFrame))(env, 64) != 0) break;
        c = find_class(env, "megler/ViewRoot");
        m = c ? MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, c, "roots", "()Ljava/util/ArrayList;") : NULL;
        list = m ? (jref)(mg_addr)call_a(env, c, m, 'L', NULL, true) : NULL;
        if (exc(env)) exc_clear(env);
        n = list ? (int)view_asked(env, list, "size", "()I", NULL) : 0;
        mg_info("views: %d windows (the flag say-views-%d)", n, g_views_s);
        for (i = 0; i < n; i++) {
            const u64 arg = (u32)i;
            jref r = (jref)(mg_addr)view_asked(env, list, "get", "(I)Ljava/lang/Object;", &arg), v;
            jref f = r ? MG_GFN(f_r_errs, FN(env, J_GetFieldID))(env, c, "mView", "Landroid/view/View;") : NULL;
            if (exc(env)) exc_clear(env);
            v = f ? (jref)(mg_addr)MG_GFN(f_w_err0, FN(env, J_GetField0))(env, r, f) : NULL;
            if (v) view_said(env, v, find_class(env, "android/view/ViewGroup"), find_class(env, "android/widget/TextView"), 0, &left);
        }
        MG_GFN(f_r_er, FN(env, J_PopLocalFrame))(env, NULL);
        mg_sleep_ns((u64)g_views_s * 1000000000);
    }
    mg_artvm_detach();
}

static void views_when_flagged(void)
{
    mg_thread *t;
    mg_flags_each("say-views-", views_flag, NULL);
    if (g_views_s && (t = mg_thread_start(views_main, NULL, 512u << 10, "views")) != NULL) mg_thread_detach(t);
}

static MG_HOSTCB void stuck_main(void *seconds)
{
    mg_jvalue v;
    if (mg_run_over() || !mg_artvm_attach("Megler stuck", true)) return;
    memset(&v, 0, sizeof(v));
    v.i = (i32)(mg_addr)seconds;
    if (!mg_artvm_call_static("megler/Stuck", "say", "(I)V", &v, NULL)) mg_warn("stuck: the main thread has stood in a wait for %d s, and where the others are could not be read", (int)v.i);
    mg_artvm_detach();
}

void mg_artvm_stuck_say(int seconds)
{
    mg_thread *t = mg_thread_start(stuck_main, (void *)(mg_addr)seconds, 512u << 10, "stuck");
    if (t) mg_thread_detach(t);
}

bool mg_artvm_hot_say(void)
{
    static char text[3200];            /* (hot_main's alone) */
    u32 n;
    char *p, *next;
    if (!HS.ms || !HS.report || mg_run_over()) return false;
    n = MG_GFN(u32 (*)(void *, u32), HS.report)(text, (u32)sizeof(text));
    if (n >= sizeof(text)) n = sizeof(text) - 1;
    text[n] = 0;
    for (p = text; p && *p; p = next) {
        next = strchr(p, '\n');
        if (next) *next++ = 0;
        if (*p) mg_info("%s", p);
    }
    return true;
}

/*
 * The first call of each of the framework's methods that are signatures alone, with who called it (patch-art.py, stubsaid): kept as ART tells them, on
 * the thread that calls, and said with the ten seconds' lines, several on a line. What an app asked for that is not there: Megler's own runtime
 * says each at once ("api: ... is a stub here"). The flag no-stub-report leaves them out.
 */
static struct {
    mg_lock lock;
    char text[16384];
    size_t used;
    u32 kept, lost, all;
} SC = { MG_LOCK_INIT };

/*
 * A function of the core's as ART is given it: ART's compiled code keeps its thread in r9 across every call, which iOS's own functions
 * may change (mg_host_entry, a stub there that puts it back; the function itself elsewhere).
 */
static void *entry(void *fn) { return mg_host_entry(fn); }

static void stub_called(const char *method, const char *caller)
{
    char one[400];
    int n = snprintf(one, sizeof(one), "%s <- %s\n", method ? method : "?", caller ? caller : "?");
    if (n <= 0) return;
    if (n >= (int)sizeof(one)) {
        n = (int)sizeof(one) - 1;
        one[n - 1] = '\n';
    }
    mg_lock_acquire(&SC.lock);
    SC.all++;
    if (SC.used + (size_t)n <= sizeof(SC.text)) {
        memcpy(SC.text + SC.used, one, (size_t)n);
        SC.used += (size_t)n;
        SC.kept++;
    } else {
        SC.lost++;
    }
    mg_lock_release(&SC.lock);
}

void mg_artvm_stubs_say(void)
{
    char *text, *p, *next, line[960];
    size_t used, at = 0;
    u32 lost, all, on_line = 0;
    if (!SC.used) return;
    text = (char *)malloc(sizeof(SC.text) + 1);
    if (!text) return;
    mg_lock_acquire(&SC.lock);
    used = SC.used;
    memcpy(text, SC.text, used);
    lost = SC.lost;
    all = SC.all;
    SC.used = 0;
    SC.kept = SC.lost = 0;
    mg_lock_release(&SC.lock);
    text[used] = 0;
    for (p = text; p && *p; p = next) {
        size_t n;
        next = strchr(p, '\n');
        if (next) *next++ = 0;
        n = strlen(p);
        if (on_line && at + n + 2 >= sizeof(line)) {
            mg_info("api: stubs called: %s", line);
            on_line = 0;
        }
        if (!on_line) at = 0;
        at += mg_put(line + at, sizeof(line) - at, "%s%s", on_line ? "; " : "", p);
        on_line++;
    }
    if (on_line) mg_info("api: stubs called: %s", line);
    mg_info("api: %u of the framework's signatures called so far, each said once with who called it first%s", (unsigned)all, lost ? "; more came at once than could be kept" : "");
    free(text);
}

/* Which they are (tools/framework-stub-bits.py), given to ART before it is made; ART changes the bytes, which stay. */
static void stubs_set(mg_lib *art)
{
    const mg_addr set = (mg_addr)mg_ld_sym(art, "MeglerStubsSet");
    void **called = (void **)mg_ld_sym(art, "MeglerStubCalled");
    char *path;
    u8 *bits;
    size_t size = 0;
    if (!set || !called || mg_flag("no-stub-report")) return;
    path = mg_sprintf("%s/framework/megler-stubs.bits", P.root);
    bits = mg_file_read_all(path, &size);
    free(path);
    if (!bits) return;
    if (MG_GFN(i32 (*)(u8 *, size_t), set)(bits, size) <= 0) {
        mg_warn("art: framework/megler-stubs.bits is not what ART takes: what an app asks for that is not there is not said");
        free(bits);
        return;
    }
    *called = entry((void *)stub_called);
}

void mg_artvm_hot_rest(bool rest)
{
    if (!HS.ms || !HS.interval) return;
    MG_GFN(void (*)(u32), HS.interval)(rest ? 0 : HS.ms);
}

/* ART's own counts of its collections and the time they took (VMDebug.getRuntimeStat, milliseconds there). */
/*
 * Around ART's opening of a class loader's native library (OpenNativeLibrary, tools/android9-art/stubs.cc): the linker's
 * scope of the process that loader is of (megler.Processes; a loader the scope's code made below its own is that
 * scope's too), so that another of the app's processes has copies of its libraries of its own, as Megler's runtime has
 * them (Runtime.nativeLoad, dvm/mg_dvm_jvm.c). Called by guest code: pointers and ints alone.
 */
int mg_dvm_loader_scope(mg_jobj *loader);
int mg_dvm_library_scope(int scope);
static void loading_in(int scope);
static int library_scope_enter(void *env, void *loader)
{
    mg_artvm_call call;
    mg_jobj *o;
    int scope = 0, depth;
    (void)env;
    /* (In a native of ART's, Runtime.nativeLoad: the loaders' handles held till here is done, as in code_process_art, dvm/mg_dvm_art.c.) */
    mg_artvm_call_begin(&call);
    o = loader ? mg_artvm_handle(loader) : NULL;
    for (depth = 0; o && depth < 8; depth++) {
        mg_jvalue r;
        if ((scope = mg_dvm_library_scope(mg_dvm_loader_scope(o))) > 0) break;
        r.l = NULL;
        if (!mg_artvm_call_virtual(o, "getParent", "()Ljava/lang/ClassLoader;", NULL, &r)) {
            mg_artvm_clear_pending();
            break;
        }
        o = r.l;
    }
    mg_artvm_call_end(&call);
    loading_in(scope);
    return mg_ld_set_scope(scope > 0 ? scope : 0);
}
static void library_scope_leave(int previous)
{
    /* (Its JNI_OnLoad comes next, in the same native method: in its process's scope too, which that method's end leaves, native_scope_leave.) */
    if (!mg_gthread_self()->loading) mg_ld_set_scope(previous);
}

/*
 * The linker's scope around every native method's call (ART's JniMethodStart and its end: tools/android9-art/patch-art.py,
 * "jniscope"), by the loader of the method's class, as Megler's runtime sets it (dvm/mg_dvm_interp.c): a scope loader's
 * object (its address; the collector never moves one) is known from openApk under ART (mg_artvm_note_scope_loader), any
 * other is the app's own, scope 0. The scope before is kept on a stack of the thread's own for the call's end.
 *
 * And a call of the code of one of the app's other processes is counted for as long as it is under way, whatever it calls
 * (mg_bionic_process_code): the end of that process waits for it before the libraries go (process_end_main). Not counted, a
 * thread was seen there only while its scope was the process's -- not in what the call made Java do, nor in a library's
 * JNI_OnLoad, which ART calls in Runtime.nativeLoad, a method of the boot class path's -- and the library went from under it.
 */
#define SCOPED_LOADERS MG_LD_PROCESS_SCOPES
static void *g_scope_loader[SCOPED_LOADERS];  /* by scope: its loader's object, as ART has it */
static volatile int g_scopes_end;              /* past the last that has one */
static volatile i32 g_scopes_noted;            /* how many have been noted: what a thread knows of a loader is good for as long as there is no more */
/*
 * A thread's own, of the native methods it is in. One variable of the thread's, found once a call: each of a thread's variables is looked up where the
 * compiler has none of the system's to give it (QNX: host/mg_emutls_qnx.c), and the sixteen looks of a call's way in and out were a fortieth of the
 * processor's time in the Play Store's start.
 */
#define SCOPES_DEEP 64
typedef struct native_scopes {
    int depth;
    bool platform;                             /* the one running is one of the boot class path's, of no loader; kept with the scope on the stack */
    int stack[SCOPES_DEEP];
    u16 counted[SCOPES_DEEP];                  /* the process each is counted in, 0 for none, and what else is to be known of the call: */
    /* The loader last looked for among the scopes', and which it was: the app's own, mostly, which is none of them, and that took a look at each of them at every call. */
    const void *loader;
    int loader_scope;
    i32 loader_noted;
} native_scopes;
static MG_THREAD_LOCAL native_scopes t_scopes;
#define COUNT_LOADING 0x8000                   /* counted by its library's loading */
#define COUNT_REFUSED 0x4000                   /* of a process that has ended: no native code is found for it */
#define COUNT_SCOPE 0xFF
#define SCOPE_PLATFORM_NATIVE 0x40000000
int mg_artvm_thread_state(const mg_gthread *t)
{
    /* (Bionic's TLS slot 7, TLS_SLOT_ART_THREAD_SELF: the thread's art::Thread, which begins with flags and state, 16 bits each.) */
    const volatile u16 *self;
    if (!P.art_hi || !t->tp || !(self = (const volatile u16 *)t->tp[7])) return 0;
    return self[1];
}
bool mg_artvm_is_code(mg_addr a) { return a >= P.art_lo && a < P.art_hi; }

bool mg_artvm_in_platform_native(void)
{
    /*
     * The method's own code, not ART's in the middle of something: the thread is in the state kNative (JNIEnvExt's self_, whose
     * first word is flags and state, 16 bits each), as it runs a native method. ART's own reads come in another -- a thread's
     * dump, asked for by SIGQUIT, reads /proc/self/task/<tid>/stat with the thread runnable --, where no Java may be called.
     */
    const u16 *const *env;
    if (!t_scopes.platform || !(env = (const u16 *const *)mg_artvm_env())) return false;
    return env[1] && env[1][1] == MG_ART_NATIVE;
}
/* The loader of the outermost frame of an exception's backtrace that is an app's or a service's code (MeglerThrowableLoader),
   or NULL: none such, or libcore has dropped the backtrace. */
mg_jobj *mg_artvm_throwable_loader(mg_jobj *t)
{
    void *env = mg_artvm_env();
    if (!env || !t || !A.throwable_loader) return NULL;
    return mg_artvm_handle(MG_GFN(f_r_er, A.throwable_loader)(env, mg_artvm_ref(t)));
}

void mg_artvm_note_scope_loader(mg_jobj *loader, int scope)
{
    void *env = mg_artvm_env();
    if (scope <= 0 || scope >= SCOPED_LOADERS || !env || !A.object_address || !loader) return;
    g_scope_loader[scope] = MG_GFN(f_p_er, A.object_address)(env, mg_artvm_ref(loader));
    if (scope >= g_scopes_end) g_scopes_end = scope + 1;
    mg_atomic_add(&g_scopes_noted, 1);
}
static int native_scope_enter(void *loader)
{
    native_scopes *const t = &t_scopes;
    const int at = t->depth;
    int scope = 0, i, previous, ended = 0;
    if (loader) {
        const i32 noted = g_scopes_noted;            /* (Who runs a class of a loader has come to it since that was noted.) */
        if (loader == t->loader && noted == t->loader_noted) {
            scope = t->loader_scope;
        } else {
            for (i = 1; i < g_scopes_end; i++)
                if (g_scope_loader[i] == loader) { scope = i; break; }
            t->loader = loader;
            t->loader_scope = scope;
            t->loader_noted = noted;
        }
    }
    previous = mg_ld_set_scope(scope);
    if (at < SCOPES_DEEP) {
        t->stack[at] = previous | (t->platform ? SCOPE_PLATFORM_NATIVE : 0);
        t->counted[at] = 0;
        if (scope && mg_bionic_process_pid(scope)) {
            mg_bionic_process_code(scope, 1);
            t->counted[at] = (u16)scope;
        }
    }
    /* (Asked once it is counted: the process's end says so first and looks at the counts then.) */
    if (scope && mg_bionic_scope_ended(scope)) {
        ended = 1;
        if (at < SCOPES_DEEP) t->counted[at] |= COUNT_REFUSED;
    }
    t->depth = at + 1;
    t->platform = !loader;
    return ended;
}
static void native_scope_leave(void)
{
    native_scopes *const t = &t_scopes;
    const int at = t->depth - 1;
    if (at < 0) return;
    t->depth = at;
    if (at < SCOPES_DEEP) {
        const u16 counted = t->counted[at];
        const int was = t->stack[at];
        if (counted & COUNT_SCOPE) mg_bionic_process_code(counted & COUNT_SCOPE, -1);
        if (counted & COUNT_LOADING) mg_bionic_process_loading(counted & COUNT_SCOPE, -1);
        mg_ld_set_scope(was & ~SCOPE_PLATFORM_NATIVE);
        t->platform = (was & SCOPE_PLATFORM_NATIVE) != 0;
    }
}
/* The native method running (Runtime.nativeLoad) loads a library of the process of `scope` (library_scope_enter): counted in it to its end. */
static void loading_in(int scope)
{
    native_scopes *const t = &t_scopes;
    const int at = t->depth - 1;
    if (scope <= 0 || at < 0 || at >= SCOPES_DEEP || t->counted[at] || !mg_bionic_process_pid(scope)) return;
    mg_bionic_process_code(scope, 1);
    t->counted[at] = (u16)(scope | COUNT_LOADING);
    mg_bionic_process_loading(scope, 1);
}
/* For JavaVMExt::FindCodeForNativeMethod (patch-art.py, MeglerCallRefused): the pid of the process whose native method the thread is in, where that was refused. */
static int call_refused(void)
{
    const native_scopes *const t = &t_scopes;
    const int at = t->depth - 1;
    if (at < 0 || at >= SCOPES_DEEP || !(t->counted[at] & COUNT_REFUSED)) return 0;
    return mg_bionic_process_pid(t->counted[at] & COUNT_SCOPE);
}

bool mg_artvm_monitor_exit(mg_jobj *o)
{
    void *const env = live_env();
    bool ok;
    if (!env || !o) return false;
    ok = MG_GFN(i32 (*)(void *, jref), FN(env, J_MonitorExit))(env, mg_artvm_ref(o)) == 0;
    if (exc(env)) exc_clear(env);                 /* (IllegalMonitorStateException) */
    return ok;
}

/*
 * The calling thread is about to stop for good, its process ended (bionic/mg_libc_misc.c, process_thread_end): true where ART knows nothing of
 * it any more and it may end -- it never did, or it is detached now, in native code (kNative). Java's frames below that, of the native methods it is in and
 * of what called them, are forgotten first (patch-art.py, MeglerForgetFrames), or a collection would read them where the stack was. A thread one
 * of whose methods holds a lock stays, and waits, and so does one that waits in a native method of libcore's, whose stack others' reads go through.
 */
bool mg_artvm_leave(const mg_gthread *t)
{
    const int state = mg_artvm_thread_state(t);
    void *env;
    if (!state) return true;
    if (state != MG_ART_NATIVE || !A.vm || !(env = live_env())) return false;
    /* (An exception it left goes with it: ART would hand it to the handler of uncaught ones, the app's.) */
    MG_GFN(f_w_e, FN(env, J_ExceptionClear))(env);
    unpin_all(env);
    if (t_scopes.depth > 0) {
        if (!A.forget_frames || !MG_GFN(i32 (*)(void *), A.forget_frames)(env)) return false;
        mg_info("art: the thread %d (%s) of an ended process goes, and what it was in the middle of in Java, %d native methods deep, with it", (int)t->tid, t->name,
                t_scopes.depth);
        t_scopes.depth = 0;
        t_scopes.platform = false;
    }
    MG_GFN(i32 (*)(void *), VMFN(A.vm, V_DetachCurrentThread))(A.vm);
    t_env = NULL;
    return mg_artvm_thread_state(t) == 0;
}

/*
 * What Megler's natives ask of a collector, asked of ART's when it runs the app (dvm/mg_dvm_gc.c routes here): a
 * collection (Runtime.gc), finalization (VMRuntime.runFinalization), and native memory made that counts toward the next
 * collection (VMRuntime.registerNativeAllocation, as a Bitmap's NativeAllocationRegistry tells Android's). Megler's own
 * collector was asked before, which does not run under ART: Facebook on 0.1.0.937 had 113 bitmaps of 46 MB when one more
 * found no room, "not collected: the runtime is not running" twenty times, and ended out of memory at 1485 MB.
 *
 * Only on a thread ART has (attached): a thread of the layer's own that ART does not know is not attached for it (one
 * attached and ended without a detach is ART's abort). Native memory counted on such a thread waits for the next count
 * on one of ART's, and is said to ART a megabyte at a time: its watermark is 16 MB (-XX:HeapMaxFree).
 */
static volatile i32 g_native_pending;

static bool collector_ready(void *env)
{
    jref c, o;
    if (A.m_gc && A.m_register_native && A.m_run_finalization) return true;
    mg_lock_acquire(&A.lock);
    if (!A.m_gc) {
        c = find_class(env, "java/lang/Runtime");
        if (c) {
            jref get = MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, c, "getRuntime", "()Ljava/lang/Runtime;");
            o = get ? (jref)(mg_addr)call_a(env, c, get, 'L', NULL, true) : NULL;
            if (exc(env)) { exc_clear(env); o = NULL; }
            A.runtime = new_global(env, o);
            del_local(env, o);
            A.m_gc = A.runtime ? MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "gc", "()V") : NULL;
            del_local(env, c);
        }
        c = find_class(env, "dalvik/system/VMRuntime");
        if (c) {
            jref get = MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, c, "getRuntime", "()Ldalvik/system/VMRuntime;");
            o = get ? (jref)(mg_addr)call_a(env, c, get, 'L', NULL, true) : NULL;
            if (exc(env)) { exc_clear(env); o = NULL; }
            A.vmruntime = new_global(env, o);
            A.c_vmruntime = new_global(env, c);
            del_local(env, o);
            A.m_run_finalization = MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, c, "runFinalization", "(J)V");
            A.m_register_native = A.vmruntime ? MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "registerNativeAllocation", "(I)V") : NULL;
            del_local(env, c);
        }
        if (exc(env)) exc_clear(env);
    }
    mg_lock_release(&A.lock);
    return A.m_gc && A.m_register_native && A.m_run_finalization;
}

void mg_artvm_handle_counts(u32 *handles, u32 *strong, u32 *weak, u32 *released)
{
    mg_lock_acquire(&A.lock);
    if (handles) *handles = (u32)A.nhandles;
    if (strong) *strong = (u32)A.nstrong;
    if (weak) *weak = (u32)A.nweak;
    if (released) *released = A.released_live;
    mg_lock_release(&A.lock);
}

bool mg_artvm_gc(const char *reason)
{
    void *env = live_env();
    u64 t0;
    if (!env || !A.on || !collector_ready(env)) return false;
    t0 = mg_time_monotonic_ns();
    call_a(env, A.runtime, A.m_gc, 'V', NULL, false);
    if (exc(env)) exc_clear(env);
    {
        static volatile i32 said;
        if (mg_atomic_add(&said, 1) <= 20)
            mg_info("art: collected for Megler (%s): %.1f ms", reason ? reason : "asked", (double)(mg_time_monotonic_ns() - t0) / 1e6);
    }
    return true;
}

void mg_artvm_run_finalization(void)
{
    void *env = live_env();
    u64 ms = 10000;
    if (!env || !A.on || !collector_ready(env)) return;
    call_a(env, A.c_vmruntime, A.m_run_finalization, 'V', &ms, true);
    if (exc(env)) exc_clear(env);
}

void mg_artvm_native_allocation(i64 bytes)
{
    void *env;
    i32 pending;
    /* (What is freed is not said: as Megler's collector counts it, only what grows counts toward the next collection.) */
    if (bytes <= 0) return;
    if (bytes > 0x40000000) bytes = 0x40000000;
    pending = mg_atomic_add(&g_native_pending, (i32)bytes) + (i32)bytes;
    if (pending < (1 << 20) || !(env = live_env()) || !A.on || !collector_ready(env)) return;
    pending = mg_atomic_xchg(&g_native_pending, 0);
    if (pending > 0) {
        u64 arg = (u64)(u32)pending;
        call_a(env, A.vmruntime, A.m_register_native, 'V', &arg, false);
        if (exc(env)) exc_clear(env);
    }
}

/*
 * The heap's tail. ART reserves its heap's capacity (-Xmx, 256 MB) whole as it starts, one range -- its main space -- and
 * Facebook's heap never took more than 138 MB of it (0.1.0.950, HP Elite x3: 89-119 MB live), while its 32-bit process
 * ended with 104 MB of addresses free in stretches of 7 MB at most, and a picture (Bitmap 1536x2048, 12 MB) found no room.
 * Android gives an app a growth limit below that capacity (dalvik.vm.heapgrowthlimit, 192 MB on a phone of 3 or 4 GB, its
 * capacity dalvik.vm.heapsize 512): an app without largeHeap is clamped to it as it is bound (VMRuntime.clampGrowthLimit,
 * whose Heap::ClampGrowthLimit unmaps the main space past the limit), one with largeHeap has it cleared (clearGrowthLimit).
 *
 * Here the heap starts with that limit (-XX:HeapGrowthLimit, 192 MB; the flag art-heap-limit-<MB>, 0 for none, as before)
 * and its main space in pieces (mg_mmap_set_heap_pieces), so that what ART unmaps of it goes back to the system. An app
 * without largeHeap is clamped as it is bound, as on Android (mg_artvm_heap_bound). For one with largeHeap -- Facebook,
 * Spotify -- the tail is a reserve of the heap's own: cleared, the whole capacity the heap's, once the heap's footprint
 * comes within 48 MB of the limit (Facebook's reached 155 MB on 0.1.0.939, 139 of it live; Spotify's 173 on 0.1.0.934,
 * before the handles' leak was mended); clamped, its 64 MB the system's, once the addresses run short first: a reserve
 * of addresses given back, a mapping, a block of malloc or a picture that found no room, under 160 MB free or the largest
 * free stretch under 24 MB (drivers/mg_java.c, memory_look and the memory line). Whichever comes first stands for the rest of
 * the run. Checked on the main thread as frames are drawn (mg_artvm_heap_tick, every 5 s), and between its messages once one
 * of those was said (mg_artvm_heap_wanted, drivers/mg_java.c's pollInput): a game's main thread draws no frames, and
 * Arknights ended for want of addresses with its heap's 64 MB kept (0.1.0.974, HP Elite x3). And by a picture that found no
 * room (mg_artvm_heap_give, on its own thread) -- never by a thread ART does not know, nor one inside ART's own code: a
 * mapping that finds no room only asks for the next check (mg_artvm_heap_short).
 *
 * And once more, where an allocation finds no room with the heap clamped already: the limit goes down to twice what the heap
 * holds, 96 MB at the least, and what is past it is the system's too (heap_lower; libart's MeglerHeapLimit,
 * tools/android9-art/patch-art.py). Arknights' heap holds 61 MB, and 138 MB of its main space's addresses waited for a
 * growth that never came while the game ended for want of them, one start in four (0.1.0.977, HP Elite x3: the heap clamped 9 s
 * before the first mapping that found no room, both reserves gone within 0.3 s of it, malloc's 17 KB refused 4 s later).
 * Not for a heap whose double is near the limit as it is: Facebook's keeps what it may grow into, and an app told that its
 * memory is out by a limit of Megler's making is no better off. A thread whose allocation found no room, with nothing left
 * to give, waits a moment for the main thread to come to it (mg_artvm_heap_await), and wakes its loop for that.
 *
 * A first step of it comes before that: with fewer than 160 MB of addresses free the clamped heap's limit goes down to twice
 * what it holds, 128 MB at the least (mg_artvm_heap_low, drivers/mg_java.c's memory_look). On 0.1.0.978 Arknights' heap gave
 * what it did without 8 s after the first mapping that found no room, and 6 s after the game had ended for it, though the
 * addresses had been said to run short 18 s before that mapping.
 *
 * And a last one, once an allocation finds no room with that done, or with a heap whose double leaves nothing to give, and no reserve of
 * addresses is left either: the heap keeps room for 24 MB more than it holds, and the rest is the system's (heap_last). Subway Surfers
 * ended as a picture of 3 MB found no room while 83 MB waited behind its heap's 66 (0.1.0.1015, HP Elite x3). And where the reserves that
 * are left are smaller than what found no room.
 *
 * All of it at once, where what found no room is bigger than any reserve and the heap holds little (HEAP_SMALL). Each step leaves a hole of
 * its own, which the allocations between them cut up: Arknights' collector asks for blocks of 64 MB and a little more, the first of which
 * had the reserves; the heap, of 8 MB, then gave 64, 96 and 32 MB within half a second, the second block and one of 32 MB went into them as
 * they came, and the third found 63 MB at most with 282 free, and the game wrote at 0 (0.1.0.1046, HP Elite x3). In one piece the 192 MB
 * hold all three.
 */
#if defined(__APPLE__)
/* (A 32-bit iOS process has 750 MB of addresses for everything, not 2 GB: ART ended at its start, which found no 256 of them.
   Reddit's heap was 22 to 31 MB with its first page, Google Play services in it.) */
#define HEAP_CAPACITY_MB 80u
#define HEAP_LIMIT_MB 72u
#else
#define HEAP_CAPACITY_MB 256u
#define HEAP_LIMIT_MB 192u
#endif
#define HEAP_CLEAR_MARGIN ((u64)48 << 20)
#define HEAP_LOWEST ((u64)96 << 20)            /* the lowered limit at the least, once an allocation found no room */
#define HEAP_LOWEST_EARLY ((u64)128 << 20)     /* and while the addresses only run short */
#define HEAP_LOWER_LEAST ((u64)16 << 20)       /* what it is to give at the least */
#define HEAP_LAST_LEAST ((u64)64 << 20)        /* the last step: the limit at the least, */
#define HEAP_LAST_MARGIN ((u64)24 << 20)       /* and what the heap may still grow by */
#define HEAP_SMALL ((u64)32 << 20)             /* a heap of no more than this gives all it can at once to what is bigger than any reserve */

enum { HEAP_OPEN, HEAP_CLEARED, HEAP_CLAMPED };
enum { HEAP_AS_CLAMPED, HEAP_LOWER_EARLY, HEAP_LOWER_OUT, HEAP_LOWER_LAST };

static struct {
    u32 limit_mb;                  /* -XX:HeapGrowthLimit, below HEAP_CAPACITY_MB; 0: none */
    volatile i32 decided;          /* HEAP_OPEN until cleared or clamped */
    const char *volatile short_why; /* why the addresses were said to run short (a literal), NULL while they are not */
    u32 held_most;                 /* the reserves of addresses held at the most so far, MB */
    u64 footprint;                 /* the heap's footprint as it was decided */
    bool binding;                  /* it is being decided as the app is bound */
    jref m_total, m_clamp, m_clear;
    /* Once clamped: the limit lowered (heap_lower). */
    volatile u32 *set;             /* libart's MeglerHeapLimit; NULL in one without it */
    volatile i32 lowered;          /* HEAP_AS_CLAMPED; HEAP_LOWER_EARLY as the addresses ran short; HEAP_LOWER_OUT; HEAP_LOWER_LAST: not again */
    u32 now_mb;                    /* what it was lowered to */
    u32 given;                     /* mg_room_given as the heap was clamped, or lowered early */
    const char *volatile low_why;  /* the addresses said to be few (a literal), NULL while they were not */
    const char *volatile out_why;  /* the allocation that found no room since the last step (a literal), NULL while none did */
    volatile bool out_big;         /* and it wanted more than any reserve of addresses holds */
    u64 again, last_again;         /* a heap too big for it is looked at again then; the same for the last step */
    u32 main;                      /* the app's main thread, by number */
} H;

static void heap_limit_flag(const char *rest, void *user)
{
    char *end = NULL;
    long n = strtol(rest, &end, 10);
    if (end != rest && n >= 0 && n <= (long)HEAP_CAPACITY_MB) *(u32 *)user = (u32)n;
}

static void heap_start_flag(const char *rest, void *user)
{
    const int mb = atoi(rest);
    if (mb >= 4 && mb <= 192) *(u32 *)user = (u32)mb;
}

/*
 * What ART's heap starts with, but on a weak phone. On BlackBerry 10, whose two cores are the app's start's whole, more: each collection is 150 to 300 ms
 * of one of them, a fourteenth of Play Store's first 12 s, and one of the four goes (its front page after 9.7 s for 10.1).
 */
#if defined(__QNXNTO__)
#define HEAP_START_MB 48u
#else
#define HEAP_START_MB 16u
#endif

/* The growth limit the heap is made with (the flags art-heap-limit-<MB>, 0 or the capacity for none), its main space in pieces then. */
static u32 heap_limit_choose(void)
{
    u32 mb = sizeof(void *) == 4 ? HEAP_LIMIT_MB : 0;
    mg_flags_each("art-heap-limit-", heap_limit_flag, &mb);
    if (mb >= HEAP_CAPACITY_MB) mb = 0;
    if (mb && mb < 32) mb = 32;
    H.limit_mb = mb;
    mg_mmap_set_heap_pieces(mb != 0);
    return mb;
}

/* Runtime.totalMemory, VMRuntime.clampGrowthLimit and clearGrowthLimit, on an attached thread. */
static bool heap_methods(void *env)
{
    if (!collector_ready(env)) return false;
    if (H.m_total && H.m_clamp && H.m_clear) return true;
    mg_lock_acquire(&A.lock);
    if (!H.m_total) {
        jref c = find_class(env, "java/lang/Runtime");
        if (c) {
            H.m_total = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "totalMemory", "()J");
            del_local(env, c);
        }
        c = find_class(env, "dalvik/system/VMRuntime");
        if (c) {
            H.m_clamp = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "clampGrowthLimit", "()V");
            H.m_clear = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "clearGrowthLimit", "()V");
            del_local(env, c);
        }
        if (exc(env)) exc_clear(env);
    }
    mg_lock_release(&A.lock);
    return H.m_total && H.m_clamp && H.m_clear;
}

static u64 heap_footprint(void *env)
{
    u64 total = call_a(env, A.runtime, H.m_total, 'J', NULL, false);
    if (exc(env)) {
        exc_clear(env);
        total = 0;
    }
    return total;
}

/* The heap's limit cleared (`clamp` false) or clamped, once for the run: false where it was decided already. */
static bool heap_decide(void *env, bool clamp, const char *why, u64 footprint)
{
    u32 free0 = 0, largest0 = 0, free1 = 0, largest1 = 0, reserved = 0, committed = 0;
    char addresses[120];
    bool said;
    if (mg_atomic_cas(&H.decided, HEAP_OPEN, clamp ? HEAP_CLAMPED : HEAP_CLEARED) != HEAP_OPEN) return false;
    H.footprint = footprint;
    /* (Not as the app is bound: the addresses are gone through twice for it, a call for each of some thousand regions, at every start.) */
    said = !H.binding && mg_host_address_space(&free0, &largest0, &reserved, &committed);
    call_a(env, A.vmruntime, clamp ? H.m_clamp : H.m_clear, 'V', NULL, false);
    if (exc(env)) exc_clear(env);
    if (clamp) {
        mg_room_note();
        H.given = mg_room_given();
    }
    /* (The addresses as they are now and were, where the host says them: Windows does, POSIX's does not.) */
    addresses[0] = 0;
    if (said && mg_host_address_space(&free1, &largest1, &reserved, &committed))
        snprintf(addresses, sizeof(addresses), ": %u MB of addresses free now, the largest stretch %u (were %u and %u)", (unsigned)free1,
                 (unsigned)largest1, (unsigned)free0, (unsigned)largest0);
    if (clamp)
        mg_info("art: the heap clamped to its growth limit, %u MB of its %u (%s; its footprint %u MB)%s", (unsigned)H.limit_mb, HEAP_CAPACITY_MB, why,
                (unsigned)(footprint >> 20), addresses);
    else
        mg_info("art: the heap's growth limit cleared (%s): its footprint %u MB came within %u MB of the limit, %u MB; it may grow to %u MB, "
                "its %u MB past the limit kept reserved%s", why, (unsigned)(footprint >> 20), (unsigned)(HEAP_CLEAR_MARGIN >> 20), (unsigned)H.limit_mb,
                HEAP_CAPACITY_MB, (unsigned)(HEAP_CAPACITY_MB - H.limit_mb), addresses);
    return true;
}

/* Whether the last of it may go: an allocation found no room since the last step, and there is no reserve of addresses to give, or none as big as it. */
static bool heap_last(void)
{
    return H.out_why && H.lowered != HEAP_LOWER_LAST && (H.out_big || !mg_host_reserve_held(NULL)) && mg_time_monotonic_ns() >= H.last_again;
}

/*
 * Why the clamped heap's limit is to be lowered, and what it is to keep at the least: an allocation found no room since, or
 * found some only as a reserve was given for it; or the addresses are few, for the first step alone. NULL: it is not.
 */
static const char *heap_out(u64 *least)
{
    const char *why = H.out_why;
    *least = HEAP_LOWEST;
    if (H.lowered >= HEAP_LOWER_OUT) {
        *least = HEAP_LAST_LEAST;
        return heap_last() ? why : NULL;
    }
    if (!why && mg_room_given() != H.given) why = "room was made for an allocation that found none";
    if (!why && H.low_why && H.lowered == HEAP_AS_CLAMPED) {
        why = H.low_why;
        *least = HEAP_LOWEST_EARLY;
    }
    return why;
}

/* The clamped heap's limit lowered to twice its footprint, or in the last step to little more than that, each step once for the run; false where that gives too little (looked at again in 5 s: a collection may have made the heap smaller). */
static bool heap_lower_step(void *env, const char *why, u64 least, u64 footprint)
{
    const u64 now = mg_time_monotonic_ns();
    const i32 was = H.lowered, step = least == HEAP_LAST_LEAST ? HEAP_LOWER_LAST : least < HEAP_LOWEST_EARLY ? HEAP_LOWER_OUT : HEAP_LOWER_EARLY;
    const u32 from = H.now_mb ? H.now_mb : H.limit_mb;
    u64 limit = MG_ALIGN_UP(step == HEAP_LOWER_LAST ? footprint + HEAP_LAST_MARGIN : 2 * footprint, (u64)1 << 20), *const again = step == HEAP_LOWER_LAST ? &H.last_again : &H.again;
    u32 free0 = 0, largest0 = 0, free1 = 0, largest1 = 0, reserved = 0, committed = 0, got;
    char addresses[120];
    bool said;
    if (!H.set || was >= step || now < *again) return false;
    if (limit < least) limit = least;
    *again = now + 5000000000ull;
    if (limit + HEAP_LOWER_LEAST > ((u64)from << 20) || mg_atomic_cas(&H.lowered, was, step) != was) return false;
    said = mg_host_address_space(&free0, &largest0, &reserved, &committed);
    *H.set = (u32)limit;
    call_a(env, A.vmruntime, H.m_clamp, 'V', NULL, false);
    if (exc(env)) exc_clear(env);
    got = *H.set;
    *H.set = 0;
    if (!got) {
        mg_info("art: the heap's growth limit not lowered to %u MB (%s): its footprint, %u MB, grew past it", (unsigned)(limit >> 20), why,
                (unsigned)(footprint >> 20));
        mg_atomic_xchg(&H.lowered, was);
        return false;
    }
    H.now_mb = got >> 20;
    *again = 0;
    /* (Done for: the next that finds none asks for the last step.) */
    if (step >= HEAP_LOWER_OUT) {
        H.out_why = NULL;
        H.out_big = false;
    }
    mg_room_note();
    H.given = mg_room_given();
    addresses[0] = 0;
    if (said && mg_host_address_space(&free1, &largest1, &reserved, &committed))
        snprintf(addresses, sizeof(addresses), ": %u MB of addresses free now, the largest stretch %u (were %u and %u)", (unsigned)free1,
                 (unsigned)largest1, (unsigned)free0, (unsigned)largest0);
    mg_info("art: the heap's growth limit lowered from %u MB to %u (%s; its footprint %u MB)%s", (unsigned)from, (unsigned)H.now_mb, why,
            (unsigned)(footprint >> 20), addresses);
    return true;
}

static bool heap_lower(void *env, const char *why, u64 least, u64 footprint)
{
    static volatile i32 busy;      /* the main thread's look and a picture's thread may come to it at once */
    bool given;
    if (mg_atomic_cas(&busy, 0, 1) != 0) return false;
    given = heap_lower_step(env, why, least, footprint);
    /* (Where its double leaves nothing to give: a heap of 100 MB.) */
    if (!given && least != HEAP_LAST_LEAST && heap_last()) given = heap_lower_step(env, why, HEAP_LAST_LEAST, footprint);
    mg_atomic_xchg(&busy, 0);
    return given;
}

void mg_artvm_heap_short(const char *why)
{
    if (!H.limit_mb || H.decided != HEAP_OPEN || H.short_why) return;
    mg_atomic_cas_ptr((void *volatile *)(void *)&H.short_why, NULL, (void *)why);
}

void mg_artvm_heap_out(const char *why, u64 bytes)
{
    u32 count = 0;
    const u32 held = mg_host_reserve_held(&count);
    if (count && bytes > ((u64)(held / count) << 20)) H.out_big = true;
    if (H.decided != HEAP_CLAMPED) mg_artvm_heap_short(why);
    if (!H.out_why && (H.decided == HEAP_CLAMPED || H.out_big)) mg_atomic_cas_ptr((void *volatile *)(void *)&H.out_why, NULL, (void *)why);
}

void mg_artvm_heap_low(const char *why)
{
    if (H.decided != HEAP_CLAMPED) mg_artvm_heap_short(why);
    else if (!H.low_why) mg_atomic_cas_ptr((void *volatile *)(void *)&H.low_why, NULL, (void *)why);
}

bool mg_artvm_heap_await(void)
{
    static volatile i32 times;
    const u32 given = mg_room_given();
    const u64 until = mg_time_monotonic_ns() + 250000000ull;
    if (!mg_artvm_heap_wanted() || mg_thread_self_id() == H.main || mg_atomic_add(&times, 1) > 16) return false;
    if (mg_main_loop_wake) mg_main_loop_wake();
    while (mg_room_given() == given && mg_artvm_heap_wanted() && mg_time_monotonic_ns() < until) mg_sleep_ns(5000000ull);
    return mg_room_given() != given;
}

void mg_artvm_heap_bound(bool large_heap)
{
    void *env = live_env();
    H.main = mg_thread_self_id();
    if (!H.limit_mb || !A.on || !env || !heap_methods(env)) return;
    /* (The flag art-heap-large: as an app with largeHeap, its tail kept for it -- to try Facebook's way with another app.) */
    if (!large_heap && mg_flag("art-heap-large")) large_heap = true;
    if (!large_heap) {
        H.binding = true;
        heap_decide(env, true, "the app has no largeHeap: as Android clamps it as it binds the app", heap_footprint(env));
        H.binding = false;
        return;
    }
    mg_info("art: the heap's growth limit %u MB of its %u (largeHeap): the %u MB past it kept for the heap until its footprint comes within "
            "%u MB of the limit, or for the rest of the process once the addresses run short (the flag art-heap-limit-<MB>)",
            (unsigned)H.limit_mb, HEAP_CAPACITY_MB, (unsigned)(HEAP_CAPACITY_MB - H.limit_mb), (unsigned)(HEAP_CLEAR_MARGIN >> 20));
}

/* Whether the addresses run short (and why): said so, or room made for an allocation that found none, or a reserve of addresses given back since the most were held. */
static const char *heap_short(void)
{
    const char *why = H.short_why;
    u32 held = mg_host_reserve_held(NULL);
    if (held > H.held_most) H.held_most = held;
    if (!why && held < H.held_most) why = "a reserve of addresses was given back";
    if (!why && mg_room_given()) why = "room was made for an allocation that found none";
    return why;
}

bool mg_artvm_heap_wanted(void)
{
    u64 least;
    if (!H.limit_mb) return false;
    if (H.decided == HEAP_OPEN) return H.short_why || mg_room_given();
    return H.decided == HEAP_CLAMPED && H.set && ((heap_out(&least) && mg_time_monotonic_ns() >= (least == HEAP_LAST_LEAST ? H.last_again : H.again)) || heap_last());
}

void mg_artvm_heap_tick(void)
{
    void *env;
    const char *why;
    u64 footprint, least;
    if (!H.limit_mb || (H.decided != HEAP_OPEN && !mg_artvm_heap_wanted()) || !A.on || !(env = live_env()) || !heap_methods(env)) return;
    footprint = heap_footprint(env);
    if (!footprint) return;
    if (H.decided == HEAP_OPEN) {
        if (footprint + HEAP_CLEAR_MARGIN > ((u64)H.limit_mb << 20)) {
            heap_decide(env, false, "the heap needs it", footprint);
            return;
        }
        if ((why = heap_short()) == NULL || !heap_decide(env, true, why, footprint) || !H.set || !H.out_big) return;
    }
    if (H.decided != HEAP_CLAMPED || (why = heap_out(&least)) == NULL) return;
    if (H.out_big && footprint <= HEAP_SMALL && heap_last()) least = HEAP_LAST_LEAST;
    heap_lower(env, why, least, footprint);
}

bool mg_artvm_heap_give(const char *why)
{
    void *env;
    u64 footprint;
    if (!H.limit_mb || H.decided == HEAP_CLEARED || H.lowered >= HEAP_LOWER_OUT || !A.on || !(env = live_env()) || !heap_methods(env)) return false;
    footprint = heap_footprint(env);
    if (H.decided == HEAP_CLAMPED) return footprint && heap_lower(env, why, HEAP_LOWEST, footprint);
    /* (A heap that needs its tail keeps it: cleared, the picture is left to the collection.) */
    if (!footprint || footprint + HEAP_CLEAR_MARGIN > ((u64)H.limit_mb << 20)) {
        if (footprint) heap_decide(env, false, "the heap needs it", footprint);
        return false;
    }
    return heap_decide(env, true, why, footprint);
}

bool mg_artvm_heap_give_last(const char *why)
{
    void *env;
    u64 footprint;
    if (!H.limit_mb || H.decided != HEAP_CLAMPED || !A.on || !(env = live_env()) || !heap_methods(env)) return false;
    mg_artvm_heap_out(why, 0);
    footprint = heap_footprint(env);
    return footprint && heap_last() && heap_lower(env, why, HEAP_LAST_LEAST, footprint);
}

u32 mg_artvm_heap_limit_mb(void) { return A.on ? H.limit_mb : 0; }

void mg_artvm_heap_said(char *out, size_t cap)
{
    if (!cap) return;
    out[0] = 0;
    if (!H.limit_mb || !A.on) return;
    if (H.lowered && H.now_mb) {
        snprintf(out, cap, "; the heap's growth limit lowered to %u MB of %u, the rest the system's", (unsigned)H.now_mb, HEAP_CAPACITY_MB);
        return;
    }
    snprintf(out, cap, "; the heap's growth limit %u MB of %u, %s", (unsigned)H.limit_mb, HEAP_CAPACITY_MB,
             H.decided == HEAP_CLEARED ? "cleared" : H.decided == HEAP_CLAMPED ? "clamped, its tail the system's" : "its tail kept as a reserve");
}

void mg_artvm_gc_totals(u64 *collections, u64 *ns)
{
    /* Read from ART's heap by libart's MeglerGcTotals (tools/android9-art/patch-art.py): no Java runs for it, so a report
       may ask from any thread, ART's or not, and as the process ends. */
    /* Once the app has ended, ART's heap is going away with the process (its exit tears libart's objects down while a
       report still runs): the last totals read stand for the rest. */
    static u64 last_c, last_t;
    u64 c = last_c, t = last_t;
    if (A.gc_totals && !mg_run_over()) {
        MG_GFN(f_v_pp, A.gc_totals)(&c, &t);
        last_c = c, last_t = t;
    }
    if (collections) *collections = c;
    if (ns) *ns = t;
}

/*
 * The host thread of a java.lang.Thread: its nativePeer is ART's art::Thread, whose first member is tls32_, the fifth word
 * of which is the thread's Linux id (art/runtime/thread.h: state_and_flags, suspend_count, debug_suspend_count,
 * thin_lock_thread_id, tid), the one Megler's bionic gave it. NULL for a thread that has not started or has ended.
 */
mg_thread *mg_artvm_host_of_peer(mg_jobj *peer)
{
    mg_jvalue v;
    v.j = 0;
    if (!peer || !mg_artvm_get_field(peer, "nativePeer", &v)) {
        mg_artvm_clear_pending();
        return NULL;
    }
    if (!v.j) return NULL;
    return mg_gthread_host_of_tid((i32)((const u32 *)(mg_addr)v.j)[4]);
}

void mg_artvm_throw_object(mg_jobj *e)
{
    void *env = mg_artvm_env();
    if (env && e) MG_GFN(f_w_err0, FN(env, J_Throw))(env, mg_artvm_ref(e), NULL);
}

mg_jobj *mg_artvm_in(void *jobject) { return P.routed ? mg_artvm_handle(jobject) : (mg_jobj *)jobject; }

void *mg_artvm_out(mg_jobj *o)
{
    void *env;
    if (!P.routed) return mg_jni_local(o);
    if (!o || !(env = mg_artvm_env())) return NULL;
    return new_local(env, mg_artvm_ref(o));
}

bool mg_artvm_is_app_loader(mg_jobj *loader)
{
    void *env = live_env();
    return env && loader && A.app_loader && same(env, mg_artvm_ref(loader), A.app_loader);
}

void mg_artvm_set_app_loader(mg_jobj *loader)
{
    void *env = mg_artvm_env();
    jref old = A.app_loader, c;
    if (!env) return;
    if (!A.m_load_class && (c = find_class(env, "java/lang/ClassLoader")) != NULL) {
        A.m_load_class = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
        del_local(env, c);
    }
    A.app_loader = loader ? new_global(env, mg_artvm_ref(loader)) : NULL;
    if (loader) mg_mmap_art_app_opened();
    if (loader) own_profile_begin();
    if (old) MG_GFN(f_v_er, FN(env, J_DeleteGlobalRef))(env, old);
    /* Class.forName from the framework finds the app's classes too, as in Megler's runtime (patch-art.py, "forname"). */
    if (A.set_app_loader) MG_GFN(f_v_er, A.set_app_loader)(env, A.app_loader);
}

void mg_artvm_share_code(bool on) { if (A.share_code) MG_GFN(void (*)(int), A.share_code)(on ? 1 : 0); }

/* The app's first frame has come: what ART notes of a start, and keeps of it for the next, waits for that (tools/android9-art/patch-art.py, "startover"). */
void mg_artvm_first_frame(void) { if (A.first_frame) MG_GFN(void (*)(void), A.first_frame)(); }

void mg_artvm_may_leave(bool on)
{
    void *const env = live_env();
    if (env && A.may_leave) MG_GFN(void (*)(void *, int), A.may_leave)(env, on ? 1 : 0);
}

bool mg_artvm_leave_wait(mg_jobj *e)
{
    void *const env = live_env();
    return env && e && A.leave_wait && MG_GFN(int (*)(void *, jref), A.leave_wait)(env, mg_artvm_ref(e)) != 0;
}

/* An object of the class, no constructor run (JNI's AllocObject): what Megler's jni layer's mg_jni_new_object makes. */
mg_jobj *mg_artvm_alloc_object(const char *cls)
{
    void *env = mg_artvm_env();
    jref c, o;
    if (!env || !cls) return NULL;
    if (!(c = find_class(env, cls))) return NULL;
    o = MG_GFN(f_r_er, FN(env, J_AllocObject))(env, c);
    del_local(env, c);
    if (!o || exc(env)) { exc_clear(env); return NULL; }
    return handle_local(env, o);
}

mg_jobj *mg_artvm_new_direct_buffer(void *address, i64 capacity)
{
    void *env = mg_artvm_env();
    if (!env) return NULL;
    return handle_local(env, MG_GFN(f_r_epd, FN(env, J_NewDirectByteBuffer))(env, address, (u64)capacity));
}

void *mg_artvm_array_address(mg_jobj *o)
{
    void *env = mg_artvm_env(), *at;
    u8 copy = 0;
    if (!env || !o || o->kind != MG_J_PRIM_ARRAY) return NULL;
    mg_artvm_flush();
    at = MG_GFN(f_p_erp, FN(env, J_GetPrimitiveArrayCritical))(env, mg_artvm_ref(o), &copy);
    if (!at) return NULL;
    /* (JNI_ABORT: a copy, had ART made one, dropped; the elements themselves stay where they are, CMS moving nothing.) */
    MG_GFN(f_v_erpw, FN(env, J_ReleasePrimitiveArrayCritical))(env, mg_artvm_ref(o), at, copy ? 2 : 0);
    return copy ? NULL : at;
}

void *mg_artvm_direct_buffer(mg_jobj *o, i64 *capacity)
{
    void *env = mg_artvm_env();
    void *at;
    if (capacity) *capacity = -1;
    if (!env || !o) return NULL;
    at = MG_GFN(f_p_er, FN(env, J_GetDirectBufferAddress))(env, mg_artvm_ref(o));
    if (capacity) *capacity = (i64)MG_GFN(f_d_er, FN(env, J_GetDirectBufferCapacity))(env, mg_artvm_ref(o));
    return at;
}

mg_jobj *mg_artvm_new_array(const char *array_class, i32 len)
{
    void *env = mg_artvm_env();
    jref a = NULL;
    if (!env || !array_class || array_class[0] != '[' || len < 0) return NULL;
    if (prim_index(array_class[1]) >= 0 && !array_class[2]) {
        a = MG_GFN(f_r_ew, FN(env, J_NewPrimArray0 + prim_index(array_class[1])))(env, (u32)len);
    } else {
        char *el = array_class[1] == 'L' ? mg_strdup(array_class + 2) : mg_strdup(array_class + 1);
        jref c;
        if (array_class[1] == 'L' && *el) el[strlen(el) - 1] = 0;
        c = find_class(env, el);
        free(el);
        if (!c) return NULL;
        a = MG_GFN(f_r_ewrr, FN(env, J_NewObjectArray))(env, (u32)len, c, NULL);
        del_local(env, c);
    }
    if (exc(env)) return NULL;
    return handle_new(env, a, ref_kind(array_class));
}

/* ---------------------------------------------------------------- fields, found by name */

/* A field's type by name, looked for in the class and its superclasses: its descriptor (malloc'd) and whether it is static. */
static char *field_type(void *env, jref cls, const char *name, bool *is_static)
{
    jref c = new_local(env, cls), n = MG_GFN(f_r_es, FN(env, J_NewStringUTF))(env, name);
    char *d = NULL;
    while (c && !d) {
        u64 arg = (u64)(mg_addr)n;
        jref f = (jref)(mg_addr)call_a(env, c, A.m_get_declared_field, 'L', &arg, false);
        if (exc(env)) { exc_clear(env); f = NULL; }
        if (f) {
            jref t = (jref)(mg_addr)call_a(env, f, A.m_field_get_type, 'L', NULL, false);
            u64 cls_arg = (u64)(mg_addr)f;
            d = descriptor_of(env, t);
            del_local(env, t);
            (void)cls_arg;
            if (is_static) *is_static = ((u32)call_a(env, f, A.m_is_static_field, 'I', NULL, false) & 0x8) != 0;   /* Modifier.STATIC */
            del_local(env, f);
        } else {
            jref s = MG_GFN(f_r_er, FN(env, J_GetSuperclass))(env, c);
            del_local(env, c);
            c = s;
        }
    }
    del_local(env, c);
    del_local(env, n);
    return d;
}

/*
 * Fields by name, as the dvm's API takes them, found once for each class and name (reflection, up the superclasses, to
 * know the field's type and whether it is static) and kept: JNI's field ID, its type, and for a static one its class.
 * Megler's natives read some at every frame (a SurfaceView's size).
 */
typedef struct field_cache {
    const void *cls;               /* the object's mg_jclass (its class by name), or the static's */
    char *name;
    jref id, static_cls;           /* JNI's field ID; a static one's class (a global reference) */
    char kind;                     /* its descriptor's first character */
    bool is_static;
    struct field_cache *next;
} field_cache;

#define FIELD_BUCKETS 1024
static field_cache *g_fields[FIELD_BUCKETS];

static u32 field_hash(const void *cls, const char *name)
{
    u32 h = (u32)(mg_addr)cls * 2654435761u;
    while (*name) h = h * 31 + (u8)*name++;
    return h % FIELD_BUCKETS;
}

static const field_cache *field_of(void *env, jref obj, const void *key, const char *cls_name, const char *name)
{
    u32 h = field_hash(key, name);
    field_cache *f;
    jref c, id;
    char *d;
    bool st = false;
    mg_lock_acquire(&A.lock);
    for (f = g_fields[h]; f; f = f->next)
        if (f->cls == key && !strcmp(f->name, name)) break;
    mg_lock_release(&A.lock);
    if (f) return f;
    c = obj ? MG_GFN(f_r_er, FN(env, J_GetObjectClass))(env, obj) : find_class(env, cls_name);
    if (!c) return NULL;
    d = field_type(env, c, name, &st);
    if (!d || st != (obj == NULL)) { free(d); del_local(env, c); return NULL; }
    id = MG_GFN(f_r_errs, FN(env, obj ? J_GetFieldID : J_GetStaticFieldID))(env, c, name, d);
    if (!id) { exc_clear(env); free(d); del_local(env, c); return NULL; }
    f = (field_cache *)calloc(1, sizeof(*f));
    f->cls = key;
    f->name = mg_strdup(name);
    f->id = id;
    f->kind = d[0];
    f->is_static = st;
    if (st) f->static_cls = new_global(env, c);
    free(d);
    del_local(env, c);
    mg_lock_acquire(&A.lock);
    f->next = g_fields[h];
    g_fields[h] = f;
    mg_lock_release(&A.lock);
    return f;
}

static bool field_access(mg_jobj *o, const char *cls_name, const char *name, mg_jvalue *out, const mg_jvalue *in)
{
    void *env = mg_artvm_env();
    jref obj = o ? mg_artvm_ref(o) : NULL, target;
    const field_cache *f;
    int t;
    if (!env || (o && !obj)) return false;
    f = field_of(env, obj, o ? (const void *)o->cls : (const void *)mg_jni_class(cls_name, NULL), cls_name, name);
    if (!f) return false;
    target = obj ? obj : f->static_cls;
    t = type_index(f->kind);
    if (out) {
        u64 w = f->kind == 'J' || f->kind == 'D'
            ? MG_GFN(f_d_err0, FN(env, (obj ? J_GetField0 : J_GetStaticField0) + t))(env, target, f->id)
            : MG_GFN(f_w_err0, FN(env, (obj ? J_GetField0 : J_GetStaticField0) + t))(env, target, f->id);
        *out = from_word(env, f->kind, w, true);
    } else {
        u64 w = to_jvalue(f->kind, *in);
        mg_artvm_flush();
        if (f->kind == 'J' || f->kind == 'D') MG_GFN(f_v_errd, FN(env, (obj ? J_SetField0 : J_SetStaticField0) + t))(env, target, f->id, w);
        else MG_GFN(f_v_errw, FN(env, (obj ? J_SetField0 : J_SetStaticField0) + t))(env, target, f->id, (u32)w);
    }
    return !exc(env);
}

bool mg_artvm_get_static(const char *cls, const char *name, mg_jvalue *out) { return field_access(NULL, cls, name, out, NULL); }
bool mg_artvm_set_static(const char *cls, const char *name, mg_jvalue v) { return field_access(NULL, cls, name, NULL, &v); }
bool mg_artvm_get_field(mg_jobj *o, const char *name, mg_jvalue *out) { return o && field_access(o, NULL, name, out, NULL); }
bool mg_artvm_set_field(mg_jobj *o, const char *name, mg_jvalue v) { return o && field_access(o, NULL, name, NULL, &v); }

/* ---------------------------------------------------------------- exceptions */

bool mg_artvm_throw_fmt(const char *cls, const char *fmt, va_list ap)
{
    char msg[1024];
    vsnprintf(msg, sizeof(msg), fmt ? fmt : "", ap);
    return mg_artvm_throw_msg(cls, msg);
}

bool mg_artvm_throw_msg(const char *cls, const char *msg)
{
    void *env = mg_artvm_env();
    jref c;
    if (!env) return false;
    if (!(c = find_class(env, cls)) && !(c = find_class(env, "java/lang/RuntimeException"))) return false;
    MG_GFN(f_w_errs, FN(env, J_ThrowNew))(env, c, msg ? msg : "");
    del_local(env, c);
    return true;
}

mg_jobj *mg_artvm_pending(void)
{
    void *env = mg_artvm_env();
    jref e;
    mg_jobj *o;
    if (!env || !exc(env)) return NULL;
    e = MG_GFN(f_r_er, FN(env, J_ExceptionOccurred))(env, NULL);
    /* (Looking at it calls Java: let the exception go meanwhile, and throw it again.) */
    exc_clear(env);
    o = mg_artvm_handle(e);
    MG_GFN(f_w_err0, FN(env, J_Throw))(env, e, NULL);
    del_local(env, e);
    return o;
}

void mg_artvm_clear_pending(void)
{
    void *env = mg_artvm_env();
    if (env) exc_clear(env);
}

const char *mg_artvm_describe_pending(char *buf, size_t n)
{
    void *env = mg_artvm_env();
    jref e, s;
    jref m;
    if (!n) return buf;
    buf[0] = 0;
    if (!env || !exc(env)) return buf;
    e = MG_GFN(f_r_er, FN(env, J_ExceptionOccurred))(env, NULL);
    exc_clear(env);
    /* "A: text | caused by B: text | caused by C: text", as the dvm describes one (the driver shortens it for a dialog). */
    {
        jref c_throwable = find_class(env, "java/lang/Throwable"), t = new_local(env, e), next;
        jref m_cause = c_throwable ? MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_throwable, "getCause", "()Ljava/lang/Throwable;") : NULL;
        int depth;
        m = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, A.c_object, "toString", "()Ljava/lang/String;");
        for (depth = 0; t && depth < 16; depth++) {
            size_t at = strlen(buf);
            s = m ? (jref)(mg_addr)call_a(env, t, m, 'L', NULL, false) : NULL;
            if (at && at + 13 < n) mg_strlcpy(buf + at, " | caused by ", n - at);
            at = strlen(buf);
            if (s && !exc(env)) {
                char *text = string_chars(env, s);
                mg_strlcpy(buf + at, text, n - at);
                free(text);
            } else {
                exc_clear(env);
                mg_strlcpy(buf + at, "(an exception that could not be described)", n - at);
            }
            del_local(env, s);
            next = m_cause ? (jref)(mg_addr)call_a(env, t, m_cause, 'L', NULL, false) : NULL;
            if (exc(env)) { exc_clear(env); next = NULL; }
            if (next && same(env, next, t)) { del_local(env, next); next = NULL; }
            del_local(env, t);
            t = next;
        }
        del_local(env, t);
        del_local(env, c_throwable);
    }
    MG_GFN(f_w_err0, FN(env, J_Throw))(env, e, NULL);
    del_local(env, e);
    return buf;
}

/*
 * Its frames and its causes', as Megler's own runtime says them (mg_dvm_pending_stacks), from Java: megler.Thrown. What is pending stays so. (The exception
 * alone was said here, with no frame: an app that ended in its Application's start, before the main loop, whose Looper says a trace, left a log that did not
 * tell where -- in every report since apps' Java runs on ART, 0.1.0.953.) Where Java cannot say them, the exception and its causes as before.
 */
size_t mg_artvm_pending_stacks(char *buf, size_t n)
{
    void *env = mg_artvm_env();
    jref e, c, m, s = NULL;
    if (!n) return 0;
    buf[0] = 0;
    if (!env || !exc(env)) return 0;
    e = MG_GFN(f_r_er, FN(env, J_ExceptionOccurred))(env, NULL);
    exc_clear(env);
    c = find_class(env, "megler/Thrown");
    m = c ? MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, c, "stacks", "(Ljava/lang/Throwable;)Ljava/lang/String;") : NULL;
    if (m && !exc(env)) {
        const u64 arg = (u64)(mg_addr)e;
        s = (jref)(mg_addr)call_a(env, c, m, 'L', &arg, true);
        if (s && !exc(env)) {
            char *text = string_chars(env, s);
            mg_strlcpy(buf, text, n);
            free(text);
        }
    }
    exc_clear(env);
    del_local(env, s);
    del_local(env, c);
    MG_GFN(f_w_err0, FN(env, J_Throw))(env, e, NULL);
    del_local(env, e);
    if (!buf[0]) mg_artvm_describe_pending(buf, n);
    return strlen(buf);
}

/* ---------------------------------------------------------------- ART calling C: the trampolines */

/*
 * ART calls a native as an armeabi-v7a function (softfp): JNIEnv and this (or the class) and the parameters as words in
 * r0-r3 and then on the stack, a long or a double in an even pair of registers or 8-byte aligned on the stack, none split.
 * Each slot's trampoline takes 32 words -- the four registers and 28 of the caller's stack, which it reads whether the
 * native has them or not (they are the caller's frame) -- and gives them with its slot to bridge. A long, double or 32-bit
 * result goes back in r0:r1, which is how a u64 is returned.
 */
#define W32 u32 w0, u32 w1, u32 w2, u32 w3, u32 w4, u32 w5, u32 w6, u32 w7, u32 w8, u32 w9, u32 w10, u32 w11, u32 w12, u32 w13, \
            u32 w14, u32 w15, u32 w16, u32 w17, u32 w18, u32 w19, u32 w20, u32 w21, u32 w22, u32 w23, u32 w24, u32 w25, u32 w26,  \
            u32 w27, u32 w28, u32 w29, u32 w30, u32 w31
#define A32 w0, w1, w2, w3, w4, w5, w6, w7, w8, w9, w10, w11, w12, w13, w14, w15, w16, w17, w18, w19, w20, w21, w22, w23, w24,    \
            w25, w26, w27, w28, w29, w30, w31

static u64 bridge(int slot, const u32 *w);

static u64 bridge_words(int slot, W32)
{
    const u32 w[32] = { A32 };
    return bridge(slot, w);
}

/* The slot's index from the base-4 number its trampoline carries: a 1, then six base-4 digits, as a decimal number. */
#define SLOT(n) ((n) % 10 + (n) / 10 % 10 * 4 + (n) / 100 % 10 * 16 + (n) / 1000 % 10 * 64 + (n) / 10000 % 10 * 256 + (n) / 100000 % 10 * 1024)
#define T1(n) static u64 tramp_##n(W32) { return bridge_words(SLOT(n), A32); }
#define T4(n) T1(n##0) T1(n##1) T1(n##2) T1(n##3)
#define T16(n) T4(n##0) T4(n##1) T4(n##2) T4(n##3)
#define T64(n) T16(n##0) T16(n##1) T16(n##2) T16(n##3)
#define T256(n) T64(n##0) T64(n##1) T64(n##2) T64(n##3)
#define T1024(n) T256(n##0) T256(n##1) T256(n##2) T256(n##3)
/* Slot numbers in base 4 with a leading 1 (1xxxxx): turned back into an index below. */
T1024(10) T1024(11)
#define R1(n) (void *)tramp_##n,
#define R4(n) R1(n##0) R1(n##1) R1(n##2) R1(n##3)
#define R16(n) R4(n##0) R4(n##1) R4(n##2) R4(n##3)
#define R64(n) R16(n##0) R16(n##1) R16(n##2) R16(n##3)
#define R256(n) R64(n##0) R64(n##1) R64(n##2) R64(n##3)
#define R1024(n) R256(n##0) R256(n##1) R256(n##2) R256(n##3)
static void *const k_tramps[MG_ART_SLOTS] = { R1024(10) R1024(11) };

static u64 bridge(int slot, const u32 *w)
{
    const art_native *nat = &A.natives[slot];
    art_thread *const t = &t_art;
    void *env = (void *)(mg_addr)w[0];
    void *saved_env = t->env;
    art_obj **saved_dirty = t->dirty;
    const int saved_ndirty = t->ndirty, saved_cap = t->dirty_cap, calls_from = t->ncalls;
    const bool own = call_handles();
    mg_jvalue args[64];
    mg_jcall c;
    int ncrn = 2, nsaa = 0, i;
    u64 result = 0;
    u32 fails_before;
    bool arg_failed;
    t->env = env;
    t->dirty = NULL;
    t->ndirty = t->dirty_cap = 0;
    t->depth++;
    fails_before = t->copy_fails;
    memset(&c, 0, sizeof(c));
    c.cls = nat->jc;
    c.name = nat->name;
    c.sig = nat->sig;
    c.self = nat->is_static ? NULL : mg_artvm_handle((jref)(mg_addr)w[1]);
    for (i = 1; nat->shorty[i] && i - 1 < (int)MG_COUNT(args); i++) {
        const char type = nat->shorty[i];
        u64 v;
        if (type == 'J' || type == 'D') {
            if (ncrn & 1) ncrn++;
            if (ncrn + 2 <= 4) { v = (u64)w[ncrn] | ((u64)w[ncrn + 1] << 32); ncrn += 2; }
            else { ncrn = 4; if (nsaa & 1) nsaa++; v = (u64)w[4 + nsaa] | ((u64)w[5 + nsaa] << 32); nsaa += 2; }
        } else if (ncrn < 4) {
            v = w[ncrn++];
        } else {
            v = w[4 + nsaa++];
        }
        if (nat->kinds[i] && own) {
            args[i - 1].j = 0;
            args[i - 1].l = call_handle(env, (jref)(mg_addr)v, nat->kinds[i]);
        } else {
            args[i - 1] = from_word(env, type, v, false);
        }
    }
    c.args = args;
    /* (An argument that could not be had -- an array whose copy found no memory, array_copy_failed: the native does not run
       on the empty copy, and the caller gets OutOfMemoryError, below.) */
    arg_failed = t->copy_fails != fails_before;
    if (!arg_failed) nat->fn(&c);
    if (!arg_failed && !exc(env)) {
        char r = nat->shorty[0];
        /* (A call's own handle holds a reference of this very call's: given back as it is.) */
        if (r == 'L') result = (u64)(mg_addr)(c.ret.l && ((art_obj *)c.ret.l)->of_call ? ((art_obj *)c.ret.l)->ref : new_local(env, mg_artvm_ref(c.ret.l)));
        else if (r != 'V') result = to_jvalue(r, c.ret);
        /* (Sign- or zero-extended, as a 32-bit result's word is read.) */
        if (r == 'Z' || r == 'B' || r == 'C' || r == 'S' || r == 'I' || r == 'F' || r == 'L') result &= 0xFFFFFFFFull;
    }
    flush_and_forget(env);
    free(t->dirty);
    calls_end(env, calls_from);
    if (--t->depth == 0) unpin_all(env);
    /* An array's copy that found no memory, an argument's or one the native asked for itself: the caller gets
       OutOfMemoryError as the native returns -- after the write-backs and the pins, JNI calls that may not run with an
       exception pending. */
    if (t->copy_fails != fails_before && !exc(env)) mg_artvm_throw_msg("java/lang/OutOfMemoryError", t_copy_failed);
    t->env = saved_env;
    t->dirty = saved_dirty;
    t->ndirty = saved_ndirty;
    t->dirty_cap = saved_cap;
    return result;
}

/* ---------------------------------------------------------------- registering natives */

typedef struct { const char *name, *sig; void *fn; } jni_native_method;
static int bind_class(void *env, const char *cls_name, bool *full);

/* (Of the tables and the natives bound: ART asks for one, find_native, with its mutator lock held, so that whoever holds this
   lock calls nothing of ART's.) */
static mg_lock g_natives_lock = MG_LOCK_NAMED("ART's natives' lock");
static bool g_find_hook, g_bind_all;         /* libart asks for natives (MeglerFindNative); the flag art-bind-all */

/*
 * A class whose natives are bound as each is first called, ART asking for it (find_native): the framework's. Bound ahead, as
 * the runtime started, they had android.opengl's eight classes loaded and 1300 methods looked through by reflection at every
 * app's start, a quarter of the time ART took to start, for the few an app calls. Libcore's classes have natives of their own by then,
 * which the tables' are to take the place of: theirs are registered at the start.
 */
static bool bound_when_called(const char *cls)
{
    if (!g_find_hook || g_bind_all) return false;
    return !strncmp(cls, "megler/", 7) || (!strncmp(cls, "android/", 8) && strncmp(cls, "android/system/", 15) && strncmp(cls, "android/icu/", 12));
}

void mg_artvm_register(const mg_jhle *table)
{
    if (!table) return;
    mg_lock_acquire(&g_natives_lock);
    A.tables = (const mg_jhle **)realloc((void *)A.tables, sizeof(*A.tables) * (size_t)(A.ntables + 1));
    A.tables[A.ntables++] = table;
    mg_lock_release(&g_natives_lock);
    /* After the start: the classes this table names (each once). */
    if (A.on) {
        void *env = mg_artvm_env();
        const mg_jhle *e, *f;
        bool full = false;
        for (e = table; env && e->cls && !full; e++) {
            if (bound_when_called(e->cls)) continue;
            for (f = table; f < e; f++) if (!strcmp(f->cls, e->cls)) break;
            if (f == e) bind_class(env, e->cls, &full);
        }
    }
}



/* A class's own native methods, as reflection has them (which, unlike JNI's method lookups, does not initialise it). */
typedef struct { char *name, *sig; bool is_static; } class_native;

static int class_natives(void *env, jref cls, class_native **out)
{
    jref ms = (jref)(mg_addr)call_a(env, cls, A.m_get_declared_methods, 'L', NULL, false);
    u32 n, i;
    int found = 0;
    *out = NULL;
    if (!ms || exc(env)) { exc_clear(env); return 0; }
    n = MG_GFN(f_w_err0, FN(env, J_GetArrayLength))(env, ms, NULL);
    for (i = 0; i < n; i++) {
        jref m = MG_GFN(f_r_erw, FN(env, J_GetObjectArrayElement))(env, ms, i), s, ps, rt;
        u32 mods = (u32)call_a(env, m, A.m_method_modifiers, 'I', NULL, false), np, k;
        char *sig, *d;
        size_t len;
        if (!(mods & 0x100)) { del_local(env, m); continue; }              /* Modifier.NATIVE */
        *out = (class_native *)realloc(*out, sizeof(**out) * (size_t)(found + 1));
        s = (jref)(mg_addr)call_a(env, m, A.m_method_name, 'L', NULL, false);
        (*out)[found].name = string_chars(env, s);
        (*out)[found].is_static = (mods & 0x8) != 0;                      /* Modifier.STATIC */
        del_local(env, s);
        ps = (jref)(mg_addr)call_a(env, m, A.m_method_params, 'L', NULL, false);
        np = MG_GFN(f_w_err0, FN(env, J_GetArrayLength))(env, ps, NULL);
        sig = mg_strdup("(");
        for (k = 0; k < np; k++) {
            jref p = MG_GFN(f_r_erw, FN(env, J_GetObjectArrayElement))(env, ps, k);
            d = descriptor_of(env, p);
            len = strlen(sig);
            sig = (char *)realloc(sig, len + strlen(d) + 1);
            strcpy(sig + len, d);
            free(d);
            del_local(env, p);
        }
        rt = (jref)(mg_addr)call_a(env, m, A.m_method_return, 'L', NULL, false);
        d = descriptor_of(env, rt);
        del_local(env, rt);
        len = strlen(sig);
        sig = (char *)realloc(sig, len + strlen(d) + 2);
        sig[len] = ')';
        strcpy(sig + len + 1, d);
        free(d);
        (*out)[found++].sig = sig;
        del_local(env, ps);
        del_local(env, m);
    }
    del_local(env, ms);
    return found;
}

/* The tables' entries by class, those of one class as they are preferred: the last table's first, a table's own in its order. */
static struct table_entry { const mg_jhle *e; int order; } *g_entries;
static int g_nentries, g_entries_of;         /* how many, of how many tables */

static int entry_order(const void *a, const void *b)
{
    const struct table_entry *x = (const struct table_entry *)a, *y = (const struct table_entry *)b;
    const int c = strcmp(x->e->cls, y->e->cls);
    return c ? c : x->order < y->order ? -1 : x->order > y->order;
}

/* With g_natives_lock held. */
static void entries_sorted(void)
{
    const mg_jhle *e;
    int t, n = 0;
    if (g_entries_of == A.ntables) return;
    for (t = 0; t < A.ntables; t++) for (e = A.tables[t]; e->cls; e++) n++;
    free(g_entries);
    g_entries = (struct table_entry *)mg_alloc(sizeof(*g_entries) * (size_t)(n ? n : 1));
    g_nentries = 0;
    for (t = A.ntables - 1; t >= 0; t--)
        for (e = A.tables[t]; e->cls; e++) {
            g_entries[g_nentries].order = g_nentries;
            g_entries[g_nentries++].e = e;
        }
    qsort(g_entries, (size_t)g_nentries, sizeof(*g_entries), entry_order);
    g_entries_of = A.ntables;
}

/*
 * The entry that answers a native of the class: the last table's that names it, with its signature or none; else the last
 * that names no method (every native of the class: an absent feature's stand-in).
 */
static const mg_jhle *entry_for(const char *cls, const char *name, const char *sig)
{
    int lo = 0, hi, pass, i;
    entries_sorted();
    hi = g_nentries;
    while (lo < hi) {
        const int mid = lo + (hi - lo) / 2;
        if (strcmp(g_entries[mid].e->cls, cls) < 0) lo = mid + 1;
        else hi = mid;
    }
    for (pass = 0; pass < 2; pass++)
        for (i = lo; i < g_nentries && !strcmp(g_entries[i].e->cls, cls); i++) {
            const mg_jhle *e = g_entries[i].e;
            if (pass == 0 ? (e->name && !strcmp(e->name, name) && (!e->sig || !strcmp(e->sig, sig))) : !e->name) return e;
        }
    return NULL;
}

/* The slot a native is bound in, -1 for none; with g_natives_lock held, as slot_new below. */
static int slot_of(const char *cls, const char *name, const char *sig)
{
    int i;
    for (i = 0; i < A.nnatives; i++)
        if (!strcmp(A.natives[i].name, name) && !strcmp(A.natives[i].cls, cls) && !strcmp(A.natives[i].sig, sig)) return i;
    return -1;
}

/* A slot for a native a table's entry answers; -1 where there is none left, or its signature cannot be read. */
static int slot_new(const mg_jhle *e, const char *cls, const char *name, const char *sig, bool is_static)
{
    art_native *nat = &A.natives[A.nnatives];
    if (A.nnatives >= MG_ART_SLOTS || !shorty_of(sig, nat->shorty, sizeof(nat->shorty))) return -1;
    kinds_of(sig, nat->kinds, sizeof(nat->kinds));
    nat->fn = e->fn;
    nat->cls = mg_strdup(cls);
    nat->name = mg_strdup(name);
    nat->sig = mg_strdup(sig);
    nat->is_static = is_static;
    nat->jc = mg_jni_class(cls, NULL);
    return A.nnatives++;
}

/* Every native of the class that a table answers and that is not registered yet, registered in one call. */
static int bind_class(void *env, const char *cls_name, bool *full)
{
    jref cls = find_class(env, cls_name);
    class_native *cn;
    jni_native_method *ms;
    int n, k, count = 0;
    if (!cls) return 0;
    n = class_natives(env, cls, &cn);
    ms = (jni_native_method *)calloc((size_t)(n ? n : 1), sizeof(*ms));
    mg_lock_acquire(&g_natives_lock);
    for (k = 0; k < n; k++) {
        const mg_jhle *e = entry_for(cls_name, cn[k].name, cn[k].sig);
        int slot;
        if (!e || slot_of(cls_name, cn[k].name, cn[k].sig) >= 0) continue;
        if (A.nnatives >= MG_ART_SLOTS) { *full = true; break; }
        slot = slot_new(e, cls_name, cn[k].name, cn[k].sig, cn[k].is_static);
        if (slot < 0) continue;
        ms[count].name = cn[k].name;
        ms[count].sig = cn[k].sig;
        ms[count++].fn = entry(k_tramps[slot]);
    }
    mg_lock_release(&g_natives_lock);
    /* (Where ART refuses them the slots stay, unused: another thread's native may have been bound since.) */
    if (count && (MG_GFN(f_w_erpw, FN(env, J_RegisterNatives))(env, cls, ms, (u32)count) != 0 || exc(env))) {
        exc_clear(env);
        mg_warn("art: %s's natives were not registered", cls_name);
        count = 0;
    }
    for (k = 0; k < n; k++) { free(cn[k].name); free(cn[k].sig); }
    free(cn);
    free(ms);
    del_local(env, cls);
    return count;
}

#if defined(__QNXNTO__)
/*
 * ART says that the calling thread begins to wait for a monitor that thread `tid` holds, or for a FutureTask it runs (1), and that this wait is over (0) (MeglerLend,
 * tools/android9-art/patch-art.py: in Monitor::Lock and Monitor::Wait, the monitor's own lock held): that thread has the waiter's priority meanwhile
 * (mg_thread_waits_for, mg_host.h). And asks whether the calling thread has one to lend (2); and says that it stops all others (3: a collector's pause), which of them it
 * waits for (5, each that runs yet: that one is hurried, mg_thread_hurry), and that they go on (4). The flag no-lending: nothing of it; no-pool-lending: not to a pool.
 *
 * A task still in its executor's queue has nobody to lend to yet: ART says so with -1, and lends to every thread of that executor (6, each) till the wait is over; where it does not find
 * them it wakes the waiter after 4 ms, and asks again as it parks anew. The flag trace-task-waits: each such wait of 20 ms and more in the log, how long of it before a thread was known
 * to run the task, and who that was, or how many had the waiter's priority.
 */
static __thread struct { u64 since, began; u64 queued; int tid, pool; char who[40]; } t_task;
static int g_task_trace = -1;

static void task_wait(int tid, bool begins)
{
    const u64 now = mg_time_monotonic_ns();
    if (begins) {
        /* (Not the same wait still, woken to look for its runner?) */
        if (!t_task.since || now - t_task.since > 3000000ull) {
            t_task.began = now;
            t_task.queued = 0;
        }
        t_task.since = now;
        t_task.tid = tid;
        t_task.pool = 0;
        if (tid > 0 && !mg_thread_name_if_live(mg_gthread_host_of_tid(tid), t_task.who, sizeof(t_task.who))) t_task.who[0] = 0;
        return;
    }
    if (t_task.tid < 0 && !t_task.pool) {
        t_task.queued += now - t_task.since;
    } else if (t_task.tid < 0) {
        if (now - t_task.began >= 20000000ull)
            mg_info("art: %s waited %u ms for a task in the queue of %d threads, which had its priority", mg_thread_name(mg_thread_current()), (unsigned)((now - t_task.began) / 1000000u), t_task.pool);
        t_task.began = now;
        t_task.queued = 0;
    } else if (now - t_task.began >= 20000000ull) {
        mg_info("art: %s waited %u ms for a task of another thread's, %u of them till %s took it up", mg_thread_name(mg_thread_current()), (unsigned)((now - t_task.began) / 1000000u), (unsigned)(t_task.queued / 1000000u),
                t_task.who[0] ? t_task.who : "a thread");
        t_task.began = now;
        t_task.queued = 0;
    }
    t_task.since = now;
}
static struct { u64 began; int n; struct { int tid; char doing[120]; } of[6]; } g_stop;        /* (one at a time: ART's own locks see to that) */

/* A stop that took long says so, with what the threads it waited for did as they were asked: the app's sound breaks off in one. */
static void stop_over(void)
{
    const u64 took = mg_time_monotonic_ns() - g_stop.began;
    char line[1000];
    size_t at = 0;
    int i;
    if (!g_stop.began || took < 120000000ull) return;
    line[0] = 0;
    for (i = 0; i < g_stop.n && i < (int)MG_COUNT(g_stop.of) && at < sizeof(line) - 200; i++)
        at += mg_put(line + at, sizeof(line) - at, "%s%d %s", i ? "; " : "", g_stop.of[i].tid, g_stop.of[i].doing);
    mg_info("art: all threads were stopped for %u ms, %d of them ran as it began: %s", (unsigned)(took / 1000000u), g_stop.n, line);
}
static int monitor_waits(int tid, int what)
{
    if (what == 2) return mg_thread_can_lend();
    if (what == 5) {
        mg_thread *const host = mg_gthread_host_of_tid(tid);
        if (g_stop.n < (int)MG_COUNT(g_stop.of)) {
            g_stop.of[g_stop.n].tid = tid;
            if (!host || !mg_thread_doing(mg_thread_number(host), g_stop.of[g_stop.n].doing, sizeof(g_stop.of[0].doing))) g_stop.of[g_stop.n].doing[0] = 0;
        }
        g_stop.n++;
        mg_thread_hurry(host);
        return 0;
    }
    if (what == 3) {
        mg_thread_stops_others(true);
        g_stop.n = 0;
        g_stop.began = mg_time_monotonic_ns();
        return 0;
    }
    if (what == 4) {
        mg_thread_stops_others(false);
        stop_over();
        return 0;
    }
    if (g_task_trace < 0) g_task_trace = mg_flag("trace-task-waits") ? 1 : 0;
    if (what == 6) {
        static int none = -1;
        if (none < 0) none = mg_flag("no-pool-lending") ? 1 : 0;
        if (none) return 0;
        mg_thread_waits_for_too(mg_gthread_host_of_tid(tid));
        t_task.pool++;
        return 0;
    }
    if (g_task_trace) task_wait(tid, what != 0);
    if (tid < 0 && what) return 0;
    if (what) mg_thread_waits_for(mg_gthread_host_of_tid(tid));
    else mg_thread_waits_over();
    return 0;
}
#endif

/*
 * ART asks (MeglerFindNative, tools/android9-art/patch-art.py) for a native method as it is first called: one of the
 * framework's classes (bound_when_called), before any library is looked in, or one no library has, of a class that bind_class
 * could not find by name, being in a loader of its own (the WebView provider's). Its trampoline, from the tables; NULL for
 * none. On ART's thread, its mutator lock held: Megler's own bookkeeping only, no JNI.
 */
static void *find_native(const char *cls, const char *name, const char *sig, int is_static)
{
    const mg_jhle *e;
    void *fn = NULL;
    bool full = false;
    int slot;
    if (!cls || !name || !sig) return NULL;
    mg_lock_acquire(&g_natives_lock);
    slot = slot_of(cls, name, sig);
    if (slot < 0 && (e = entry_for(cls, name, sig)) != NULL) {
        slot = slot_new(e, cls, name, sig, is_static != 0);
        full = slot < 0 && A.nnatives >= MG_ART_SLOTS;
    }
    if (slot >= 0) fn = entry(k_tramps[slot]);
    mg_lock_release(&g_natives_lock);
    if (full) mg_warn("art: more natives than the %d trampolines: %s.%s%s is not bound", MG_ART_SLOTS, cls, name, sig);
    if (fn && !bound_when_called(cls)) mg_info("art: %s.%s%s bound when ART asked for it (a class of a loader of its own)", cls, name, sig);
    return fn;
}

int mg_artvm_bind(void)
{
    void *env = mg_artvm_env();
    char **seen = NULL;
    int nseen = 0, t, bound = 0, i;
    bool full = false;
    if (!env || !A.on) return 0;
    /* Each class the tables name, once. */
    for (t = 0; t < A.ntables && !full; t++) {
        const mg_jhle *e;
        for (e = A.tables[t]; e->cls && !full; e++) {
            for (i = 0; i < nseen; i++) if (!strcmp(seen[i], e->cls)) break;
            if (i < nseen) continue;
            if (bound_when_called(e->cls)) continue;
            seen = (char **)realloc(seen, sizeof(*seen) * (size_t)(nseen + 1));
            seen[nseen++] = (char *)e->cls;
            bound += bind_class(env, e->cls, &full);
        }
    }
    free(seen);
    if (full) mg_warn("art: more natives than the %d trampolines: some are not registered", MG_ART_SLOTS);
    return bound;
}

/* ---------------------------------------------------------------- start */

static jref global_class(void *env, const char *name)
{
    jref c = find_class(env, name), g = new_global(env, c);
    del_local(env, c);
    return g;
}

bool mg_artvm_start(void *vm, void *env)
{
    jref c_field, c_method, c_modifier;
    if (A.on) return true;
    A.vm = vm;
    t_env = env;
    mg_jni_init();
    /*
     * The core's own JNI tables and their functions' stubs leave maps, where they are listed as libart.so's for the apps that look for them
     * there (jni/mg_jni.c): an app on ART has ART's, in libart.so's own lines. The core's lie below it, and code that takes the first line
     * of a library's name for where the library begins found them.
     */
    mg_fs_maps_drop_system("libart.so");
    A.c_system = global_class(env, "java/lang/System");
    A.c_class = global_class(env, "java/lang/Class");
    A.c_object = global_class(env, "java/lang/Object");
    c_field = find_class(env, "java/lang/reflect/Field");
    c_method = find_class(env, "java/lang/reflect/Method");
    c_modifier = find_class(env, "java/lang/reflect/Modifier");
    if (!A.c_system || !A.c_class || !A.c_object || !c_field || !c_method || !c_modifier) {
        mg_err("art: libcore's classes for the handles were not found");
        return false;
    }
    A.m_identity = MG_GFN(f_r_errs, FN(env, J_GetStaticMethodID))(env, A.c_system, "identityHashCode", "(Ljava/lang/Object;)I");
    A.m_get_name = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, A.c_class, "getName", "()Ljava/lang/String;");
    A.m_get_declared_field = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, A.c_class, "getDeclaredField", "(Ljava/lang/String;)Ljava/lang/reflect/Field;");
    A.m_get_declared_methods = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, A.c_class, "getDeclaredMethods", "()[Ljava/lang/reflect/Method;");
    A.m_field_get_type = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_field, "getType", "()Ljava/lang/Class;");
    A.m_method_name = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_method, "getName", "()Ljava/lang/String;");
    A.m_method_modifiers = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_method, "getModifiers", "()I");
    A.m_method_params = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_method, "getParameterTypes", "()[Ljava/lang/Class;");
    A.m_method_return = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_method, "getReturnType", "()Ljava/lang/Class;");
    /* (Field.getModifiers: whether a field is static.) */
    A.m_is_static_field = MG_GFN(f_r_errs, FN(env, J_GetMethodID))(env, c_field, "getModifiers", "()I");
    del_local(env, c_field);
    del_local(env, c_method);
    del_local(env, c_modifier);
    if (exc(env)) {
        exc_clear(env);
        mg_err("art: libcore's methods for the handles were not found");
        return false;
    }
    A.on = true;
    return true;
}

/* ---------------------------------------------------------------- the driver's start */

bool mg_artvm_routed(void) { return P.routed; }

/*
 * Megler runs apps on ART where its Android root has ART: on Windows (the phones and the RT package) when the root has
 * lib-art/libart.so (tools/dvm-android-root.sh puts it there where tools/android9-art.sh built it), on BlackBerry 10, and on iOS
 * when the root has the boot image too (tools/ios-android-root.sh without --no-art, tools/ios-art-image.sh). The
 * flag dvm puts an app on Megler's own VM, to tell the two apart when an app misbehaves; the flag art puts it on ART anywhere
 * else (the test runs under qemu, tools/android9-art-app.sh; Megler on Android, whose packages carry no ART yet).
 * Decided when the Java driver knows its root (mg_artvm_set_root); before that only presumed (mg_artvm_presumed), for
 * the boot image's addresses held from megler_init, which are given back where ART is not chosen after all.
 */
static volatile i32 g_art_chosen = -1;
#if defined(__QNXNTO__)
#define ART_WHERE_IT_IS 1
#define ART_UNVERIFIED 1
#elif defined(__APPLE__)
#define ART_WHERE_IT_IS 1            /* (since 2026-12-30; app/ios/MGAot.m, MGArtRuns, and host/darwin/mg_darwin_malloc.c, pack_first, ask the same) */
#define ART_UNVERIFIED 1             /* (Reddit's methods took 0.1 to 1.4 s each to verify on an iPad 2) */
#else
#define ART_WHERE_IT_IS MG_HOST_WINDOWS
#define ART_UNVERIFIED 0
#endif

/*
 * On iOS an app opened in Megler itself, before it has an app of its own on the home screen, stays on Megler's VM: its code is compiled ahead of time
 * by its own app alone, and with none ART would run it by its interpreter and the JIT (the shell says so, app/ios/MGCore.m).
 */
static bool art_where_it_is(void)
{
#if defined(__APPLE__)
    const char *asked = getenv("MEGLER_RUNTIME");
    if (asked && !strcmp(asked, "dvm")) return false;
#endif
    return ART_WHERE_IT_IS != 0;
}

bool mg_artvm_presumed(void)
{
    if (g_art_chosen >= 0) return g_art_chosen == 1;
    if (mg_flag("dvm")) return false;
    if (mg_flag("art")) return true;
    return art_where_it_is();
}

void mg_artvm_set_root(const char *root)
{
    bool on = false;
    if (g_art_chosen >= 0) return;
    if (mg_flag("dvm")) on = false;
    else if (mg_flag("art")) on = true;
    else if (art_where_it_is() && root && root[0]) {
        char *lib = mg_sprintf("%s/lib-art/libart.so", root);
        mg_stat st;
        on = mg_path_stat(lib, &st, NULL) && st.size > 0;
        free(lib);
#if defined(__APPLE__)
        /* (Without its boot image ART there would run the platform's code by its interpreter.) */
        if (on) {
            lib = mg_sprintf("%s/framework/arm/boot.art", root);
            on = mg_path_stat(lib, &st, NULL) && st.size > 0;
            free(lib);
        }
#endif
    }
    g_art_chosen = on ? 1 : 0;
    if (on) mg_info("art: the app runs on Android's own runtime, ART (the flag dvm puts it on Megler's VM)");
    else {
        mg_mmap_hold_for_art_drop();
#if defined(__APPLE__)
        mg_darwin_image_hold_give((void *)(uintptr_t)MG_ART_IMAGE_AT, 32u << 20);     /* (what libmgmalloc's constructor held for the image) */
#endif
    }
    if (on && root && !mg_flag("art-no-image")) mg_mmap_art_ahead(root);
    /* Started to compile the app's code alone (megler_compile_ahead_only): on Megler's own runtime there is none to compile. */
    if (!on && mg_compile_only()) mg_compile_only_done(MEGLER_COMPILE_NONE, "the app runs on Megler's own runtime: nothing to compile ahead of time");
}

bool mg_artvm_flagged(void) { return g_art_chosen == 1; }

/* Where the shell looks for apps whose code is to be compiled ahead of time (<shared>/aot/<package>.wanted): the shared
   folder's, P.root being <shared>/android/<root> in an app's own package; NULL in Megler's own package. On BlackBerry 10 there is one
   root for every app, <shared>/android: the folder beside it. */
static char *aot_folder(void)
{
    const char *r = P.root, *last = NULL, *before = NULL, *p;
    if (!r) return NULL;
#if defined(__QNXNTO__) || defined(__APPLE__)
    last = strrchr(r, '/');
    if (last && last > r) return mg_sprintf("%.*s/aot", (int)(last - r), r);
    last = NULL;
#endif
    for (p = r; *p; p++)
        if (*p == '/' || *p == '\\') {
            if (p[1]) {
                before = last;
                last = p;
            }
        }
    if (!before || last - before != 8 || strncmp(before + 1, "android", 7)) return NULL;
    return mg_sprintf("%.*s/aot", (int)(before - r), r);
}

/* FNV-1a, 64 bits, of `n` bytes on from `h` (the stamp's content ids). */
static u64 fnv64(u64 h, const void *p, size_t n)
{
    const u8 *b = (const u8 *)p;
    size_t i;
    for (i = 0; i < n; i++) {
        h ^= b[i];
        h *= 0x100000001b3ull;
    }
    return h;
}

/* The APK's DEX files by their CRC-32s in its central directory, as ART checks an app's compiled code against them: the
   same after Megler copies the APK again, where its time is the copy's. 0 where the APK cannot be read. */
static void dex_crc_one(const mg_zip_entry *e, void *user)
{
    u64 *h = (u64 *)user;
    if (!strchr(e->name + 7, '/') && strlen(e->name) >= 11 && !strcmp(e->name + strlen(e->name) - 4, ".dex")) {
        *h = fnv64(*h, e->name, strlen(e->name));
        *h = fnv64(*h, &e->crc, sizeof(e->crc));
    }
}

/* An app whose code dex2oat keeps in a swap file: 20 MB of DEX and more, as dex2oat's own threshold has it (compile_app). */
#define SWAP_DEX (20u << 20)
/* A very large app's DEX, as Android's dalvik.vm.dex2oat-very-large has it: 64 MB and more of it (dex2oat_one). */
#define VERY_LARGE_DEX 64000000u
/*
 * A large app's DEX, 32 MB and more of it: compiled whole, its code is some three times its DEX -- Play Store 53.7's 61 MB
 * of DEX made 187 MB of code in 141 s on the HP (0.1.0.934), all of it mapped by every start -- so it is compiled by its
 * own profile where it has one (app_profile).
 */
#define LARGE_DEX 32000000u

/* Whether `text` is among the `n` bytes at `p`. */
static bool has_text(const char *p, size_t n, const char *text)
{
    size_t k = strlen(text), i;
    for (i = 0; k && i + k <= n; i++)
        if (p[i] == text[0] && !memcmp(p + i, text, k)) return true;
    return false;
}

/* The size of the APK's DEX files (classes*.dex at its top), unpacked. */
static void dex_size_one(const mg_zip_entry *e, void *user)
{
    if (!strchr(e->name + 7, '/') && strlen(e->name) >= 11 && !strcmp(e->name + strlen(e->name) - 4, ".dex")) *(u64 *)user += e->usize;
}

/*
 * A large app (its DEX 32 MB and more, LARGE_DEX; at 64 MB and more dex2oat would only verify it, dex2oat_one) is compiled
 * by its own profile where it has one: the baseline profile its build put in its APK (assets/dexopt/baseline.prof, what
 * androidx's ProfileInstaller hands Android's runtime), when that is in Android 9's format ("pro", version 010) -- as
 * Android 9 compiles an app by a profile it was given (speed-profile): its hot methods compiled, the rest quickened, every
 * class verified. Spotify 9.1.94: 92 MB of DEX in 17 files, 7848 hot methods in its profile; verified only, its first
 * frame came 10.7 s after its start on 934, 6.9 s on Megler's own runtime (926). Play Store 53.7: 61 MB of DEX, 50870 hot
 * methods; compiled whole, 187 MB of code. The profile's bytes (malloc'd), NULL where the app is not large or has no such
 * profile; `dex_bytes` the DEX's size either way.
 *
 * Or, with `brought`, a profile Megler's package brings for these very DEX files, <root>/profiles/<apk_dex_id>.prof, which goes before
 * the APK's (tools/android9-art/profiles: Google Play services', whose APK's has 15,000 of the 49,000 methods they run in an app's
 * process, and names half of the classes they make there and as many again that they do not). Beside it what of them ran in apps'
 * first 45 seconds, <root>/profiles/<apk_dex_id>.ran, as an app's own "....ran" (own_profile_ready).
 */
static bool profile_is(const u8 *p, size_t n);

static char *brought_path(u64 dex_id, const char *what)
{
    char *path = P.root ? mg_sprintf("%s/profiles/%016llx.%s", P.root, (unsigned long long)dex_id, what) : NULL;
    size_t n = 0;
    u8 *data = path ? mg_file_read_all(path, &n) : NULL;
    const bool is = profile_is(data, data ? n : 0);
    free(data);
    if (is) return path;
    free(path);
    return NULL;
}

static u8 *brought_profile(u64 dex_id, size_t *size)
{
    char *path = brought_path(dex_id, "prof");
    u8 *data = path ? mg_file_read_all(path, size) : NULL;
    free(path);
    if (!data) *size = 0;
    return data;
}

static u8 *app_profile(const char *host_apk, bool brought, size_t *size, u64 *dex_bytes, u64 *dex_id)
{
    mg_zip z;
    char err[200];
    const mg_zip_entry *e;
    u8 *data = NULL;
    *size = 0;
    *dex_bytes = 0;
    *dex_id = 0;
    if (!mg_zip_open(&z, host_apk, err, sizeof(err))) return NULL;
    /* (And apk_dex_id's id of its DEX files, from the same read of the APK's directory.) */
    *dex_id = 0xcbf29ce484222325ull;
    mg_zip_each(&z, "classes", dex_crc_one, dex_id);
    mg_zip_each(&z, "classes", dex_size_one, dex_bytes);
    if (brought && *dex_bytes >= LARGE_DEX) data = brought_profile(*dex_id, size);
    if (!data && *dex_bytes >= LARGE_DEX && (e = mg_zip_find(&z, "assets/dexopt/baseline.prof")) != NULL && e->usize <= (4u << 20)) {
        data = mg_zip_read(&z, e, 4u << 20, size);
        if (data && (*size < 17 || memcmp(data, "pro\0" "010\0", 8) != 0)) {
            free(data);
            data = NULL;
            *size = 0;
        }
    }
    mg_zip_close(&z);
    return data;
}

static bool apk_has_dex(const char *host_apk)
{
    mg_zip z;
    char err[200];
    bool has;
    if (!mg_zip_open(&z, host_apk, err, sizeof(err))) return false;
    has = mg_zip_find(&z, "classes.dex") != NULL;
    mg_zip_close(&z);
    return has;
}

/* The size of the APK's DEX files unpacked (dex_size_one), 0 where it cannot be read. */
static u64 apk_dex_bytes(const char *host_apk)
{
    mg_zip z;
    char err[200];
    u64 n = 0;
    if (!mg_zip_open(&z, host_apk, err, sizeof(err))) return 0;
    mg_zip_each(&z, "classes", dex_size_one, &n);
    mg_zip_close(&z);
    return n;
}

/*
 * Apps whose DEX dex2oat puts in their vdex as CompactDex (dex2oat_one, compact_dex_wanted). An app's DEX stored in its APK
 * unpacked (Facebook's all are) is not in the vdex at all: ART maps each file straight from the APK when it opens the oat
 * file (OatFileBase::Setup, ArtDexFileLoader::Open, ZipEntry::MapDirectlyFromFile), and those views are the process's
 * addresses for good -- Facebook 588's base.apk 186 MB of a 2 GB process in 31 views (0.1.0.950, HP Elite x3), which ran
 * out of room for Hermes's 8 MB young generation at five minutes. Copied into the vdex as CompactDex the APK is not mapped;
 * the DEX takes some 9% less (Facebook 583's 22 files, 156.2 MB: 141.8 MB in the vdex, under qemu), in one piece beside the
 * app's compiled code (the oat file keeps the vdex's room after its own, "oatdex"), and a copy of it is on the disk. With
 * the DEX in it, a compile by a profile puts the quickening information there too, which it leaves out for a DEX it does
 * not copy (OatWriter::WriteQuickeningInfo): 9.4 MB more for Facebook 583, so the addresses fall by some 3%. Android
 * 9's CompactDex stores no string or type once for all the files (its shared data section is each file's data in turn;
 * only code items within a file and debug information are deduplicated), and 9% is not worth a second copy of the DEX on
 * the phone's disk: no app takes it unless asked, the list is empty. Nor is it for every app: native code that reads the
 * app's DEX in ART's memory and knows "dex\n" alone (AppGuard, Ark ReCode's protection: the test app natives,
 * "art-dexfile") finds "cdex001" there. Nothing in Facebook's natives was seen to read it so -- its libdexload.so locks
 * pages of the .vdex as well as the APK's (MlockOptimization) and runs dex2oat with --copy-dex-files=always for DEX of its
 * own. The flag art-compact-dex asks it
 * for an app; art-no-compact-dex refuses it, the list and art-compact-dex notwithstanding.
 */
static const char *const k_compact_dex_apps[] = { NULL };

/* Whether the app's DEX goes into its vdex as CompactDex (k_compact_dex_apps), and why, in `why`. */
static bool compact_dex_wanted(const char *pkg, const char **why)
{
    size_t i;
    *why = "";
    if (mg_flag("art-no-compact-dex")) {
        *why = "the flag art-no-compact-dex";
        return false;
    }
    if (mg_flag("art-compact-dex")) {
        *why = "the flag art-compact-dex";
        return true;
    }
    for (i = 0; i < MG_COUNT(k_compact_dex_apps); i++)
        if (pkg && k_compact_dex_apps[i] && !strcmp(pkg, k_compact_dex_apps[i])) {
            *why = "Megler's list of apps that take it";
            return true;
        }
    return false;
}

static void fill_standins_to_art(mg_lib *lib);
static u64 gms_work(void);
static void keep_gms_verified(const char *host_vdex, const char *host_apk, const char *rules);
static bool gms_own_package(const char *pkg);
static char *gms_verified_had(const char *host_apk, const char *rules);
static char *ready_verified(const char *host_apk, const char *rules);

/*
 * Where an app's odex keeps no room for its vdex (tools/android9-art/patch-art.py, "novdexroom": the libdex2oat.so of
 * Megler's ART): ART maps the vdex on its own, read-only and shared, which the layer makes a view of the file -- no memory
 * of the app's, one view for every class loader over the APK (bionic/mg_libc_mem.c, view_again) -- where over the odex's
 * room, at a page's boundary no view can be put at, it was a copy: all of a DEX the APK keeps deflated (Facebook 583's
 * 156 MB, Instagram 453's 174 MB) in each process. The flag art-vdex-in-oat keeps the room, as before. A libdex2oat.so
 * without MeglerDex2oatVdexInOat keeps it in any case.
 */
static void vdex_room(mg_lib *lib)
{
    void *set = mg_ld_sym(lib, "MeglerDex2oatVdexInOat");
    if (set) MG_GFN(void (*)(i32), (mg_addr)set)(mg_flag("art-vdex-in-oat") ? 1 : 0);
}

/* A run of dex2oat of `work` begins (mg_aot.h, mg_aot_progress_one): how far it is, libdex2oat counts itself. */
static void dex2oat_begins(mg_lib *lib, u64 work)
{
    volatile u32 *permille = (volatile u32 *)mg_ld_sym(lib, "gMeglerDex2oatProgress");
    if (permille) *permille = 0;
    mg_aot_progress_one(permille, work);
}

/*
 * What dex2oat is given of the last compile of the same APK and what it leaves for the next (mg_aot.h), as the paths it opens
 * them by; each NULL where there is none.
 */
typedef struct aot_files {
    char *verified;                          /* what the last compile's verifier found, in its vdex or beside it */
    char *checks;                            /* where this one's goes, if its vdex has the APK's DEX files too */
    char *code, *code_notes, *code_facts;    /* its code, the notes of that, and the facts of the framework they are of */
    char *notes;                             /* where this one's notes go */
    char *ran;                               /* the profile of what the app ran here alone (own_profile_ready) */
    bool more;                               /* another of the app's splits follows, with this one's context and this one */
    u32 image;                               /* an image of its classes is to lie beside it ("....art"), made for this place; 0: none */
} aot_files;

static void aot_files_free(aot_files *f)
{
    free(f->verified); free(f->checks); free(f->code); free(f->code_notes); free(f->code_facts); free(f->notes); free(f->ran);
    memset(f, 0, sizeof(*f));
}

/* The facts of the framework in the Android root, as dex2oat opens them, and the folder of older ones' (mg_aot_facts_path). */
#define FACTS_GUEST "/system/framework/arm/framework.facts"
#define FACTS_FOLDER_GUEST "/data/megler-facts"

/*
 * dex2oat inside this process (MeglerDex2oatInProcess, `entry`) on one APK: `dex_file` where it reads it, `location` the path
 * the app's class loader opens it by, into `oat` (the dalvik cache's), with the class loader context `ctx` and, for a
 * relative one, `classpath_dir`; by the app's own profile `profile` (a path dex2oat reads, app_profile) where one
 * is given; its DEX copied into the vdex as CompactDex where `compact` (k_compact_dex_apps); with the threads and the heap
 * `plan` says (mg_aot.h, by the phone's memory) and the swap file open as `swap_fd` (-1: none); of the last compile what
 * `files` says, and what it says left for the next. Its status.
 */
/*
 * An app's image beside its code (Android's app image, "....art"): the classes its profile names, loaded and linked by the compile, which ART maps as it opens the code
 * (oat_file_assistant.cc, OpenImageSpace) and else makes one after another as the app comes to them: 22,000 in Play Store's first 14 s, 8,000 with it. Only of an app that is
 * compiled by its own profile, and of its base alone. On BlackBerry 10 always, but under the flag art-no-app-image; elsewhere under the flag art-app-image: there it is not
 * mapped at the place it was made for, and costs what it saves.
 *
 * Where it is made for, the app's code right after it: below the boot image, above what an app's process has mapped by the time ART starts. dex2oat's own choice, 64 MB
 * past the boot image's code, is in the midst of the Java heap here.
 */
#if defined(__QNXNTO__)
#define APP_IMAGE_WANTED() (!mg_flag("art-no-app-image"))
#else
#define APP_IMAGE_WANTED() (mg_flag("art-app-image"))
#endif
/* (Under qemu-arm the first of them has the C library's own mappings: with the flag art-images-high both are made for, and so opened at, addresses that nothing else has there. For measures on a PC, as they
   are at their places on a phone.) */
#if defined(__linux__)
#define IMAGES_UP() (mg_flag("art-images-high") ? 0x60000000u : 0u)
#else
#define IMAGES_UP() 0u
#endif
#define APP_IMAGE_AT (0x40000000u + IMAGES_UP())
/* And that of Google Play services' code in every app, below the framework's images. */
#define GMS_IMAGE_AT (MG_GMS_IMAGE_AT + IMAGES_UP())

/* The processor an app's code is compiled for: the phones' and qemu's divide; the A4 and the A5 of iOS's devices do not. */
#if defined(__APPLE__)
#define ART_VARIANT "cortex-a9"
#else
#define ART_VARIANT "cortex-a7"
#endif

/* (The flag art-cpu-<name>, an ARM variant's of ART's: an app's code made on a PC for another device's processor, cortex-a9 for an iPad 2.) */
static void cpu_flag(const char *rest, void *user)
{
    const char *p;
    for (p = rest; *p; p++)
        if (!((*p >= 'a' && *p <= 'z') || (*p >= '0' && *p <= '9') || *p == '-')) return;
    if (rest[0]) snprintf((char *)user, 60, "--instruction-set-variant=%.30s", rest);
}

static char *variant_arg(void)
{
    static char arg[60];
    if (!arg[0]) {
        char chosen[60] = "--instruction-set-variant=" ART_VARIANT;
        mg_flags_each("art-cpu-", cpu_flag, chosen);
        mg_strlcpy(arg, chosen, sizeof(arg));
    }
    return arg;
}

static i32 dex2oat_one(mg_addr entry, const char *dex_file, const char *location, const char *oat, const char *ctx, const char *classpath_dir,
                       const char *profile, const char *filter, const char *boot_option, const char *locations_option, bool compact,
                       const mg_aot_plan *plan, int swap_fd, const aot_files *files)
{
    char *apk_arg = mg_sprintf("--dex-file=%s", dex_file), *loc_arg = mg_sprintf("--dex-location=%s", location);
    char *oat_arg = mg_sprintf("--oat-file=%s", oat), *dir_arg = classpath_dir ? mg_sprintf("--classpath-dir=%s", classpath_dir) : NULL;
    char *profile_arg = profile ? mg_sprintf("--profile-file=%s", profile) : NULL;
    char *large_arg = mg_sprintf("--very-large-app-threshold=%u", VERY_LARGE_DEX);
    char *threads_arg = mg_sprintf("-j%u", (unsigned)plan->threads), *xms_arg = mg_sprintf("-Xms%um", (unsigned)plan->heap_start_mb);
    char *xmx_arg = mg_sprintf("-Xmx%um", (unsigned)plan->heap_max_mb), *swap_arg = swap_fd >= 0 ? mg_sprintf("--swap-fd=%d", swap_fd) : NULL;
    char *verified_arg = files->verified ? mg_sprintf("--megler-verified-before=%s", files->verified) : NULL;
    char *checks_arg = files->checks ? mg_sprintf("--megler-verified=%s", files->checks) : NULL;
    char *code_arg = files->code ? mg_sprintf("--megler-compiled-before=%s", files->code) : NULL;
    char *code_notes_arg = files->code ? mg_sprintf("--megler-notes-before=%s", files->code_notes) : NULL;
    char *code_facts_arg = files->code ? mg_sprintf("--megler-framework-before=%s", files->code_facts) : NULL;
    char *notes_arg = files->notes ? mg_sprintf("--megler-notes=%s", files->notes) : NULL;
    char *image_arg = profile && files->image ? mg_sprintf("--app-image-file=%.*s.art", (int)(strrchr(oat, '.') - oat), oat) : NULL;
    char *image_at_arg = image_arg ? mg_sprintf("--base=0x%x", (unsigned)files->image) : NULL;
    char *ran_arg = profile && files->ran ? mg_sprintf("--megler-ran=%s", files->ran) : NULL;
    char *host_apk = mg_fs_host_path(dex_file);
    /* (The code's file, this one and the last compile's: twice what a compile without a swap file has.) */
    const bool in_memory = (files->notes || files->code) && host_apk &&
                           mg_aot_room_for_code(mg_mem_room(), 2 * apk_dex_bytes(host_apk), !strcmp(filter, "--compiler-filter=speed"));
    char *argv[48];
    int argc = 0;
    i32 rc;
    argv[argc++] = (char *)"/system/bin/dex2oat";
    argv[argc++] = apk_arg;
    argv[argc++] = loc_arg;
    argv[argc++] = oat_arg;
    argv[argc++] = (char *)"--boot-image=/system/framework/boot.art";
    argv[argc++] = (char *)ctx;
    argv[argc++] = (char *)"--instruction-set=arm";
    argv[argc++] = variant_arg();
    argv[argc++] = (char *)"--instruction-set-features=default";
    argv[argc++] = (char *)filter;
    argv[argc++] = threads_arg;
    if (plan->together) argv[argc++] = (char *)"--megler-dex-files-together";
    /* (The code it compiles kept in the swap file's view to the end, not in its memory: mg_aot.c, mg_aot_plan_for.) */
    if (swap_arg) argv[argc++] = swap_arg;
    if (swap_arg && plan->swap_always) {
        argv[argc++] = (char *)"--swap-dex-count-threshold=0";
        argv[argc++] = (char *)"--swap-dex-size-threshold=0";
    }
    /* The DEX kept as it is, not made CompactDex: native code reads an app's DEX in memory (AppGuard, Ark ReCode's
       protection: the test app natives, "art-dexfile") and knows "dex\n" alone. (So too by a profile, by which Android's
       dex2oat makes it CompactDex whatever it is told: tools/android9-art/patch-art.py, "plaindex".) An app that takes
       it (k_compact_dex_apps) has its DEX copied into the vdex as CompactDex even where the APK stores it unpacked, which
       dex2oat would otherwise leave in the APK (--copy-dex-files's default, OatWriter::WriteDexFiles). */
    if (compact) {
        argv[argc++] = (char *)"--compact-dex-level=fast";
        argv[argc++] = (char *)"--copy-dex-files=always";
    } else {
        argv[argc++] = (char *)"--compact-dex-level=none";
    }
    /* A very large app's DEX only verified, as Android's dalvik.vm.dex2oat-very-large does: compiling all of it took
       Facebook's in-process dex2oat past the 32-bit address space (std::bad_alloc after 6 minutes, the app ended). By its
       own profile it is compiled as the profile says, which that would undo (dex2oat makes any filter but verify verify). */
    if (profile_arg) argv[argc++] = profile_arg;
    else argv[argc++] = large_arg;
    argv[argc++] = (char *)"--no-generate-debug-info";
    argv[argc++] = (char *)"--no-generate-mini-debug-info";
    argv[argc++] = (char *)"--avoid-storing-invocation";
    argv[argc++] = (char *)"--runtime-arg";
    argv[argc++] = (char *)boot_option;
    argv[argc++] = (char *)"--runtime-arg";
    argv[argc++] = (char *)locations_option;
    argv[argc++] = (char *)"--runtime-arg";
    argv[argc++] = (char *)"-Xnorelocate";
    argv[argc++] = (char *)"--runtime-arg";
    argv[argc++] = xms_arg;
    argv[argc++] = (char *)"--runtime-arg";
    argv[argc++] = xmx_arg;
    if (dir_arg) argv[argc++] = dir_arg;
    if (verified_arg) argv[argc++] = verified_arg;
    if (checks_arg) argv[argc++] = checks_arg;
    if (code_arg) {
        argv[argc++] = code_arg;
        argv[argc++] = code_notes_arg;
        argv[argc++] = code_facts_arg;
        /* (All compiled, and said of which methods the last compile's code would not have been the same.) */
        if (mg_flag("art-aot-check-taken")) argv[argc++] = (char *)"--megler-check-taken";
    }
    if (notes_arg) argv[argc++] = notes_arg;
    if (image_arg) argv[argc++] = image_arg, argv[argc++] = image_at_arg;
    if (image_arg && mg_flag("art-image-lz4")) argv[argc++] = (char *)"--image-format=lz4";
    if (code_arg || notes_arg) argv[argc++] = (char *)"--megler-framework=" FACTS_GUEST;
    if (in_memory) argv[argc++] = (char *)"--megler-in-memory";
    if (ran_arg) argv[argc++] = ran_arg;
    if (files->more) argv[argc++] = (char *)"--megler-keep-context";
    argv[argc] = NULL;
    /* (What it maps of the APK's DEX it writes, quickening it: none of it shares a view with the app's own DexFiles, bionic/mg_libc_mem.c, cow_again.) */
    mg_mmap_cow_writer(true);
    rc = MG_GFN(i32 (*)(i32, char **), entry)(argc, argv);
    mg_mmap_cow_writer(false);
    free(apk_arg); free(loc_arg); free(oat_arg); free(dir_arg); free(profile_arg); free(large_arg);
    free(threads_arg); free(xms_arg); free(xmx_arg); free(swap_arg); free(verified_arg); free(checks_arg);
    free(code_arg); free(code_notes_arg); free(code_facts_arg); free(notes_arg); free(image_arg); free(image_at_arg); free(ran_arg); free(host_apk);
    return rc;
}

/* The verifier's rules libdex2oat was built with (mg_aot.h, mg_aot_verifier_same); empty where it does not say. */
static const char *verifier_rules(mg_lib *lib)
{
    const char *rules = (const char *)mg_ld_sym(lib, "gMeglerVerifierRules");
    return rules ? rules : "";
}

/* The file beside the code at `oat` ("....dex" or "....odex", a path of the host's or the guest's) with the end `what`. */
static char *beside_oat(const char *oat, const char *what)
{
    return mg_sprintf("%.*s.%s", (int)(strrchr(oat, '.') - oat), oat, what);
}

/* What the verifier found of an APK's classes, beside its code at `host_oat`: the vdex, or, where the APK's DEX files are in
   that, the file dex2oat left for it ("....checks"; mg_aot.h). */
static char *verified_file(const char *host_oat)
{
    char *checks = beside_oat(host_oat, "checks");
    mg_stat st;
    if (mg_path_stat(checks, &st, NULL)) return checks;
    free(checks);
    return beside_oat(host_oat, "vdex");
}

static void checks_gone(const char *host_oat)
{
    char *checks = beside_oat(host_oat, "checks");
    mg_path_remove(checks, NULL);
    free(checks);
}

/*
 * That file put aside for the compile that is to write the code at `host_oat` anew ("....verified"), or with `left` the one
 * put aside before for a compile that was left. Its sum is to be `sum` (0: nothing is taken). What else may lie there goes.
 * True where there is one.
 */
static bool verified_aside(const char *host_oat, bool left, u64 sum)
{
    char *now = verified_file(host_oat), *aside = beside_oat(host_oat, "verified");
    bool have = sum && mg_aot_vdex_sum(left ? aside : now) == sum;
    if (have && !left) {
        mg_path_remove(aside, NULL);
        have = mg_path_rename(now, aside, NULL);
    }
    if (!have) mg_path_remove(aside, NULL);
    checks_gone(host_oat);
    free(now);
    free(aside);
    return have;
}

static void verified_done(const char *host_oat)
{
    char *aside = beside_oat(host_oat, "verified");
    mg_path_remove(aside, NULL);
    free(aside);
}

/* Room on the disk beside two codes of an app's: its vdex, dex2oat's swap file. */
#define CODE_ROOM (64ull << 20)

/*
 * The code the last compile made, put aside with its notes for the compile that is to write the code at `host_oat` anew
 * ("....before", "....before.notes"; mg_aot.h) -- what is beside that path, or with `left` what was put aside for a compile
 * that was left --, if it is `same`: of the same DEX files. Not where the facts of the framework it is of are gone from
 * `aot`, or the disk has no room for it and the new code. What else may lie there goes. True where there is some.
 */
static bool code_aside(const char *host_oat, const char *aot, bool same, bool left)
{
    char *notes = beside_oat(host_oat, "notes"), *aside = beside_oat(host_oat, "before"), *aside_notes = beside_oat(host_oat, "before.notes");
    const u64 id = same && aot ? mg_aot_framework_of(left ? aside_notes : notes) : 0;
    char *facts = id ? mg_aot_facts_path(aot, id) : NULL;
    mg_stat st;
    bool have = facts && mg_aot_framework_of(facts) == id && mg_path_stat(left ? aside : host_oat, &st, NULL) && st.size;
    if (have && !left) {
        const char *slash = strrchr(host_oat, '/'), *back = strrchr(host_oat, '\\');
        char *folder = mg_sprintf("%.*s", (int)((back > slash ? back : slash) - host_oat), host_oat);
        u64 all = 0, room = 0;
        if (mg_path_space(folder, &all, &room) && room < 2 * (u64)st.size + CODE_ROOM) {
            mg_info("art: the last compile's code (%llu MB) is not kept for this one: %llu MB of the disk are free", (unsigned long long)(st.size >> 20),
                    (unsigned long long)(room >> 20));
            have = false;
        } else {
            mg_path_remove(aside, NULL);
            mg_path_remove(aside_notes, NULL);
            have = mg_path_rename(notes, aside_notes, NULL) && mg_path_rename(host_oat, aside, NULL);
        }
        free(folder);
    }
    if (!have) {
        mg_path_remove(aside, NULL);
        mg_path_remove(aside_notes, NULL);
    }
    mg_path_remove(notes, NULL); /* (another code's than the one to come) */
    free(notes); free(aside); free(aside_notes); free(facts);
    return have;
}

/* That code, for dex2oat to write the one at `oat` (`host_oat`) by it, and where the notes of the new one go. */
static void code_files(const char *oat, const char *host_oat, bool aside, aot_files *files)
{
    if (aside) {
        char *notes = beside_oat(host_oat, "before.notes");
        files->code = beside_oat(oat, "before");
        files->code_notes = beside_oat(oat, "before.notes");
        files->code_facts = mg_aot_facts_path(FACTS_FOLDER_GUEST, mg_aot_framework_of(notes));
        free(notes);
    }
    files->notes = beside_oat(oat, "notes");
}

static void code_done(const char *host_oat)
{
    char *aside = beside_oat(host_oat, "before"), *notes = beside_oat(host_oat, "before.notes");
    mg_path_remove(aside, NULL);
    mg_path_remove(notes, NULL);
    free(aside);
    free(notes);
}

/* The compiled code of the app's split `k`, for ART. */
static char *split_oat_path(const char *pkg, int k)
{
    return mg_sprintf("/data/dalvik-cache/arm/data@app@%s-1@split_%s.apk@classes.dex", pkg, P.split_names[k]);
}

/* The sum of what the verifier found of split `k`'s classes, beside its code or with `aside` put aside. */
static u64 split_sum(const char *pkg, int k, bool aside)
{
    char *oat = split_oat_path(pkg, k), *host = mg_fs_host_path(oat);
    char *path = !host ? NULL : aside ? beside_oat(host, "verified") : verified_file(host);
    const u64 sum = mg_aot_vdex_sum(path);
    free(path);
    free(host);
    free(oat);
    return sum;
}

/* And of all of them as one; 0: the app has no splits. */
static u64 splits_sum(const char *pkg, bool aside)
{
    u64 h = 0xcbf29ce484222325ull;
    int k;
    for (k = 0; k < P.nsplits; k++) {
        const u64 one = split_sum(pkg, k, aside);
        h = fnv64(h, &one, sizeof(one));
    }
    return P.nsplits ? h : 0;
}

/* The end of an app's stamp that says by which rules its classes were verified and what that is found in (mg_aot.h). */
static char *verifier_words(const char *rules, u64 base, u64 splits)
{
    if (!rules[0] || (!base && !splits)) return mg_strdup("");
    return mg_sprintf("; verifier %s %016llx %016llx", rules, (unsigned long long)base, (unsigned long long)splits);
}

static u64 apk_dex_id(const char *host_apk)
{
    mg_zip z;
    char err[200];
    u64 h = 0xcbf29ce484222325ull;
    if (!mg_zip_open(&z, host_apk, err, sizeof(err))) return 0;
    mg_zip_each(&z, "classes", dex_crc_one, &h);
    mg_zip_close(&z);
    return h;
}

/* The compiled code of the app's splits (compile_app) taken away, but for those of `keep` (a bit each, by their number): of a compile that never ended. */
static void remove_split_oats(const char *pkg, u32 keep)
{
    int k;
    for (k = 0; k < P.nsplits; k++) {
        char *oat, *host;
        if (k < 32 && (keep >> k & 1)) continue;
        oat = split_oat_path(pkg, k);
        host = mg_fs_host_path(oat);
        if (host) {
            char *vdex = beside_oat(host, "vdex");
            char *notes = beside_oat(host, "notes");
            mg_path_remove(host, NULL);
            mg_path_remove(vdex, NULL);
            mg_path_remove(notes, NULL);
            checks_gone(host);
            verified_done(host);
            code_done(host);
            free(notes);
            free(vdex);
            free(host);
        }
        free(oat);
    }
}

/*
 * The splits with DEX files that the code beside `host_oat` was compiled with, in the order the app's class loader has them,
 * in "....splits": a line each, its DEX files' id and its name. A split's code is compiled against the base and the splits
 * before it, so one that is given to the app later leaves the code of those before it what it was. Written as each of them is
 * done with, `text` what it has so far: the compile's process may be ended before the last, and what was compiled stays then.
 */
static void split_noted(const char *host_oat, char **text, int k)
{
    char *path = beside_oat(host_oat, "splits");
    char *more = mg_sprintf("%s%016llx %s\n", *text ? *text : "", (unsigned long long)apk_dex_id(P.split_hosts[k]), P.split_names[k]);
    free(*text);
    *text = more;
    if (!mg_file_write_all(path, more, strlen(more))) mg_path_remove(path, NULL);
    free(path);
}

static void splits_forgotten(const char *host_oat)
{
    char *path = beside_oat(host_oat, "splits");
    mg_path_remove(path, NULL);
    free(path);
}

/* Those of the app's splits now (a bit each, by their number) whose code is still what it was compiled as. */
static u32 splits_still(const char *host_oat, const char *pkg)
{
    char *path = beside_oat(host_oat, "splits");
    size_t size = 0;
    char *text = (char *)mg_file_read_all(path, &size), *at = text;
    u32 still = 0;
    int k;
    for (k = 0; at && k < P.nsplits && k < 32; k++) {
        char *line, *oat, *host;
        mg_stat st;
        size_t n;
        if (!apk_has_dex(P.split_hosts[k])) continue;
        line = mg_sprintf("%016llx %s\n", (unsigned long long)apk_dex_id(P.split_hosts[k]), P.split_names[k]);
        n = strlen(line);
        if ((size_t)(text + size - at) < n || memcmp(at, line, n)) {
            free(line);
            break;                                         /* (this one and all after it have others before them now) */
        }
        at += n;
        free(line);
        oat = split_oat_path(pkg, k);
        host = mg_fs_host_path(oat);
        if (host && mg_path_stat(host, &st, NULL) && st.size) still |= 1u << k;
        free(host);
        free(oat);
    }
    free(text);
    free(path);
    return still;
}

/* The image of the app's classes beside its code, which is of that code alone; and what its starts looked up (lookups_kept), which is of that image. */
static void image_gone(const char *host_oat)
{
    static const char *const ends[] = { "", ".1", ".2", ".3", ".next" };
    char *image = beside_oat(host_oat, "art");
    size_t i;
    mg_path_remove(image, NULL);
    free(image);
    for (i = 0; i < MG_COUNT(ends); i++) {
        char *kept = mg_sprintf("%s.resolved%s", host_oat, ends[i]);
        mg_path_remove(kept, NULL);
        free(kept);
    }
}

#define FIRST_PART "; what its starts ran lies at "     /* in a compile's stamp: from-to, from-to in the code file, of its frames' maps and its code (patch-art.py, gMeglerRanLaid) */

/* Those words of a stamp, as they are there; false, and "": it has none. */
static bool first_part_of(const char *stamp, size_t n, char *out, size_t cap)
{
    const size_t word = sizeof(FIRST_PART) - 1;
    size_t i, k = 0;
    out[0] = 0;
    for (i = 0; stamp && i + word <= n; i++) {
        if (memcmp(stamp + i, FIRST_PART, word) != 0) continue;
        while (k + 1 < cap && i + k < n && stamp[i + k] != '\n' && (k < word || stamp[i + k] != ';')) {
            out[k] = stamp[i + k];
            k++;
        }
        out[k] = 0;
        return true;
    }
    return false;
}

/*
 * An app's image and its code brought into memory where they are not (BlackBerry 10): beside its start, or (`wait`) as its compile ends, for its first start after it. `stamp`: what that compile
 * wrote of itself. Of code laid by what its starts ran (own_profile_ready, "....ran") it says where that lies, FIRST_PART, and nothing of the rest is brought: Play Store's start uses 13 MB of 40.
 */
static void app_code_bring(const char *host_oat, const char *stamp, size_t stamp_size, bool wait)
{
    char *image = beside_oat(host_oat, "art"), first[96];
    const bool said = first_part_of(stamp, stamp_size, first, sizeof(first));
    unsigned at[4] = { 0, 0, 0, 0 };
    mg_stat st;
    if (mg_path_stat(image, &st, NULL)) mg_file_bring(image, 0, 0, wait);
    /* (The flag files-ahead-image: the image alone. files-ahead-all: all of the code.) */
    if (mg_flag("files-ahead-image")) {
        /* nothing more */
    } else if (said && !mg_flag("files-ahead-all") && sscanf(first + sizeof(FIRST_PART) - 1, "%x-%x, %x-%x", &at[0], &at[1], &at[2], &at[3]) == 4 && at[0] < at[1] && at[2] < at[3]) {
        /* (The tables before the first are short, and the start's too.) */
        mg_file_bring(host_oat, 0, at[1], wait);
        mg_file_bring(host_oat, at[2], at[3] - at[2], wait);
    } else mg_file_bring(host_oat, 0, 0, wait);
    free(image);
}

/* dex2oat's swap file beside the app's code (compile_app): one a compile left, cut off, can be hundreds of megabytes. */
static void remove_swap(const char *host_oat)
{
    char *swap = mg_sprintf("%.*s.swap", (int)(strlen(host_oat) - 4), host_oat);
    mg_path_remove(swap, NULL);
    free(swap);
}

/* The app's shared libraries (g_app_library_hosts) by content: a DEX file by its header's checksum, an archive by its DEX
   files' CRC-32s. */
static u64 app_libraries_id(void)
{
    u64 h = 0xcbf29ce484222325ull;
    const char *at = g_app_library_hosts;
    while (at && *at) {
        const char *end = strchr(at, '\n');
        size_t n = end ? (size_t)(end - at) : strlen(at);
        char *path = mg_sprintf("%.*s", (int)n, at);
        u8 head[12];
        int err = 0;
        mg_file *f = mg_file_open(path, MG_O_READ, &err);
        if (f && mg_file_read(f, head, sizeof(head), &err) == (i64)sizeof(head) && !memcmp(head, "dex\n", 4)) h = fnv64(h, head, sizeof(head));
        else {
            u64 one = apk_dex_id(path);
            h = fnv64(h, &one, sizeof(one));
        }
        if (f) mg_file_close(f);
        free(path);
        at = end ? end + 1 : at + n;
    }
    return h;
}

/*
 * The code of an app Megler's package brings, made with the package (tools/android9-art-ready.sh): <root>/ready/<package> has
 * what a compile of it leaves in the dalvik cache -- its code, vdex and notes -- and the stamp of that compile. Where that is
 * of this APK, its splits and libraries, this boot image and framework (`stamp` up to the filter: a phone that would compile
 * the app light, or not at all any more, has it whole), they are copied to the app's own, and it is as if compiled here, from
 * the app's first start on. How large the code is; 0: there is none, or it could not be copied.
 */
static u64 ready_code(const char *pkg, const char *stamp, const char *host_oat, const char *stamp_path)
{
    static const struct { const char *from, *to; } files[] = { { "code.vdex", "vdex" }, { "code.notes", "notes" }, { "code.dex", NULL } };
    char *dir = mg_sprintf("%s/ready/%s", P.root, pkg), *path = mg_sprintf("%s/stamp", dir), *text, *made = NULL, *end = NULL;
    const char *filter = strstr(stamp, " filter ");
    const size_t head = filter ? (size_t)(filter - stamp) + 8 : 0;
    size_t size = 0, i;
    u64 bytes = 0;
    bool ok;
    text = (char *)mg_file_read_all(path, &size);
    free(path);
    /* (Its own words of the compile, "compiled in 26.1 s", are that of the machine that made the package.) */
    ok = text && head && size > head && !memcmp(text, stamp, head) && (made = strstr(text, ": compiled in ")) != NULL && (end = strstr(made, " s")) != NULL;
    if (ok) {
        mg_path_remove(stamp_path, NULL);
        remove_swap(host_oat);
        image_gone(host_oat);
        checks_gone(host_oat);
        verified_done(host_oat);
        code_done(host_oat);
        remove_split_oats(pkg, 0);
    }
    for (i = 0; ok && i < MG_COUNT(files); i++) {
        /* (Beside its name until it is whole: another of the app's processes may be doing the same.) */
        char *from = mg_sprintf("%s/%s", dir, files[i].from), *to = files[i].to ? beside_oat(host_oat, files[i].to) : mg_strdup(host_oat);
        char *part = mg_sprintf("%s.%u", to, (unsigned)mg_host_pid());
        mg_stat st;
        ok = mg_file_copy(from, part) && mg_path_rename(part, to, NULL) && mg_path_stat(to, &st, NULL) && st.size;
        if (!ok) {
            mg_path_remove(part, NULL);
            mg_warn("art: the app's code brought with Megler's package could not be copied (%s)", from);
        } else if (!files[i].to) bytes = st.size;
        free(from);
        free(to);
        free(part);
    }
    if (ok) {
        char *line = mg_sprintf("%.*s: compiled with Megler's package%s", (int)(made - text), text, end + 2);
        ok = mg_file_write_all(stamp_path, line, strlen(line));
        free(line);
    }
    free(text);
    free(dir);
    return ok ? bytes : 0;
}

/* The app's code wanted compiled ahead of time by the shell (its next look: ui/SeparateApps.cpp, compileWanted). */
static void aot_wanted(const char *pkg)
{
    char *dir = aot_folder(), *path;
    if (!dir) return;
    path = mg_sprintf("%s/%s.wanted", dir, pkg);
    if (!mg_path_mkdirs(dir) || !mg_file_write_all(path, pkg, strlen(pkg))) mg_warn("art: %s could not be written", path);
    free(path);
    free(dir);
}

/*
 * What an app runs on this phone, noted by ART as it runs (its profile saver, as on Android; patch-art.py, "ownprofile"): the classes of the app's first seconds and the
 * methods it interpreted or had compiled by the JIT, added to the profile its APK brings, in the file "....own" beside its code. Once the app has one it is compiled by it,
 * and its image made of those classes ("....used" is the copy its code was compiled by, whose sum the stamp says). Most of the classes an app's start makes are in no
 * profile of its APK's -- of Play Store's up to its first frame 1,034 of 1,217 --, and many an app brings none: then all its code is compiled as before, with an image now.
 * "....own.txt": the DEX files it is all of (apk_dex_id), how many starts were noted since the last compile by it, how long the file was before any was and that copy is, and how long
 * "....ran" was as that compile laid the code by it.
 * "....ran": the same without what the APK brought, which marks tens of thousands of methods as a start's: by this one the methods a start runs here lie beside each other in the code file
 * (tools/android9-art/patch-art.py, "ranfirst"), and it reads their pages, not one in three of all.
 *
 * Noted are an app's first starts after such a compile, not all of them: ART goes through every class the app has for it, once twelve seconds after the start and then at
 * most once a minute while the JIT finds something new to compile. The app is said wanted, for Megler to compile it at its next look (aot_wanted), after the first start
 * noted, and again after some more where they brought a good deal. The flag art-own-profile has it where it is not by itself (BlackBerry 10), art-no-own-profile not.
 */
#if defined(__QNXNTO__)
#define OWN_PROFILE_WANTED() (!mg_flag("art-no-own-profile"))
#else
#define OWN_PROFILE_WANTED() (mg_flag("art-own-profile"))
#endif
#define OWN_STARTS_AGAIN 5u                 /* starts noted after a compile by it, and then compared with what that had */
#define OWN_STARTS_LAID 2u                  /* starts noted before code that is not laid by "....ran" yet is */
#define OWN_STARTS_MOST 12u                 /* and not noted beyond these, compiled again or not */
static char *g_own_profile, *g_ran_profile; /* the guest's paths of it, where this run is noted, and of the one without the APK's */
static char *g_gms_apk, *g_gms_splits_dir, *g_gsf_apk;   /* Google Play services' APKs, where the app has them in its process (mg_artvm_note_gms) */

typedef struct own_profile {
    u64 dex;                                /* the DEX files it is of; 0: there is none */
    u32 starts, first;                      /* the starts noted since the last compile by it; how long the file was before any was */
    u64 size, used;                         /* how long it is, and how long what the code was compiled by was; 0: by none */
    u64 ran, ran_used;                      /* how long "....ran" is, and was as the code was compiled by it */
    bool laid;                              /* the code is laid by that (FIRST_PART in its stamp) */
} own_profile;

static void own_profile_gone(const char *host_oat)
{
    static const char *const ends[] = { "own", "own.txt", "used", "ran" };
    size_t i;
    for (i = 0; i < MG_COUNT(ends); i++) {
        char *path = beside_oat(host_oat, ends[i]);
        mg_path_remove(path, NULL);
        free(path);
    }
}

/* What there is of it, for these DEX files; another version's of the app goes. */
static void own_profile_look(const char *host_oat, u64 dex, own_profile *o)
{
    char *path = beside_oat(host_oat, "own.txt"), line[120];
    size_t n = 0;
    char *text = (char *)mg_file_read_all(path, &n);
    unsigned long long of = 0, used = 0, ran_used = 0;
    unsigned starts = 0, first = 0;
    mg_stat st;
    free(path);
    memset(o, 0, sizeof(*o));
    if (!text) return;
    snprintf(line, sizeof(line), "%.*s", (int)n, text);
    free(text);
    path = beside_oat(host_oat, "own");
    if (sscanf(line, "dex %llx starts %u first %u used %llu ran %llu", &of, &starts, &first, &used, &ran_used) >= 4 && of == dex && mg_path_stat(path, &st, NULL)) {
        o->dex = dex;
        o->starts = starts;
        o->first = first;
        o->size = st.size;
        o->used = used;
        free(path);
        path = beside_oat(host_oat, "ran");
        o->ran = mg_path_stat(path, &st, NULL) ? st.size : 0;
        o->ran_used = ran_used;
    } else {
        own_profile_gone(host_oat);
    }
    free(path);
}

static void own_profile_say(const char *host_oat, const own_profile *o)
{
    char *path = beside_oat(host_oat, "own.txt");
    char *line = mg_sprintf("dex %016llx starts %u first %u used %llu ran %llu\n", (unsigned long long)o->dex, (unsigned)o->starts, (unsigned)o->first, (unsigned long long)o->used,
                            (unsigned long long)o->ran_used);
    mg_file_write_all(path, line, strlen(line));
    free(line);
    free(path);
}

/* A whole profile of Android 9's: its head says how long what follows is (ART writes it in place, and a process may end over it). */
static bool profile_is(const u8 *p, size_t n)
{
    return p && n > 17 && !memcmp(p, "pro\0" "010\0", 8) && n - 17 == ((size_t)p[13] | (size_t)p[14] << 8 | (size_t)p[15] << 16 | (size_t)p[16] << 24);
}

/* Whether what was noted is worth a compile: something was, and the code is by none of it, or by an eighth less after OWN_STARTS_AGAIN more starts, or is not laid by what those ran. */
static bool own_profile_ripe(const own_profile *o)
{
    if (!o->dex || o->size <= o->first) return false;
    if (!o->used || (o->ran && !o->laid && o->starts >= OWN_STARTS_LAID)) return true;
    return o->starts >= OWN_STARTS_AGAIN && (o->size > o->used + o->used / 8 || (o->laid && o->ran > o->ran_used + o->ran_used / 8));
}

/*
 * The app's own profile its code is compiled by, or NULL. In a process that compiles (`here`) that is what has been noted by now, where it is worth a compile
 * (own_profile_ripe) or there is to be one whatever it says (`anyway`); else what the last compile had.
 */
static u8 *own_profile_of(const char *host_oat, own_profile *o, bool here, bool anyway, size_t *n)
{
    char *used;
    u8 *data = NULL;
    *n = 0;
    if (!o->dex) return NULL;
    used = beside_oat(host_oat, "used");
    if (here && (own_profile_ripe(o) || (anyway && o->size > o->first))) {
        char *own = beside_oat(host_oat, "own");
        data = mg_file_read_all(own, n);
        free(own);
        /* (The count of the starts begins anew with it. One that is not longer than it was at first ART found broken and began anew, without the APK's: not that.) */
        if (profile_is(data, *n) && *n > o->first && mg_file_write_all(used, data, *n)) {
            o->starts = 0;
            o->used = *n;
            o->ran_used = o->ran;
            own_profile_say(host_oat, o);
        } else {
            free(data);
            data = NULL;
        }
    }
    if (!data && o->used) data = mg_file_read_all(used, n);
    free(used);
    if (!profile_is(data, *n)) {
        free(data);
        data = NULL;
        *n = 0;
    }
    return data;
}

/* The app starts: what it runs is noted this time too, and it is said wanted where what was noted before is worth a compile. `code`: it is compiled as things are. */
static void own_profile_ready(const char *pkg, const char *oat, const char *host_oat, const char *host_apk, u64 dex, own_profile *o, bool code)
{
    if (code && own_profile_ripe(o)) {
        aot_wanted(pkg);
        mg_info("art: what the app ran at its last starts is noted (%llu bytes): Megler compiles it by that at its next look", (unsigned long long)o->size);
    }
    if (!o->dex) {
        char *own = beside_oat(host_oat, "own");
        size_t n = 0;
        u64 bytes = 0, id = 0;
        u8 *brought = app_profile(host_apk, true, &n, &bytes, &id);
        if (mg_file_write_all(own, brought ? brought : (const u8 *)"", brought ? n : 0)) {
            o->dex = dex;
            o->size = o->first = brought ? (u32)n : 0;
        }
        free(brought);
        free(own);
    }
    /* (One whose starts were noted by a Megler from before "....ran": anew, for that.) */
    if (o->dex && o->used && !o->ran && !o->laid && o->starts >= OWN_STARTS_LAID) o->starts = 0;
    if (o->dex && o->starts < OWN_STARTS_MOST) {
        o->starts++;
        own_profile_say(host_oat, o);
        free(g_own_profile);
        g_own_profile = beside_oat(oat, "own");
        {
            char *ran = beside_oat(host_oat, "ran");
            mg_stat st;
            free(g_ran_profile);
            g_ran_profile = mg_path_stat(ran, &st, NULL) || mg_file_write_all(ran, "", 0) ? beside_oat(oat, "ran") : NULL;
            free(ran);
        }
    }
}

/* A compile by it failed: it goes, and none is noted for this version of the app any more. */
static void own_profile_failed(const char *host_oat, u64 dex)
{
    own_profile o = { 0 };
    char *own = beside_oat(host_oat, "own");
    o.dex = dex;
    o.starts = OWN_STARTS_MOST;
    own_profile_gone(host_oat);
    if (mg_file_write_all(own, "", 0)) own_profile_say(host_oat, &o);
    free(own);
}

/* ART is told to note what of the APK `apk` runs in the file `file` (paths of the guest's; the file is there). */
static bool noted_into(const char *file, const char *apk, const char *another)
{
    mg_jvalue a[2], ret;
    const u32 n = another ? 2 : 1;
    bool ok = false;
    memset(a, 0, sizeof(a));
    a[0].l = mg_artvm_new_string(file);
    a[1].l = mg_artvm_new_array("[Ljava/lang/String;", n);
    if (a[0].l && a[1].l && a[1].l->u.oarr.len == n) {
        a[1].l->u.oarr.v[0] = mg_artvm_new_string(apk);
        if (another) a[1].l->u.oarr.v[1] = mg_artvm_new_string(another);
        ok = mg_artvm_call_static("dalvik/system/VMRuntime", "registerAppInfo", "(Ljava/lang/String;[Ljava/lang/String;)V", a, &ret);
    }
    mg_artvm_clear_pending();
    return ok;
}

/*
 * What Google Play services run in this app's process noted too, for the profile Megler's package brings of theirs (brought_profile; tools/android9-art/class-profile.py --apk):
 * with the flag art-note-gms, into dalvik-cache/arm/gms.ran of the app's data, 45 seconds after the start -- as what the app itself runs is then: the methods that were called, and the
 * classes of those.
 */
#define GMS_NOTED "/data/dalvik-cache/arm/gms.ran"
#define GMS_PLACE "/system/priv-app/GmsCore/"
static bool gms_noted_wanted(void) { return g_gms_apk && mg_flag("art-note-gms"); }

/* And what of the boot class path and of Megler's framework runs, for the root's own code (tools/android9-art-image.sh): with the flag art-note-framework, into framework.ran there, as long after the start. */
#define FRAMEWORK_NOTED "/data/dalvik-cache/arm/framework.ran"
#define FRAMEWORK_PLACES "/system/framework/\n/system/megler-art/"
#define FRAMEWORK_DEX "/system/megler-art/megler-framework.dex", "/system/megler-art/megler-framework-classes2.dex"
static bool framework_noted_wanted(void) { return mg_flag("art-note-framework"); }

/*
 * And which methods of the app's compiled code are called, each as it is for the first time (tools/android9-art/patch-art.py, "firstcalls"): by itself the profile saver knows those alone that were interpreted.
 * dex2oat lays a profile's methods beside each other in the code file; before, a start came to one or two in each page of it that it read. Said before ART is made. The flag art-no-first-calls: not.
 */
static void own_profile_calls(mg_lib *art)
{
    const mg_addr note = (mg_addr)mg_ld_sym(art, "MeglerNoteFirstCalls");
    char *of;
    if (!note || !(g_own_profile || gms_noted_wanted() || framework_noted_wanted()) || mg_flag("art-no-first-calls")) return;
    of = mg_sprintf("/data/app/%s-1/%s%s", mg_fs_package(), gms_noted_wanted() ? "\n" GMS_PLACE : "", framework_noted_wanted() ? "\n" FRAMEWORK_PLACES : "");
    MG_GFN(void (*)(const char *), note)(of);
    free(of);
}

/*
 * What compiled code looks up at a start -- each method, class and string of another place as it is first come to -- is written down as that start is noted, beside the app's code, and put in place at
 * the next (tools/android9-art/patch-art.py, "resolvedkept"): of the app's, of the framework's and of Google Play services', each with an image of its classes. The flag art-no-kept-lookups: not;
 * art-compare-kept-lookups: what is there is held against what this start looks up, and the log says what differs.
 */
static void note_after_flag(const char *rest, void *user)
{
    const int ms = atoi(rest);
    if (ms > 0) *(unsigned *)user = (unsigned)ms;
}

/* How long a start is said to take at the least: what it ran is noted then, if the app's first frame has come (mg_artvm_first_frame). The flag art-note-after-<ms>: for a test app whose run is a few seconds. */
static unsigned start_takes_ms(void)
{
    unsigned ms = gms_noted_wanted() ? 45000 : 12000;
    mg_flags_each("art-note-after-", note_after_flag, &ms);
    return ms;
}

static char *g_kept_dir;                    /* the host's folder of them; NULL: none are taken or kept here */

static void lookups_kept(mg_lib *art)
{
    const mg_addr in = (mg_addr)mg_ld_sym(art, "MeglerKeepResolvedIn"), compare = (mg_addr)mg_ld_sym(art, "MeglerCompareResolved"), takes = (mg_addr)mg_ld_sym(art, "MeglerStartTakes");
    if (takes) MG_GFN(void (*)(u32), takes)(start_takes_ms());
    if (!in || !APP_IMAGE_WANTED() || mg_flag("art-no-kept-lookups")) return;
    MG_GFN(void (*)(const char *), in)("/data/dalvik-cache/arm");
    free(g_kept_dir);
    g_kept_dir = mg_fs_host_path("/data/dalvik-cache/arm");
    if (compare && mg_flag("art-compare-kept-lookups")) MG_GFN(void (*)(void), compare)();
}

/*
 * The app has ended. A start that takes such a file gives it another name (....resolved.1, .2, .3), and living to keep it anew gives it its own back; the fourth after three that did not does without (patch-art.py).
 * One that ended in order before that was no failure: the name is given back here. And after an end on a fault, whosever that was, the next start does without them all, and looks everything up itself.
 */
static MG_HOSTCB void kept_seen(const char *name, bool is_dir, void *user)
{
    const bool fault = *(const bool *)user;
    const char *at = strstr(name, ".resolved");
    char *path;
    if (is_dir || !at) return;
    path = mg_sprintf("%s/%s", g_kept_dir, name);
    if (fault) mg_path_remove(path, NULL);
    else if (at[9] == '.' && at[10] >= '1' && at[10] <= '3' && !at[11]) {
        char *own = mg_sprintf("%s/%.*s", g_kept_dir, (int)(at + 9 - name), name);
        mg_stat st;
        if (!mg_path_stat(own, &st, NULL)) mg_path_rename(path, own, NULL);
        free(own);
    }
    free(path);
}

void mg_artvm_ended(bool fault)
{
    if (!g_kept_dir || mg_flag("art-compare-kept-lookups")) return;
    mg_path_list(g_kept_dir, kept_seen, &fault, NULL);
}

/* The app's class loader is made: ART is told of the app and of the file. */
static void own_profile_begin(void)
{
    if (framework_noted_wanted()) {
        /* (First of all: ART notes the boot class path with the first file it is told, -Xps-profile-boot-class-path.) */
        char *host = mg_fs_host_path(FRAMEWORK_NOTED);
        if (host && mg_file_write_all(host, "", 0) && noted_into(FRAMEWORK_NOTED, FRAMEWORK_DEX)) mg_info("art: what the framework runs in this app's process is noted (%s)", host);
        free(host);
    }
    if (g_own_profile) {
        char *apk = mg_sprintf("/data/app/%s-1/base.apk", mg_fs_package());
        if (noted_into(g_own_profile, apk, NULL)) mg_info("art: what the app runs is noted for its next compile (%s)", g_own_profile);
        if (g_ran_profile) noted_into(g_ran_profile, apk, NULL);
        free(apk);
    }
    if (gms_noted_wanted()) {
        char *host = mg_fs_host_path(GMS_NOTED);
        if (host && mg_file_write_all(host, "", 0) && noted_into(GMS_NOTED, GMS_PLACE "GmsCore.apk", NULL))
            mg_info("art: what Google Play services run in this app's process is noted 45 s after its start (%s)", host);
        free(host);
    }
}

/*
 * The app's own code compiled ahead of time (docs/ART-PLAN.md, milestone 6), as Android's installd has dex2oat do it when
 * an app is installed: the JIT compiles only what runs often, and an app's start is code that runs once, all of it
 * interpreted (TikTok Lite's first frame 24.7 s with the JIT, 22.7 s without). Done before the app's runtime is made, by
 * dex2oat inside the app's own process -- one the shell starts out of sight for that alone after it installs or updates
 * the app (megler_compile_ahead_only), or the app's start with the flag art-aot-at-start -- (libdex2oat.so,
 * MeglerDex2oatInProcess, which brings its own runtime down in order: tools/android9-art/patch-art.py, "inprocess"), into ART's dalvik cache for the APK's path (mg_libc_io.c mounts
 * it beside the app's data), against the boot image and with Megler's framework as the class loader's parent. A file
 * beside the code (.megler) says for which APK and boot image it was made and whether dex2oat did it: the same again is
 * not tried again. The flag art-noaot: none of it.
 */
static int compile_app(const char *boot_option, const char *locations_option, char *said, size_t said_size)
{
    const bool only = mg_compile_only();
    /* (A compile here: this process's for it alone, or the app's start with the flag art-aot-at-start.) */
    const bool here = only || mg_flag("art-aot-at-start");
    int result = MEGLER_COMPILE_NONE;
    static const char speed[] = "--compiler-filter=speed", speed_profile[] = "--compiler-filter=speed-profile";
    static const char quicken[] = "--compiler-filter=quicken";
    const char *filter = speed;
    char *cut_path = NULL, *swap_guest = NULL, *swap_host = NULL;
    u32 cutoffs = 0;
    mg_aot_level level = MG_AOT_FULL;
    const char *level_why = "";
    mg_aot_plan plan;
    char plan_said[320];
    int swap_fd = -1;
    bool retry = false, suspended = false;
    const char *rules;
    char *verifier_said = NULL, *facts = NULL, *aot = NULL;
    aot_files files = { 0 };
    u32 verified_splits = 0, code_splits = 0;
    u64 verified_sum = 0;
    bool keeps = false; /* the code and its notes, for the next compile */
    const char *pkg = mg_fs_package();
    /* (Not of Google Play services' own package, whose process is hardly ever there: its code is Megler's package's as it is, ready_code. In the others' they have one: gms_one.) */
    const bool images = APP_IMAGE_WANTED() && !gms_own_package(pkg);
    u8 *profile = NULL;
    size_t profile_size = 0;
    u64 dex_bytes = 0;
    char *profile_guest = NULL, *profile_host = NULL;
    char *loc = NULL, *host_apk = NULL, *oat = NULL, *host_oat = NULL, *stamp_path = NULL, *stamp = NULL, *ctx = NULL;
    char *boot_oat = NULL, *oat_arg = NULL, *apk_arg = NULL, *loc_arg = NULL;
    u8 *before = NULL;
    size_t before_size = 0, i;
    mg_stat apk_st, boot_st;
    mg_lib *lib;
    mg_addr entry;
    u64 t0;
    i32 rc;
    const char *compact_why = "";
    bool compact = false;
    u64 dex_id = 0;
    own_profile own = { 0 };
    bool by_own = false, whole = false; /* compiled by the profile of its own runs here; that for its image of classes alone, the code all of it */
    bool had_ran = false;               /* and there was one of what ran alone ("....ran") */
    char first_part[96] = "";           /* where that lies in the code (FIRST_PART), for the stamp */
    bool base_kept = false;             /* its splits alone are others: the base's code stays, */
    u32 splits_kept = 0;                /* and that of these */
    char base_said[160] = "";
    snprintf(said, said_size, "nothing compiled");
    if (mg_flag("art-noaot") || !pkg || !pkg[0] || !P.app) {
        snprintf(said, said_size, "the app's code is not compiled ahead of time here (the flag art-noaot, or no app)");
        return MEGLER_COMPILE_NONE;
    }
    loc = mg_sprintf("/data/app/%s-1/base.apk", pkg);
    host_apk = P.apk ? mg_strdup(P.apk) : mg_fs_host_path(loc);
    boot_oat = mg_sprintf("%s/framework/arm/boot.oat", P.root);
    if (!host_apk || !mg_path_stat(host_apk, &apk_st, NULL) || !mg_path_stat(boot_oat, &boot_st, NULL)) {
        mg_info("art: the app's code is not compiled ahead of time: %s or the boot image is not found", loc);
        snprintf(said, said_size, "the APK or the boot image is not found");
        goto out;
    }
    oat = mg_sprintf("/data/dalvik-cache/arm/data@app@%s-1@base.apk@classes.dex", pkg);
    host_oat = mg_fs_host_path(oat);
    if (!host_oat) {
        mg_info("art: the app's code is not compiled ahead of time: the dalvik cache has no place");
        snprintf(said, said_size, "the dalvik cache has no place");
        goto out;
    }
    stamp_path = mg_sprintf("%s.megler", host_oat);
    /*
     * The app's compiles that their process's end cut off -- Windows ended it: over its memory out of sight, after the
     * shell's ten minutes -- counted beside its code for the app, whatever its APK (.megler-cuts): a compile that begins here
     * finds the last one's stamp saying it began and never ended (mg_aot_stamp_cut), and counts it, but where Megler's
     * suspension or its going out of sight cut it off, which the shell says in <shared>/aot/<package>.suspended
     * (player/PlayService.cpp). After two cut off the app is compiled light -- quickened, as Google Play services' code is --
     * and after two light ones not at all (mg_aot_level_for); an update of the app's has light ones tried again. The flags
     * art-aot-full and art-aot-light choose either way. Spotify's compile out of sight was 574 MB in Windows' count, of the
     * 70 it gives such a process on the HP Elite x3 (0.1.0.952), where a phone of 1 GB has little to spare; before, a
     * compile cut off twice left the app with no compiled code for good, and one at the app's start was not tried again.
     * The light compile has no profile, so dex2oat lays nothing out: Spotify's compile at most 136 MB under qemu, against
     * 272 whole (the layout of its 17 DEX files by its profile, malloc 229 MB at once).
     */
    before = mg_file_read_all(stamp_path, &before_size);
    cut_path = mg_sprintf("%s.megler-cuts", host_oat);
    cutoffs = mg_aot_cutoffs_read(cut_path);
    if (cutoffs >= MG_AOT_NONE_AFTER && !mg_aot_cutoffs_of_apk(cut_path, apk_st.size)) {
        mg_info("art: the app's compiles were cut off %u times, for an APK of another size: light ones tried again", (unsigned)cutoffs);
        cutoffs = MG_AOT_LIGHT_AFTER;
    }
    if (here) {
        /* (The shell's word, taken whether or not a cut is found: it is for the last compile alone.) */
        char *dir = aot_folder(), *mark = dir ? mg_sprintf("%s/%s.suspended", dir, pkg) : NULL;
        mg_stat mark_st;
        suspended = mark && mg_path_stat(mark, &mark_st, NULL);
        if (suspended) mg_path_remove(mark, NULL);
        free(mark);
        free(dir);
    }
    if (here && before && mg_aot_stamp_cut((const char *)before, before_size)) {
        size_t n = before_size;
        while (n && (before[n - 1] == '\n' || before[n - 1] == '\r')) n--;
        if (suspended) {
            mg_info("art: the app's last compile was cut off by Megler's suspension or its going out of sight: not counted (%u so far)", (unsigned)cutoffs);
        } else if (n >= 16 && !memcmp(before + n - 16, "; splits started", 16)) {
            /* (Its base was whole by then. Each split has a count of its own: mg_aot_split_begins, below.) */
            mg_info("art: the app's last compile was cut off among its splits, the base compiled: not counted (%u so far)", (unsigned)cutoffs);
        } else {
            char *last = mg_sprintf("%.*s", (int)n, (const char *)before);
            cutoffs++;
            if (!mg_aot_cutoffs_write(cut_path, cutoffs, last)) mg_warn("art: %s could not be written", cut_path);
            mg_warn("art: the app's last compile was cut off by its process's end, %u time%s so far (%.*s)", (unsigned)cutoffs, cutoffs == 1 ? "" : "s",
                    (int)n, (const char *)before);
            free(last);
        }
    }
    level = mg_aot_level_for(cutoffs, mg_flag("art-aot-full"), mg_flag("art-aot-light"), &level_why);
    if (level != MG_AOT_FULL) filter = quicken;
    /* The app's DEX copied into its vdex as CompactDex or left as it is (k_compact_dex_apps): said in the stamp (" cdex"),
       ahead of the filter, so that a change of the choice either way compiles the app again -- neither stamp begins the
       other -- and every app that keeps the DEX as it is keeps the stamp it had. */
    compact = compact_dex_wanted(pkg, &compact_why);
    /*
     * What it is compiled for, by content where the root says it (framework/arm/boot.id, tools/android9-art-image.sh: the
     * boot image's, the framework's DEX and odex's SHA-256s) and the APK's DEX files by their CRC-32s: an update of Megler
     * that changed none of them compiles no app again, whatever its files' times (each install's own). Without boot.id,
     * by the files' sizes and times, as before.
     */
    {
        char *id_path = mg_sprintf("%s/framework/arm/boot.id", P.root);
        size_t id_size = 0;
        u8 *id = mg_file_read_all(id_path, &id_size);
        u64 dex = 0;
        /* (A large app by its own profile: the filter speed-profile and the profile's hash say so. A light compile has none.) */
        /* (What Google Play services run in their own process, where they are hardly ever, is their APK's profile's to say.) */
        if (id) profile = app_profile(host_apk, !gms_own_package(pkg), &profile_size, &dex_bytes, &dex);
        dex_id = dex;
        /* (Or by what it ran here, own_profile_ready. An app whose APK brings no profile is compiled whole all the same, unless it is very large.) */
        if (id && dex && level == MG_AOT_FULL && images && OWN_PROFILE_WANTED()) {
            char image_word[32];
            size_t n = 0;
            u8 *mine;
            snprintf(image_word, sizeof(image_word), " image %016llx", (unsigned long long)fnv64(0xcbf29ce484222325ull, id, id_size));
            own_profile_look(host_oat, dex, &own);
            own.laid = first_part_of((const char *)before, before_size, first_part, sizeof(first_part));
            mine = own_profile_of(host_oat, &own, here, !before || !has_text((const char *)before, before_size, image_word), &n);
            if (mine) {
                by_own = true;
                whole = !profile && dex_bytes < VERY_LARGE_DEX;
                free(profile);
                profile = mine;
                profile_size = n;
            }
        }
        if (level != MG_AOT_FULL) {
            free(profile);
            profile = NULL;
        }
        free(id_path);
        if (id && dex) {
            /* (And the splits compiled with it, by their names and DEX files.) */
            u64 splits = 0xcbf29ce484222325ull;
            int k;
            for (k = 0; k < P.nsplits; k++) {
                u64 one = apk_dex_id(P.split_hosts[k]);
                splits = fnv64(splits, P.split_names[k], strlen(P.split_names[k]));
                splits = fnv64(splits, &one, sizeof(one));
            }
            /* ("ctx2": splits compiled against their loader's paths, see below; those compiled before are compiled again.) */
            stamp = mg_sprintf("apk %llu dex %016llx splits %d %016llx%s libraries %016llx image %016llx%s filter %s", (unsigned long long)apk_st.size,
                               (unsigned long long)dex, P.nsplits, (unsigned long long)splits, P.nsplits ? " ctx2" : "", (unsigned long long)app_libraries_id(),
                               (unsigned long long)fnv64(0xcbf29ce484222325ull, id, id_size), compact ? " cdex" : "", filter + 18);
            if (profile) {
                /*
                 * By the profile, said so in the stamp -- unless a compile by it failed before: then as before, a very large
                 * app verified only, a large one compiled whole. (A compile by it that its process's end cut off is counted
                 * above: the light compile after two.)
                 */
                char *with = mg_sprintf("apk %llu dex %016llx splits %d %016llx%s libraries %016llx image %016llx%s filter %s profile %016llx%s",
                                        (unsigned long long)apk_st.size, (unsigned long long)dex, P.nsplits, (unsigned long long)splits,
                                        P.nsplits ? " ctx2" : "", (unsigned long long)app_libraries_id(),
                                        (unsigned long long)fnv64(0xcbf29ce484222325ull, id, id_size), compact ? " cdex" : "", (whole ? speed : speed_profile) + 18,
                                        (unsigned long long)fnv64(0xcbf29ce484222325ull, profile, profile_size), images ? " classes" : "");
                /* ("classes": with an image of them beside it; an app compiled without is compiled again, most of its code taken as it is.) */
                size_t was_size = 0;
                char *was = (char *)mg_file_read_all(stamp_path, &was_size);
                bool fell = was && was_size > strlen(with) && !memcmp(was, with, strlen(with)) && has_text(was, was_size, ": dex2oat failed");
                free(was);
                if (fell) {
                    mg_warn("art: the app's compile by its own profile failed before: its DEX (%llu MB) %s", (unsigned long long)(dex_bytes >> 20),
                            dex_bytes >= VERY_LARGE_DEX ? "only verified" : "compiled whole");
                    free(profile);
                    profile = NULL;
                    free(with);
                } else {
                    free(stamp);
                    stamp = with;
                    filter = whole ? speed : speed_profile;
                }
            }
            free(id);
            goto stamped;
        }
        free(id);
    }
    stamp = mg_sprintf("apk %llu %lld boot %llu %lld%s filter %s", (unsigned long long)apk_st.size, (long long)apk_st.mtime_ns,
                       (unsigned long long)boot_st.size, (long long)boot_st.mtime_ns, compact ? " cdex" : "", filter + 18);
    /* And the class path it is compiled against, Megler's framework: an update of Megler with another framework but the
       same boot image compiles the app again (its oat, checked against the old framework's DEX, would not be taken). */
    for (i = 0; i < (size_t)P.npaths; i++) {
        char *host = mg_fs_host_path(P.paths[i]), *more;
        mg_stat cp_st;
        bool have = host && mg_path_stat(host, &cp_st, NULL);
        more = mg_sprintf("%s cp %llu %lld", stamp, have ? (unsigned long long)cp_st.size : 0ull, have ? (long long)cp_st.mtime_ns : 0ll);
        free(host);
        free(stamp);
        stamp = more;
    }
    {
        char *more = mg_sprintf("%s dex", stamp);
        free(stamp);
        stamp = more;
    }
stamped:
    if (before && before_size > strlen(stamp) && !memcmp(before, stamp, strlen(stamp))) {
        /* What the stamp says came of this APK's compile: ": compiled in ...", ": dex2oat failed ...", ": ended unfinished ...",
           or a compile begun and not ended (mg_aot_stamp_cut, counted above) -- ": started" in the app's own start, ": started
           out of sight" (and "... again") in a process the shell started for it alone (megler_compile_ahead_only), which
           Windows may end before it is over, or the base compiled and its splits begun ("; splits started"). */
        const char *tail = (const char *)before + strlen(stamp);
        size_t tail_n = before_size - strlen(stamp);
        const bool cut = mg_aot_stamp_cut((const char *)before, before_size);
        while (tail_n && (tail[tail_n - 1] == '\n' || tail[tail_n - 1] == '\r')) tail_n--;
        if (mg_aot_splits_left((const char *)before, before_size) && level != MG_AOT_NONE) {
            /*
             * The base compiled, and its splits begun and not all done: the process was ended meanwhile, by the phone or by who
             * opened the app. What is whole stays, by the list of them, the rest goes, maybe cut short. The app's start says it
             * wanted; the compile, out of sight, goes on with the splits that are left. They were left to the JIT for good: TikTok
             * Lite's on a BlackBerry Leap, 46 MB of DEX files inflated from their APKs into its memory at every start, 1.5 s of it.
             */
            const char *end = (const char *)memchr(tail, ';', tail_n);
            const u32 whole_ones = splits_still(host_oat, pkg);
            snprintf(base_said, sizeof(base_said), "%.*s", end && end > tail + 2 ? (int)(end - tail - 2) : 0, tail + 2);
            remove_split_oats(pkg, whole_ones);
            remove_swap(host_oat);
            if (!here) {
                aot_wanted(pkg);
                mg_info("art: the app's code: %.*s", (int)before_size, (const char *)before);
                mg_info("art: the compile of the app's splits was not over as its process ended: its base's code is taken, and that of the splits that were done; "
                        "Megler compiles the others at its next look");
                mg_mmap_art_app(host_oat, oat);
                app_code_bring(host_oat, (const char *)before, before_size, false);
                if (dex_id && level == MG_AOT_FULL && images && OWN_PROFILE_WANTED()) own_profile_ready(pkg, oat, host_oat, host_apk, dex_id, &own, true);
                snprintf(said, said_size, "%s", base_said);
                result = MEGLER_COMPILED_ALREADY;
                goto out;
            }
            base_kept = true;
            splits_kept = whole_ones;
        } else if (cut && !here) {
            /* The app started after a compile of it -- the shell's out of sight, or one at a start with the flag
               art-aot-at-start -- whose process ended before it was over: its files, maybe cut short, go; it runs by the JIT,
               and Megler compiles it again (the compile counts that one, above). */
            char *vdex = mg_sprintf("%.*s.vdex", (int)(strlen(host_oat) - 4), host_oat);
            mg_path_remove(host_oat, NULL);
            mg_path_remove(vdex, NULL);
            remove_swap(host_oat);
            image_gone(host_oat);
            free(vdex);
            aot_wanted(pkg);
            mg_warn("art: the app's code was being compiled when that process ended, before it was over: it runs by the JIT; Megler "
                    "compiles it again");
            snprintf(said, said_size, "a compile was not over: the app runs by the JIT");
            goto out;
        } else if (!cut && !base_kept) {
            mg_info("art: the app's code: %.*s", (int)before_size, (const char *)before);
            if (!only) {
                mg_mmap_art_app(host_oat, oat);
                app_code_bring(host_oat, (const char *)before, before_size, false);
            }
            if (!only && dex_id && level == MG_AOT_FULL && images && OWN_PROFILE_WANTED()) own_profile_ready(pkg, oat, host_oat, host_apk, dex_id, &own, true);
            snprintf(said, said_size, "%.*s", (int)tail_n > 2 ? (int)tail_n - 2 : 0, tail_n > 2 ? tail + 2 : "");
            result = MEGLER_COMPILED_ALREADY;
            goto out;
        }
        /* (Begun and cut off, counted above: compiled again now, light where it was cut off too often.) */
        retry = true;
    }
    /*
     * Only its splits are others than it was compiled with: Google Play has brought the app one it asked for (TikTok Lite's
     * own code comes so, after its first start). The base's code is of the base alone, and ART looks itself whether a
     * split's is still that split's, among those the class loader has before it. So the app's start takes what there is and
     * says it wanted; the compile, out of sight, does the splits that need it (below). Until then such an app ran without
     * any of its code: TikTok Lite on a BlackBerry Leap, 763 ms a frame while it started.
     */
    if (!base_kept) {
        const size_t at = level == MG_AOT_FULL && !mg_flag("art-aot-anew") ? mg_aot_same_but_splits((const char *)before, before_size, stamp) : 0;
        const char *tail = at ? (const char *)before + at : NULL, *end = tail ? (const char *)memchr(tail, ';', before_size - at) : NULL;
        mg_stat oat_st;
        if (tail && (!mg_aot_stamp_cut((const char *)before, before_size) || mg_aot_splits_left((const char *)before, before_size)) &&
            has_text(tail, before_size - at, ": compiled in ") &&
            (!has_text(tail, before_size - at, "ended unfinished") || mg_aot_splits_left((const char *)before, before_size)) &&
            mg_path_stat(host_oat, &oat_st, NULL) && oat_st.size) {
            if (!end) end = (const char *)before + before_size;
            snprintf(base_said, sizeof(base_said), "%.*s", (int)(end - tail - 2), tail + 2);
            /* (And that compile's splits were cut off as well: what it has not listed goes.) */
            if (mg_aot_splits_left((const char *)before, before_size)) remove_split_oats(pkg, splits_still(host_oat, pkg));
            if (!here) {
                aot_wanted(pkg);
                mg_info("art: the app's code: %.*s", (int)before_size, (const char *)before);
                mg_info("art: the app has other splits than it was compiled with: its base's code is taken, and that of the splits before them; "
                        "Megler compiles the others at its next look");
                mg_mmap_art_app(host_oat, oat);
                app_code_bring(host_oat, (const char *)before, before_size, false);
                if (dex_id && images && OWN_PROFILE_WANTED()) own_profile_ready(pkg, oat, host_oat, host_apk, dex_id, &own, true);
                snprintf(said, said_size, "%s", base_said);
                result = MEGLER_COMPILED_ALREADY;
                goto out;
            }
            base_kept = true;
            splits_kept = splits_still(host_oat, pkg);
        }
    }
    /*
     * Its first code, quickened alone (MG_AOT_LIGHT), which the shell had made before the whole: the app starts with it. Its DEX files are in its vdex -- without, ART inflates them from the APK into memory at every
     * start, 3 s and 80 MB of WhatsApp's on a BlackBerry Passport --, its classes are verified, and the whole is wanted. (A compile goes on to the whole from here: what the verifier found is taken.)
     */
    if (!base_kept && !here && level == MG_AOT_FULL && !mg_flag("art-aot-anew")) {
        const size_t at = mg_aot_stamp_light((const char *)before, before_size, stamp);
        mg_stat oat_st;
        if (at && mg_path_stat(host_oat, &oat_st, NULL) && oat_st.size) {
            size_t n = before_size;
            while (n > at && (before[n - 1] == '\n' || before[n - 1] == '\r')) n--;
            aot_wanted(pkg);
            mg_info("art: the app's code: %.*s", (int)n, (const char *)before);
            mg_info("art: that is its first, quickened only: the app starts with it, and Megler compiles the whole at its next look");
            mg_mmap_art_app(host_oat, oat);
            app_code_bring(host_oat, (const char *)before, before_size, false);
            if (dex_id && images && OWN_PROFILE_WANTED()) own_profile_ready(pkg, oat, host_oat, host_apk, dex_id, &own, false);
            snprintf(said, said_size, "%.*s", (int)(n > at + 2 ? n - at - 2 : 0), (const char *)before + at + 2);
            result = MEGLER_COMPILED_ALREADY;
            goto out;
        }
    }
    /* An app Megler's package brings, with its code (ready_code): nothing to compile. */
    if (!base_kept && !mg_flag("art-aot-anew")) {
        const u64 bytes = ready_code(pkg, stamp, host_oat, stamp_path);
        if (bytes) {
            facts = mg_sprintf("%s/framework/arm/framework.facts", P.root);
            aot = aot_folder();
            if (aot && !mg_aot_facts_keep(facts, aot, pkg)) mg_aot_facts_drop(aot, pkg);
            if (cutoffs) mg_aot_cutoffs_write(cut_path, 0, NULL);
            mg_info("art: the app's code, %llu KB, is Megler's package's own, compiled with it", (unsigned long long)(bytes >> 10));
            snprintf(said, said_size, "compiled with Megler's package, %llu KB", (unsigned long long)(bytes >> 10));
            result = MEGLER_COMPILED;
            goto out;
        }
    }
    /*
     * Not compiled at all any more: its compiles were cut off too often (mg_aot_level_for). Said so in the stamp, which the
     * next look finds as it is (above); the app runs interpreted and by the JIT.
     */
    if (level == MG_AOT_NONE) {
        if (here) {
            char *vdex = mg_sprintf("%.*s.vdex", (int)(strlen(host_oat) - 4), host_oat);
            char *notes = beside_oat(host_oat, "notes"), *dir = aot_folder();
            char *line = mg_sprintf("%s: ended unfinished, run interpreted and by the JIT\n", stamp);
            mg_path_remove(host_oat, NULL);
            mg_path_remove(vdex, NULL);
            mg_path_remove(notes, NULL);
            remove_swap(host_oat);
            image_gone(host_oat);
            /* (And what the compiles that were cut off had put aside of the one before them; its splits' code, which is of
               that one's framework.) */
            checks_gone(host_oat);
            verified_done(host_oat);
            code_done(host_oat);
            remove_split_oats(pkg, 0);
            splits_forgotten(host_oat);
            mg_aot_facts_drop(dir, pkg);
            mg_file_write_all(stamp_path, line, strlen(line));
            free(vdex);
            free(notes);
            free(dir);
            free(line);
        }
        mg_warn("art: the app's code is not compiled ahead of time any more: %s; it runs interpreted and by the JIT (the flags "
                "art-aot-full and art-aot-light compile it)", level_why);
        snprintf(said, said_size, "not compiled ahead of time: %s", level_why);
        result = only ? MEGLER_COMPILE_FAILED : MEGLER_COMPILE_NONE;
        goto out;
    }
    /*
     * Not compiled for this APK, boot image and framework yet. At the app's own start it is not compiled now -- dex2oat
     * took TikTok Lite 31 s before its first frame (0.1.0.929) -- but by Megler, which starts the app's package out of
     * sight for that alone when it installs or updates the app (megler_compile_ahead_only), and here, said wanted, at its
     * next look (ui/SeparateApps.cpp). The app runs interpreted and by the JIT meanwhile. The flag art-aot-at-start: compiled
     * at the start, as before.
     */
    if (!only && !mg_flag("art-aot-at-start")) {
        aot_wanted(pkg);
        mg_info("art: the app's code is not compiled ahead of time yet: it runs by the JIT; Megler compiles it out of sight "
                "(the flag art-aot-at-start: now, before the app starts)");
        if (dex_id && images && OWN_PROFILE_WANTED()) own_profile_ready(pkg, oat, host_oat, host_apk, dex_id, &own, false);
        snprintf(said, said_size, "not compiled yet: Megler compiles it out of sight");
        goto out;
    }
    if (!(lib = mg_ld_load_runtime("libdex2oat.so")) || !mg_ld_init(lib) || !(entry = (mg_addr)mg_ld_sym(lib, "MeglerDex2oatInProcess"))) {
        mg_warn("art: the app's code is not compiled ahead of time: libdex2oat.so did not load");
        snprintf(said, said_size, "libdex2oat.so did not load");
        result = MEGLER_COMPILE_FAILED;
        goto out;
    }
    vdex_room(lib);
    /* (An app of the platform's own is compiled with the classes it runs with.) */
    fill_standins_to_art(lib);
    /* The context the app's class loader gives its base at run time: its shared libraries ahead of it (absolute, as the
       loader names them: android.test.base, Apache's HTTP client), then Megler's framework, its parent's. Without the
       libraries ART took the code for another context's and ran the app's DEX without it (the test app splits). */
    ctx = mg_sprintf("--class-loader-context=PCL[%s];PCL[", g_app_libraries ? g_app_libraries : "");
    for (i = 0; i < (size_t)P.npaths; i++) {
        char *c = mg_sprintf("%s%s%s", ctx, i ? ":" : "", P.paths[i]);
        free(ctx);
        ctx = c;
    }
    {
        char *c = mg_sprintf("%s]", ctx);
        free(ctx);
        ctx = c;
    }
    /* dex2oat reads the APK from its folder, mounted for it (/data/app/<package>-1 is not a path yet this early), and
       records it under the path the app's class loader opens it by. */
    {
        const char *slash = strrchr(host_apk, '/'), *back = strrchr(host_apk, '\\');
        if (back > slash) slash = back;
        if (!slash) {
            mg_warn("art: the app's code is not compiled ahead of time: its APK's path %s has no folder", host_apk);
            snprintf(said, said_size, "the APK's path has no folder");
            result = MEGLER_COMPILE_FAILED;
            goto out;
        }
        {
            char *dir = mg_sprintf("%.*s", (int)(slash - host_apk), host_apk);
            mg_fs_mount("/data/megler-aot", dir);
            free(dir);
        }
        apk_arg = mg_sprintf("--dex-file=/data/megler-aot/%s", slash + 1);
    }
    /*
     * What the last compile's verifier found of the same APK, and of the same splits, taken by this one (mg_aot.h): their
     * vdexes put aside, all of them now -- this compile's stamp takes the place of the one that says what they are. Not
     * after a compile that its process's own end cut off, whatever ended it.
     */
    rules = verifier_rules(lib);
    {
        const char *was = (const char *)before;
        const bool cut = mg_aot_stamp_cut(was, before_size), left = cut && suspended;
        u64 base = 0, splits = 0;
        int k;
        if (!cut || left) {
            mg_aot_verifier_same(was, before_size, stamp, rules, false, &base);
            mg_aot_verifier_same(was, before_size, stamp, rules, true, &splits);
        }
        if (base_kept) {
            char *found = verified_file(host_oat);
            verified_sum = mg_aot_vdex_sum(found);
            free(found);
        } else if (verified_aside(host_oat, left, base)) files.verified = beside_oat(oat, "verified");
        else base = 0;
        files.checks = beside_oat(oat, "checks");
        if (splits && splits_sum(pkg, left) != splits) splits = 0;
        for (k = 0; k < P.nsplits; k++) {
            char *split = split_oat_path(pkg, k), *host = mg_fs_host_path(split);
            if (!(k < 32 && (splits_kept >> k & 1)) && host && verified_aside(host, left, splits ? split_sum(pkg, k, left) : 0)) verified_splits |= 1u << k;
            free(host);
            free(split);
        }
        if (files.verified || verified_splits) mg_info("art: what the verifier found of the app's classes at its last compile is taken where it still holds");
        /* (Or what was found of these very DEX files elsewhere: with Megler's package, which brings the app; or, of Google Play
           services', at the compile of their code for every app, compile_gms.) */
        else if (!base_kept) {
            char *kept = gms_own_package(pkg) && (!cut || left) ? gms_verified_had(host_apk, rules) : ready_verified(host_apk, rules);
            if (kept) {
                files.verified = mg_strdup("/data/megler-aot/verified.vdex");
                mg_fs_mount(files.verified, kept);
                mg_info("art: what the verifier found of these classes before is taken (%s)", kept);
            }
            free(kept);
        }
        verifier_said = verifier_words(rules, base, splits);
        /*
         * And the code that compile made, by its notes, for the methods that what changed in the framework does not come to
         * (mg_aot.h). A light compile makes none worth it, and with the DEX made CompactDex it is not known to fit. The flag
         * art-aot-anew: all compiled.
         */
        facts = mg_sprintf("%s/framework/arm/framework.facts", P.root);
        aot = aot_folder();
        keeps = aot && level == MG_AOT_FULL && !compact && mg_aot_framework_of(facts);
        {
            const bool taken = keeps && (!cut || left) && !mg_flag("art-aot-anew");
            const bool code = !base_kept && code_aside(host_oat, aot, taken && mg_aot_same_dex(was, before_size, stamp, false), left);
            for (k = 0; k < P.nsplits; k++) {
                char *split = split_oat_path(pkg, k), *host = mg_fs_host_path(split);
                if (!(k < 32 && (splits_kept >> k & 1)) && host && code_aside(host, aot, taken && mg_aot_same_dex(was, before_size, stamp, true), left))
                    code_splits |= 1u << k;
                free(host);
                free(split);
            }
            if (keeps) {
                mg_fs_mount(FACTS_FOLDER_GUEST, aot);
                if (!base_kept) code_files(oat, host_oat, code, &files);
            }
            if (code || code_splits) mg_info("art: the code of the app's last compile is taken for the methods that Megler's new framework does not come to");
        }
    }
    if (base_kept) {
        char *line;
        u64 work = only ? gms_work() : 0;
        int k, n = 0;
        for (k = 0; k < P.nsplits; k++) {
            if (!apk_has_dex(P.split_hosts[k])) continue;
            if (k < 32 && (splits_kept >> k & 1)) n++;
            else work += mg_aot_work(apk_dex_bytes(P.split_hosts[k]), speed);
        }
        mg_info("art: the app's splits alone are to be compiled, new to it or left by a compile that was not over: its base's code stays as it is (%s), and that of %d splits",
                base_said, n);
        mg_aot_plan_here(&plan, plan_said, sizeof(plan_said));
        mg_info("art: dex2oat by %s", plan_said);
        mg_aot_progress_plan(work);
        mg_aot_watch_begin(pkg);
        free(verifier_said);
        verifier_said = verifier_words(rules, verified_sum, 0);
        line = mg_sprintf("%s: %s%s%s\n", stamp, base_said, verifier_said, first_part);
        mg_file_write_all(stamp_path, line, strlen(line));
        free(line);
        snprintf(said, said_size, "%s", base_said);
        result = MEGLER_COMPILED;
    } else {
        /* Said before it begins, so that an app ended during the compile is known for it at its next start (above). */
        {
            char *line = mg_sprintf("%s%s: started%s", stamp, verifier_said, !only ? "" : retry ? " out of sight again" : " out of sight");
            mg_file_write_all(stamp_path, line, strlen(line));
            free(line);
        }
        /* The app's own profile beside the code it is for, where dex2oat reads it (app_profile). */
        if (profile) {
            profile_guest = mg_sprintf("%.*s.prof", (int)(strlen(oat) - 4), oat);
            profile_host = mg_sprintf("%.*s.prof", (int)(strlen(host_oat) - 4), host_oat);
            if (!mg_file_write_all(profile_host, profile, profile_size)) {
                mg_warn("art: the app's profile could not be written beside its code: its DEX (%llu MB) %s", (unsigned long long)(dex_bytes >> 20),
                        dex_bytes >= VERY_LARGE_DEX ? "only verified" : "compiled whole");
                free(profile_guest);
                profile_guest = NULL;
                filter = speed;
            } else if (by_own) {
                mg_info("art: the app is compiled by what it ran here (%u bytes of a profile%s): %s, and an image of its classes", (unsigned)profile_size,
                        whole ? "" : ", its APK's in it", whole ? "all its code" : "the methods named there, the rest verified and quickened");
            } else {
                mg_info("art: the app's DEX is %s (%llu MB): compiled by its own profile (assets/dexopt/baseline.prof, %u bytes), "
                        "its hot methods, the rest verified and quickened", dex_bytes >= VERY_LARGE_DEX ? "very large" : "large",
                        (unsigned long long)(dex_bytes >> 20), (unsigned)profile_size);
            }
        } else if (dex_bytes >= VERY_LARGE_DEX) {
            /* (A light compile leaves the profile out: dex2oat makes quicken verify for a very large app as well.) */
            mg_info("art: the app's DEX is very large (%llu MB) and %s: only verified", (unsigned long long)(dex_bytes >> 20),
                    level == MG_AOT_LIGHT ? "its compile is light, its profile left out" : "the app has no profile of Android 9's kind");
        }
        if (compact) {
            /*
             * As CompactDex a very large app's DEX looks small to dex2oat, which weighs it by its files' headers -- a
             * CompactDex file's size there leaves out the data its files share (Facebook 583's 22 files: 30.7 MB of 156)
             * -- and would compile all of it, what took Facebook's dex2oat past the 32-bit address space before
             * (VERY_LARGE_DEX): so without a profile it is only verified, said so here, as dex2oat would have done.
             */
            if (!dex_bytes) dex_bytes = apk_dex_bytes(host_apk);
            if (!profile_guest && dex_bytes >= VERY_LARGE_DEX) filter = "--compiler-filter=verify";
            mg_info("art: the app's DEX (%llu MB) goes into its vdex as CompactDex (%s)%s", (unsigned long long)(dex_bytes >> 20), compact_why,
                    !profile_guest && dex_bytes >= VERY_LARGE_DEX ? ", very large: only verified" : "");
        }
        mg_info("art: the app's code is compiled ahead of time now, once (%s, %llu KB): dex2oat%s%s", loc, (unsigned long long)(apk_st.size >> 10),
                level == MG_AOT_LIGHT ? ", light (quickened only): " : "", level == MG_AOT_LIGHT ? level_why : "");
        /* dex2oat's threads, heap and swap file by the phone's memory (mg_aot.c, mg_aot_plan_for). */
        mg_aot_plan_here(&plan, plan_said, sizeof(plan_said));
        if (level != MG_AOT_FULL) plan.together = false; /* (light: with little memory) */
        if (plan.swap && !plan.swap_always && level == MG_AOT_FULL) {
            const u64 room = mg_mem_room();
            if (!dex_bytes) dex_bytes = apk_dex_bytes(host_apk);
            if (dex_bytes >= SWAP_DEX && mg_aot_room_for_code(room, dex_bytes, filter == speed)) {
                const size_t n = strlen(plan_said);
                plan.swap = false;
                snprintf(plan_said + n, sizeof(plan_said) - n, ", but not now, with room for %u MB more in the phone's memory", (unsigned)(room >> 20));
            }
        }
        mg_info("art: dex2oat by %s", plan_said);
        /*
         * (The swap file for an app of 20 MB of DEX or more, as installd's dex2oat takes it, said by Megler: dex2oat's own
         * check, UseSwap, found Spotify's 17 files and 88 MB too few once its profile had them laid out, and kept its
         * code in its memory -- 74 MB of malloc at the compile's end against 56 with the swap file, under qemu.)
         */
        if (plan.swap && !plan.swap_always) {
            if (!dex_bytes) dex_bytes = apk_dex_bytes(host_apk);
            plan.swap_always = dex_bytes >= SWAP_DEX;
        }
        if (plan.swap) {
            /* The swap file beside the code, as the vdex: opened here, handed over open (--swap-fd), as installd does; one a
               compile cut off left goes first. O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, guest values. */
            swap_guest = mg_sprintf("%.*s.swap", (int)(strlen(oat) - 4), oat);
            swap_host = mg_sprintf("%.*s.swap", (int)(strlen(host_oat) - 4), host_oat);
            mg_path_remove(swap_host, NULL);
            swap_fd = mg_guest_open(swap_guest, 02 | 0100 | 01000 | 02000000, 0600);
            if (swap_fd < 0) mg_warn("art: dex2oat's swap file %s could not be made: it keeps the code it compiles in its memory", swap_guest);
        }
        /* How far it all is, for who waits for it: the base, its splits and Google Play services' part, if that is to come. */
        {
            const u64 base_dex = dex_bytes ? dex_bytes : apk_dex_bytes(host_apk);
            const u64 base = mg_aot_work(base_dex, !profile_guest && base_dex >= VERY_LARGE_DEX ? quicken : filter);
            u64 whole = base + (only ? gms_work() : 0);
            int k;
            for (k = 0; k < P.nsplits; k++) whole += mg_aot_work(apk_dex_bytes(P.split_hosts[k]), level != MG_AOT_FULL ? quicken : speed);
            mg_aot_progress_plan(whole);
            dex2oat_begins(lib, base);
        }
        /* And the compile process's memory said at its start, its peak and its end (mg_aot.c, the watch). */
        mg_aot_watch_begin(pkg);
        t0 = mg_time_monotonic_ns();
        image_gone(host_oat);
        files.image = profile_guest && images ? APP_IMAGE_AT : 0;
        if (by_own) {
            char *ran = beside_oat(host_oat, "ran");
            size_t n = 0;
            u8 *data = mg_file_read_all(ran, &n);
            had_ran = profile_is(data, n);
            if (had_ran && profile_guest && mg_ld_sym(lib, "gMeglerDex2oatTakesRan")) files.ran = beside_oat(oat, "ran");
            free(data);
            free(ran);
        }
        rc = dex2oat_one(entry, apk_arg + 11, loc, oat, ctx, NULL, profile_guest, filter, boot_option, locations_option, compact, &plan, swap_fd, &files);
        verified_done(host_oat);
        code_done(host_oat);
        if (profile_host) mg_path_remove(profile_host, NULL);
        if (swap_fd >= 0) {
            /* (dex2oat closes it as it ends, or as it takes no swap -- a small app; closed here where it did not.) */
            char *still = mg_fd_file_path(swap_fd, NULL);
            if (still && !strcmp(still, swap_guest)) mg_guest_close(swap_fd);
            free(still);
        }
        if (swap_host) mg_path_remove(swap_host, NULL);
    }
    if (!base_kept) {
        mg_stat oat_st;
        bool made = rc == 0 && mg_path_stat(host_oat, &oat_st, NULL) && oat_st.size > 0;
        char *line, *verified_now = verified_file(host_oat);
        const mg_addr laid = files.ran && made ? (mg_addr)mg_ld_sym(lib, "gMeglerRanLaid") : 0;
        static const u32 nowhere[4] = { 0, 0, 0, 0 };
        verified_sum = made ? mg_aot_vdex_sum(verified_now) : 0;
        free(verified_now);
        free(verifier_said);
        verifier_said = verifier_words(rules, verified_sum, 0);
        first_part[0] = 0;
        if (had_ran && made) {
            /* (Said where nothing of the code is laid so too: the code is not made again for that, own_profile_ripe.) */
            const u32 *const at = laid ? (const u32 *)(uintptr_t)laid : nowhere;
            snprintf(first_part, sizeof(first_part), FIRST_PART "%x-%x, %x-%x", (unsigned)at[0], (unsigned)at[1], (unsigned)at[2], (unsigned)at[3]);
        }
        line = mg_sprintf("%s: %s in %.1f s%s%s\n", stamp, made ? "compiled" : "dex2oat failed", (double)(mg_time_monotonic_ns() - t0) / 1e9,
                          made ? verifier_said : ", run interpreted and by the JIT", first_part);
        /* (And the vdex's size where the DEX went into it as CompactDex: the addresses the app's DEX takes at its start now.) */
        char vdex_kb[64] = "";
        if (made && compact) {
            char *vdex = mg_sprintf("%.*s.vdex", (int)(strlen(host_oat) - 4), host_oat);
            mg_stat vdex_st;
            if (mg_path_stat(vdex, &vdex_st, NULL)) snprintf(vdex_kb, sizeof(vdex_kb), ", its DEX in a vdex of %llu KB as CompactDex", (unsigned long long)(vdex_st.size >> 10));
            free(vdex);
        }
        if (made) mg_info("art: the app's code compiled ahead of time in %.1f s: %llu KB (%s)%s", (double)(mg_time_monotonic_ns() - t0) / 1e9,
                          (unsigned long long)(oat_st.size >> 10), oat, vdex_kb);
        else mg_warn("art: dex2oat did not compile the app's code (%d): it runs interpreted and by the JIT; not tried again for this APK", (int)rc);
        mg_file_write_all(stamp_path, line, strlen(line));
        if (made) snprintf(said, said_size, "compiled in %.1f s, %llu KB%s%s", (double)(mg_time_monotonic_ns() - t0) / 1e9, (unsigned long long)(oat_st.size >> 10),
                           vdex_kb, level == MG_AOT_LIGHT ? ", light (quickened only)" : "");
        else snprintf(said, said_size, "dex2oat failed (%d)", (int)rc);
        result = made ? MEGLER_COMPILED : MEGLER_COMPILE_FAILED;
        if (!made && by_own) own_profile_failed(host_oat, dex_id);
        if (made && only && mg_compile_into_memory()) app_code_bring(host_oat, first_part, strlen(first_part), true);
        /* (The flag art-keep-verified: of any app, for tools/android9-art-ready.sh.) */
        if (made && (gms_own_package(pkg) || mg_flag("art-keep-verified"))) {
            char *found = verified_file(host_oat);
            keep_gms_verified(found, host_apk, rules);
            free(found);
        }
        /* (Compiled whole after one cut off, or by the flag art-aot-full: none counted from now on.) */
        if (made && level == MG_AOT_FULL && cutoffs) {
            mg_aot_cutoffs_write(cut_path, 0, NULL);
            mg_info("art: the app's compile was cut off %u time%s before and is whole now: none counted any more", (unsigned)cutoffs, cutoffs == 1 ? "" : "s");
        }
        free(line);
    }
    /*
     * The app's splits with code on its class loader after its base (mg_artvm_note_split), each as Android's installd
     * compiles a split: against the base and the splits before it on the loader, into the dalvik cache under its own
     * path. Without, ART ran dex2oat for each as the app loaded it -- execv, which fails here -- and verified its classes
     * in the app's start (TikTok Lite's 7 feature splits, 0.1.0.929). The context names them by the paths the loader has
     * them by, mounted for the compile: named relative to their folder (--classpath-dir), ART matched "base.apk" but not
     * "base.apk!classes2.dex" against the loader's ".../base.apk!classes2.dex" (OatFile::ResolveRelativeEncodedDexLocation
     * compares the base alone with the whole path), and took each split's code only after a check of every class for
     * collisions (0.1.0.934).
     */
    if (result == MEGLER_COMPILED && P.nsplits) {
        const u64 ts = mg_time_monotonic_ns();
        char *base_path = mg_sprintf("/data/app/%s-1/base.apk", pkg);
        char *on_loader = g_app_libraries ? mg_sprintf("%s:%s", g_app_libraries, base_path) : mg_strdup(base_path), *base_line;
        char *noted = NULL, *now_path = beside_oat(host_oat, "splits-now");     /* those done with; the one at hand, and how often it was begun */
        int compiled = 0, tried = 0, k;
        mg_fs_mount(base_path, host_apk);
        free(base_path);
        if (!splits_kept) splits_forgotten(host_oat);
        if (suspended) mg_path_remove(now_path, NULL);     /* (nor is that one's split counted) */
        /* (Said before they begin, as the base's compile is: one the process ended during is known at the next start.) */
        base_line = mg_sprintf("%s: %s%s; splits started", stamp, said, first_part);
        mg_file_write_all(stamp_path, base_line, strlen(base_line));
        free(base_line);
        for (k = 0; k < P.nsplits; k++) {
            char *file, *guest, *location, *split_oat, *split_ctx, *split_host;
            aot_files split_files = { 0 };
            i32 split_rc;
            int next;
            if (!apk_has_dex(P.split_hosts[k])) continue;
            file = mg_sprintf("split_%s.apk", P.split_names[k]);
            location = mg_sprintf("/data/app/%s-1/%s", pkg, file);
            if (k < 32 && (splits_kept >> k & 1)) {        /* (its code stays; the next ones are compiled against it) */
                char *more = mg_sprintf("%s:%s", on_loader, location);
                mg_fs_mount(location, P.split_hosts[k]);
                free(on_loader);
                on_loader = more;
                free(file);
                free(location);
                tried++;
                compiled++;
                split_noted(host_oat, &noted, k);
                continue;
            }
            if (mg_aot_split_begins(now_path, apk_dex_id(P.split_hosts[k]), P.split_names[k]) >= 2) {
                char *more = mg_sprintf("%s:%s", on_loader, location);
                mg_warn("art: the process ended twice as the split %s was compiled: it runs interpreted and by the JIT", P.split_names[k]);
                mg_fs_mount(location, P.split_hosts[k]);
                free(on_loader);
                on_loader = more;
                free(file);
                free(location);
                tried++;
                split_noted(host_oat, &noted, k);
                continue;
            }
            guest = mg_strdup(location);
            split_oat = split_oat_path(pkg, k);
            split_host = mg_fs_host_path(split_oat);
            if (verified_splits & (1u << k)) split_files.verified = beside_oat(split_oat, "verified");
            split_files.checks = beside_oat(split_oat, "checks");
            if (keeps && split_host) code_files(split_oat, split_host, (code_splits & (1u << k)) != 0, &split_files);
            for (next = k + 1; next < P.nsplits && !apk_has_dex(P.split_hosts[next]); next++) {}
            split_files.more = next < P.nsplits;
            split_ctx = mg_sprintf("--class-loader-context=PCL[%s];%s", on_loader, strchr(ctx, ';') + 1);
            mg_fs_mount(guest, P.split_hosts[k]);
            tried++;
            dex2oat_begins(lib, mg_aot_work(apk_dex_bytes(P.split_hosts[k]), level != MG_AOT_FULL ? quicken : speed));
            /* (As CompactDex a very large split is only verified, as the base is.) */
            split_rc = dex2oat_one(entry, guest, location, split_oat, split_ctx, NULL, NULL,
                                   level != MG_AOT_FULL ? quicken : compact && apk_dex_bytes(P.split_hosts[k]) >= VERY_LARGE_DEX ? "--compiler-filter=verify" : speed,
                                   boot_option, locations_option, compact, &plan, -1, &split_files);
            if (split_rc == 0) compiled++;
            else mg_warn("art: dex2oat did not compile the split %s (%d): it runs interpreted and by the JIT", P.split_names[k], (int)split_rc);
            mg_path_remove(now_path, NULL);
            if (split_rc != 0) remove_split_oats(pkg, k < 32 ? ~(1u << k) : ~0u);
            split_noted(host_oat, &noted, k);
            if (split_host) {
                verified_done(split_host);
                code_done(split_host);
                if (split_rc == 0 && gms_own_package(pkg)) {
                    char *found = verified_file(split_host);
                    keep_gms_verified(found, P.split_hosts[k], rules);
                    free(found);
                }
            }
            {
                char *more = mg_sprintf("%s:%s", on_loader, location);
                free(on_loader);
                on_loader = more;
            }
            free(file); free(guest); free(location); free(split_oat); free(split_ctx); free(split_host);
            aot_files_free(&split_files);
        }
        if (tried) {
            mg_info("art: %d of the app's %d splits with code compiled ahead of time in %.1f s", compiled, tried, (double)(mg_time_monotonic_ns() - ts) / 1e9);
            {
                size_t n = strlen(said);
                if (n < said_size) snprintf(said + n, said_size - n, "; %d of %d splits", compiled, tried);
            }
        }
        {
            /* (Where not every split was compiled, one's vdex may be another APK's: nothing said of them.) */
            char *line;
            free(verifier_said);
            verifier_said = verifier_words(rules, verified_sum, compiled && compiled == tried ? splits_sum(pkg, false) : 0);
            line = mg_sprintf("%s: %s%s%s\n", stamp, said, verifier_said, first_part);
            mg_file_write_all(stamp_path, line, strlen(line));
            free(line);
        }
        mg_path_remove(now_path, NULL);
        free(now_path);
        free(noted);
        free(on_loader);
    }
    /* (Once nothing here needs the last framework's any more: no other app's code may be of that.) */
    if (aot && !(keeps && result == MEGLER_COMPILED && mg_aot_facts_keep(facts, aot, pkg))) mg_aot_facts_drop(aot, pkg);
    mg_aot_watch_end();
    /* The boot image's addresses, given up by dex2oat's runtime, held again for the app's. */
    mg_mmap_hold_for_art_again();
out:
    free(loc); free(host_apk); free(oat); free(host_oat); free(stamp_path); free(stamp); free(ctx); free(boot_oat);
    free(oat_arg); free(apk_arg); free(loc_arg); free(before); free(profile); free(profile_guest); free(profile_host);
    free(cut_path); free(swap_guest); free(swap_host); free(verifier_said); free(facts); free(aot);
    aot_files_free(&files);
    return result;
}


/*
 * Google Play services' code compiled ahead of time once for every app. In an app's process GmsCore runs from
 * /system/priv-app/GmsCore (its APK and splits, the shared folder's copies: mg_java.c, mount_apk), and ART had no compiled
 * code of it: every class of it the app's process used was verified as it was first used, every start -- TikTok Lite's
 * log said 461 verifications of 100 ms or more in its first two and a half minutes, 281 s in all (0.1.0.929), on threads
 * beside the app's. The first app compiled out of sight after an install or update (megler_compile_ahead_only) compiles
 * them, quickened (verified, the DEX made faster to interpret; the JIT compiles what runs often), into
 * <shared>/aot/gms-<id>/oat/arm, <id> naming the APKs' DEX files, the boot image and the framework (boot.id): every
 * app's start mounts that as /system/priv-app/GmsCore/oat, where ART takes an APK's odex from (mg_artvm_gms_mount).
 * Compiled against Megler's framework as the class loader's parent, as an app's base is. Twice tried at most for one
 * <id> (a process ended during it, or dex2oat failed), then left; the folders of other ids go once one is compiled.
 */

void mg_artvm_note_gsf(const char *host_apk)
{
    free(g_gsf_apk);
    g_gsf_apk = host_apk && host_apk[0] ? mg_strdup(host_apk) : NULL;
}

void mg_artvm_note_gms(const char *host_apk, const char *splits_dir)
{
    free(g_gms_apk);
    free(g_gms_splits_dir);
    g_gms_apk = host_apk && host_apk[0] ? mg_strdup(host_apk) : NULL;
    g_gms_splits_dir = splits_dir && splits_dir[0] ? mg_strdup(splits_dir) : NULL;
}

/* A split's name as mount_gms_splits makes its guest path, /system/priv-app/GmsCore/split_<name>.apk: from its file's name. */
static void gms_split_name(const char *path, char *name, size_t cap)
{
    const char *slash = strrchr(path, '/'), *back = strrchr(path, '\\');
    const char *file = back && (!slash || back > slash) ? back + 1 : slash ? slash + 1 : path;
    size_t len;
    if (!strncmp(file, "split_", 6)) file += 6;
    mg_strlcpy(name, file, cap);
    len = strlen(name);
    if (len > 4 && !strcmp(name + len - 4, ".apk")) name[len - 4] = 0;
}

/* The root's boot image and framework, by content (framework/arm/boot.id, tools/android9-art-image.sh); 0: it does not say. */
static u64 image_id(void)
{
    char *path = mg_sprintf("%s/framework/arm/boot.id", P.root);
    size_t size = 0;
    u8 *id = mg_file_read_all(path, &size);
    const u64 h = id ? fnv64(0xcbf29ce484222325ull, id, size) : 0;
    free(id);
    free(path);
    return h;
}

/* The folder of Google Play services' compiled code for these APKs, boot image and framework; NULL where none is had. */
static char *gms_oat_dir(void)
{
    char *aot, **paths = NULL, *dir;
    u64 h, one;
    int n, i;
    if (!g_gms_apk || !P.root || !(aot = aot_folder())) return NULL;
    h = image_id();
    one = h ? apk_dex_id(g_gms_apk) : 0;
    if (!one) {
        free(aot);
        return NULL;
    }
    h = fnv64(h, &one, sizeof(one));
    n = g_gms_splits_dir ? mg_apk_list_splits(g_gms_splits_dir, &paths) : 0;
    for (i = 0; i < n; i++) {
        char name[96];
        gms_split_name(paths[i], name, sizeof(name));
        one = apk_dex_id(paths[i]);
        h = fnv64(h, name, strlen(name));
        h = fnv64(h, &one, sizeof(one));
    }
    mg_apk_free_list(paths, n);
    if (g_gsf_apk) {
        one = apk_dex_id(g_gsf_apk);
        h = fnv64(h, "gsf", 3);
        h = fnv64(h, &one, sizeof(one));
    }
    dir = mg_sprintf("%s/gms-%016llx", aot, (unsigned long long)h);
    free(aot);
    return dir;
}

/*
 * Made with Megler's package already for the APKs it brings itself (tools/android9-art-ready.sh): the same files by the same
 * names -- each names what it is of, by content -- in the Android root's folder ready. An app has the code from its first
 * start on, and the phone compiles it only for other APKs: once Google Play services has updated itself.
 */
static char *ready_path(const char *path)
{
    const char *slash = strrchr(path, '/');
    return mg_sprintf("%s/ready/%s", P.root, slash ? slash + 1 : path);
}

/* The folder that has the code whole: the root's, or `dir` (gms_oat_dir); NULL: neither. */
static char *gms_done_dir(const char *dir)
{
    char *found = ready_path(dir);
    int i;
    for (i = 0; i < 2; i++) {
        char *done = mg_sprintf("%s/done", found);
        mg_stat st;
        const bool whole = mg_path_stat(done, &st, NULL);
        free(done);
        if (whole) return found;
        free(found);
        found = i ? NULL : mg_strdup(dir);
    }
    return NULL;
}

static char *g_gms_image;                   /* their image of classes, to be brought into memory after the app's own (create_vm) */

void mg_artvm_gms_mount(void)
{
    char *dir = gms_oat_dir(), *done = dir ? gms_done_dir(dir) : NULL;
    if (done) {
        char *oat = mg_sprintf("%s/oat", done), *gsf = mg_sprintf("%s/gsf/oat", done);
        mg_stat st;
        mg_fs_mount("/system/priv-app/GmsCore/oat", oat);
        /*
         * Their classes ready made too, in an image beside the code (as an app's own are, APP_IMAGE_WANTED): Play Store's, Telegram's and Spotify's processes make some 3,000
         * of theirs up to their first frame and 20,000 in 45 s, their boot work's with them, some 0.18 ms each on the BlackBerry Leap; 100 and 1,500 with it. ART opens an
         * image it finds beside the code; one that cannot be where it was made for, or is not wanted, is hidden from it.
         */
        {
            char *code = mg_sprintf("%s/arm/GmsCore.odex", oat), *image = mg_sprintf("%s/arm/GmsCore.art", oat);
            if (mg_path_stat(image, &st, NULL) &&
                (!APP_IMAGE_WANTED() || mg_flag("art-no-gms-image") || !mg_mmap_art_gms(code, "/system/priv-app/GmsCore/oat/arm/GmsCore.odex"))) {
                char *none = mg_sprintf("%s/none", done);
                mg_fs_mount("/system/priv-app/GmsCore/oat/arm/GmsCore.art", none);
                free(none);
            } else if (mg_path_stat(image, &st, NULL)) {
                free(g_gms_image);
                g_gms_image = mg_strdup(image);
            }
            free(image);
            free(code);
        }
        if (g_gsf_apk && mg_path_stat(gsf, &st, NULL)) mg_fs_mount("/system/priv-app/GoogleServicesFramework/oat", gsf);
        mg_info("art: Google Play services' code compiled ahead of time is taken from %s", oat);
        free(gsf);
        free(oat);
    }
    free(done);
    free(dir);
}

/*
 * The other ids' folders, once one is compiled: older Google Play services, or another boot image or framework. With `image`
 * (where an app's is the root's, and nothing was compiled) those of another boot image or framework alone, as `done` says: one
 * of this image may be the code of other apps', which run with other services (Google's or microG's).
 */
struct gms_old {
    const char *aot, *keep, *image;
};

/* A folder's files and folders taken away, and then the folder (the depth of a gms-<id> folder's: two). */
static MG_HOSTCB void remove_one(const char *name, bool is_dir, void *user);

static void remove_tree(const char *path)
{
    mg_path_list(path, remove_one, (void *)path, NULL);
    mg_path_rmdir(path, NULL);
}

static MG_HOSTCB void remove_one(const char *name, bool is_dir, void *user)
{
    char *path = mg_sprintf("%s/%s", (const char *)user, name);
    if (is_dir) remove_tree(path);
    else mg_path_remove(path, NULL);
    free(path);
}

static MG_HOSTCB void gms_old_one(const char *name, bool is_dir, void *user)
{
    struct gms_old *o = (struct gms_old *)user;
    char *path;
    if (!is_dir || strncmp(name, "gms-", 4) || !strcmp(name, o->keep)) return;
    path = mg_sprintf("%s/%s", o->aot, name);
    if (o->image) {
        char *done = mg_sprintf("%s/done", path);
        size_t size = 0;
        u8 *text = mg_file_read_all(done, &size);
        const bool other = !text || !has_text((const char *)text, size, o->image);
        free(text);
        free(done);
        if (!other) {
            free(path);
            return;
        }
    }
    remove_tree(path);
    mg_info("art: Google Play services' compiled code for other APKs, or another boot image or framework, removed (%s)", name);
    free(path);
}

/* The work compile_gms has before it (mg_aot_work); 0 where it has none: compiled already, tried twice, or no such APKs. */
static u64 gms_work(void)
{
    static const char quicken[] = "--compiler-filter=quicken";
    char *dir = mg_compile_shared() ? gms_oat_dir() : NULL, *done, *tries, **paths = NULL;
    u8 *text;
    size_t size = 0;
    u64 work = 0;
    int n, i;
    if (!dir) return 0;
    done = gms_done_dir(dir);
    tries = mg_sprintf("%s/tries", dir);
    text = mg_file_read_all(tries, &size);
    if (!done && !(text && size && atoi((const char *)text) >= 2)) {
        /* (By its own profile at the first try, where the phone has the memory: gms_one.) */
        mg_aot_plan plan;
        char said[320];
        size_t profile_size = 0;
        u64 dex_bytes = 0, id = 0;
        u8 *profile = NULL;
        mg_aot_plan_here(&plan, said, sizeof(said));
        if (plan.together && !(text && size && atoi((const char *)text) >= 1)) profile = app_profile(g_gms_apk, true, &profile_size, &dex_bytes, &id);
        work = mg_aot_work(dex_bytes ? dex_bytes : apk_dex_bytes(g_gms_apk), profile ? "--compiler-filter=speed-profile" : quicken);
        free(profile);
        n = g_gms_splits_dir ? mg_apk_list_splits(g_gms_splits_dir, &paths) : 0;
        for (i = 0; i < n; i++) work += mg_aot_work(apk_dex_bytes(paths[i]), quicken);
        mg_apk_free_list(paths, n);
        if (g_gsf_apk) work += mg_aot_work(apk_dex_bytes(g_gsf_apk), quicken);
    }
    free(text);
    free(tries);
    free(done);
    free(dir);
    return work;
}

/*
 * What the verifier found of an APK of Google Play services' (mg_aot.h), kept for the next compile of the same APK: each is
 * compiled as an app of its own, in a package whose files no other can read, and as every app has it (compile_gms), and
 * both again after an update of Megler's. <shared>/aot/verified-<the rules>-<the APK's DEX files' id>.vdex; NULL: no place.
 */
static char *gms_verified_path(const char *host_apk, const char *rules)
{
    char *aot = rules[0] ? aot_folder() : NULL, *path = NULL;
    const u64 dex = aot ? apk_dex_id(host_apk) : 0;
    if (dex) path = mg_sprintf("%s/verified-%s-%016llx.vdex", aot, rules, (unsigned long long)dex);
    free(aot);
    return path;
}

/* The file of any APK's brought with Megler's package (ready_path), whole; NULL: none. */
static char *ready_verified(const char *host_apk, const char *rules)
{
    char *kept = gms_verified_path(host_apk, rules), *ready = kept ? ready_path(kept) : NULL;
    free(kept);
    if (ready && !mg_aot_vdex_kept(ready)) {
        free(ready);
        ready = NULL;
    }
    return ready;
}

/* That, or the one kept here; NULL: neither. */
static char *gms_verified_had(const char *host_apk, const char *rules)
{
    char *had = ready_verified(host_apk, rules);
    if (!had && (had = gms_verified_path(host_apk, rules)) != NULL && !mg_aot_vdex_kept(had)) {
        free(had);
        had = NULL;
    }
    return had;
}

/* An app of Google Play services', whose code every app has. */
static bool gms_own_package(const char *pkg)
{
    return pkg && (!strcmp(pkg, "com.google.android.gms") || !strcmp(pkg, "com.google.android.gsf"));
}

/* Files kept by an earlier Megler's rules, which nothing takes any more. */
struct gms_rules {
    const char *aot, *rules;
};

static MG_HOSTCB void gms_other_rules_one(const char *name, bool is_dir, void *user)
{
    const struct gms_rules *r = (const struct gms_rules *)user;
    const size_t n = strlen(r->rules);
    char *path;
    if (is_dir || strncmp(name, "verified-", 9) || (!strncmp(name + 9, r->rules, n) && name[9 + n] == '-')) return;
    path = mg_sprintf("%s/%s", r->aot, name);
    mg_path_remove(path, NULL);
    free(path);
}

/* The vdex at `host_vdex`, just written for `host_apk`, kept so. (The folder is the shell's to make before it asks for a
   compile, player/PlayService.cpp; a run with no shell, by the flag art-compile-only, may be the first to need it.) */
static void keep_gms_verified(const char *host_vdex, const char *host_apk, const char *rules)
{
    char *path = gms_verified_path(host_apk, rules), *aot = path ? aot_folder() : NULL, *ready = path ? ready_verified(host_apk, rules) : NULL;
    if (aot) {
        struct gms_rules r = { aot, rules };
        /* (Not beside the root's own.) */
        if (!ready && !(mg_path_mkdirs(aot) && mg_aot_vdex_keep(host_vdex, path)))
            mg_warn("art: what the verifier found of Google Play services' classes could not be kept for their code in every app (%s)", path);
        mg_path_list(aot, gms_other_rules_one, &r, NULL);
    }
    free(ready);
    free(aot);
    free(path);
}

/* The ones kept of APKs that are Google Play services' no more, or by other rules, taken away: all but `keep`. */
struct gms_verified {
    const char *aot;
    char **keep;
    int n;
};

static MG_HOSTCB void gms_verified_old_one(const char *name, bool is_dir, void *user)
{
    const struct gms_verified *g = (const struct gms_verified *)user;
    char *path;
    int i;
    if (is_dir || strncmp(name, "verified-", 9)) return;
    path = mg_sprintf("%s/%s", g->aot, name);
    for (i = 0; i < g->n && strcmp(g->keep[i], path); i++) { }
    if (i == g->n) mg_path_remove(path, NULL);
    free(path);
}

/*
 * One of their APKs compiled for every app: `host_apk`, which dex2oat reads as `dex_file` and apps have at `location`, into
 * `oat` (guest paths); what the verifier found of it before taken where `take`, and what it finds kept. 1 where it went.
 *
 * GmsCore by its own profile (app_profile): its 108 MB of DEX are far too much to compile, and none of it was: all of its code
 * was interpreted in every app that uses it, and the JIT compiled what ran most of it anew at each start -- a seventh of the
 * processor time of Telegram's first ten seconds on the HP Elite x3 (996, the flag cpu-profile), beside the app's own start.
 * Its build says which methods are worth it: 15021 of 950,000 (26.41.31). The code is in Megler's package (tools/
 * android9-art-ready.sh); for a GmsCore that has updated itself the phone makes it, where it has the memory to verify the
 * DEX files together (mg_aot.h) and at the first try -- else none, as before.
 */
static int gms_one(mg_lib *lib, mg_addr entry, const char *host_apk, const char *dex_file, const char *location, const char *oat, const char *ctx,
                   const char *filter, const char *boot_option, const char *locations_option, const mg_aot_plan *plan, bool take, u32 image)
{
    static int number;
    const char *rules = verifier_rules(lib);
    char *kept = take ? gms_verified_had(host_apk, rules) : NULL, *host_oat, *profile_guest = NULL, *profile_host = NULL;
    aot_files files = { 0 };
    size_t profile_size = 0;
    u64 dex_bytes = 0, id = 0;
    u8 *profile = plan->together && take ? app_profile(host_apk, true, &profile_size, &dex_bytes, &id) : NULL;
    i32 rc;
    if (kept) {
        files.verified = mg_sprintf("/data/megler-aot/verified-%d.vdex", ++number);
        mg_fs_mount(files.verified, kept);
    }
    if (profile) {
        profile_guest = beside_oat(oat, "prof");
        profile_host = mg_fs_host_path(profile_guest);
        if (!profile_host || !mg_file_write_all(profile_host, profile, profile_size)) {
            free(profile_guest);
            profile_guest = NULL;
        }
        free(profile);
    }
    if (profile_guest) {
        filter = "--compiler-filter=speed-profile";
        files.image = image;
        if (mg_ld_sym(lib, "gMeglerDex2oatTakesRan")) {
            char *ran = brought_path(id, "ran");
            if (ran) {
                files.ran = mg_sprintf("/data/megler-aot/ran-%d", ++number);
                mg_fs_mount(files.ran, ran);
            }
            free(ran);
        }
        mg_info("art: %s is compiled by its own profile (%u bytes)%s%s", location, (unsigned)profile_size, image ? ", its classes in an image" : "",
                files.ran ? ", what runs of it in apps' processes laid first" : "");
    }
    dex2oat_begins(lib, mg_aot_work(apk_dex_bytes(host_apk), filter));
    rc = dex2oat_one(entry, dex_file, location, oat, ctx, NULL, profile_guest, filter, boot_option, locations_option, false, plan, -1, &files);
    if (profile_host) mg_path_remove(profile_host, NULL);
    free(profile_guest);
    free(profile_host);
    if (rc == 0 && (host_oat = mg_fs_host_path(oat)) != NULL) {
        char *vdex = beside_oat(host_oat, "vdex");
        keep_gms_verified(vdex, host_apk, rules);
        free(vdex);
        free(host_oat);
    }
    free(kept);
    aot_files_free(&files);
    return rc == 0;
}

/* compile_gms's count of tries as it was before the one under way: its file (NULL: none under way) and the number. */
static char *volatile g_gms_tries;
static int g_gms_tries_before;

/* The compile here is ended by Megler or the app's user, not by itself (megler_compile_left): that try is not counted. */
void mg_artvm_compile_left(void)
{
    char line[16];
    if (!g_gms_tries) return;
    snprintf(line, sizeof(line), "%d", g_gms_tries_before);
    mg_file_write_all(g_gms_tries, line, strlen(line));
}

static void compile_gms(const char *boot_option, const char *locations_option, char *said, size_t said_size)
{
    static const char filter[] = "--compiler-filter=quicken";
    char *dir = mg_compile_shared() ? gms_oat_dir() : NULL, *had = dir ? gms_done_dir(dir) : NULL, *done = NULL, *tries_path = NULL, *arm = NULL, **paths = NULL, *ctx = NULL, *keep[34];
    mg_lib *lib;
    mg_addr entry;
    u8 *tries_text = NULL;
    size_t tries_size = 0, n_said;
    int tries = 0, n = 0, i, made = 0, tried = 0, nkeep = 0;
    mg_aot_plan plan;
    char plan_said[320];
    u64 t0 = mg_time_monotonic_ns();
    if (!dir) return;
    if (had) {
        /* (The root's own: what an earlier Megler compiled for its image has no use any more.) */
        if (strcmp(had, dir)) {
            char *aot = aot_folder(), image[24];
            struct gms_old o = { aot, "", image };
            snprintf(image, sizeof(image), "image %016llx", (unsigned long long)image_id());
            if (aot) mg_path_list(aot, gms_old_one, &o, NULL);
            free(aot);
        }
        goto out;
    }
    done = mg_sprintf("%s/done", dir);
    tries_path = mg_sprintf("%s/tries", dir);
    tries_text = mg_file_read_all(tries_path, &tries_size);
    if (tries_text && tries_size) tries = atoi((const char *)tries_text);
    if (tries >= 2) {
        mg_warn("art: Google Play services' code was not compiled ahead of time in 2 tries for these APKs: left to run as it is");
        goto out;
    }
    arm = mg_sprintf("%s/oat/arm", dir);
    if (!mg_path_mkdirs(arm)) goto out;
    if (!(lib = mg_ld_load_runtime("libdex2oat.so")) || !mg_ld_init(lib) || !(entry = (mg_addr)mg_ld_sym(lib, "MeglerDex2oatInProcess"))) goto out;
    vdex_room(lib);
    /* (Megler's framework as the class loader's parent, as for an app's base: GmsCore's classes extend its.) */
    ctx = mg_strdup("--class-loader-context=PCL[];PCL[");
    for (i = 0; i < P.npaths; i++) {
        char *c = mg_sprintf("%s%s%s", ctx, i ? ":" : "", P.paths[i]);
        free(ctx);
        ctx = c;
    }
    {
        char *c = mg_sprintf("%s]", ctx);
        free(ctx);
        ctx = c;
    }
    {
        char line[16];
        snprintf(line, sizeof(line), "%d", tries + 1);
        mg_file_write_all(tries_path, line, strlen(line));
        g_gms_tries_before = tries;
        g_gms_tries = tries_path;
    }
    mg_fs_mount("/data/megler-aot-gms", dir);
    mg_fs_mount("/data/megler-aot/GmsCore.apk", g_gms_apk);
    mg_info("art: Google Play services' code is compiled ahead of time now, once for every app (%s)", dir);
    /* (dex2oat's threads and heap by the phone's memory, as for an app's; no swap file: quickened it compiles no code, by its profile little of it.) */
    mg_aot_plan_here(&plan, plan_said, sizeof(plan_said));
    plan.swap = false;
    mg_info("art: dex2oat by %s", plan_said);
    /* (The app itself was compiled already: this is all there is to do.) */
    if (mg_aot_progress() < 0) mg_aot_progress_plan(gms_work());
    mg_aot_watch_begin("Google Play services");
    /* (What the verifier found of these APKs before is taken at the first try alone: whatever ended it, the second goes without.) */
    tried++;
    made += gms_one(lib, entry, g_gms_apk, "/data/megler-aot/GmsCore.apk", "/system/priv-app/GmsCore/GmsCore.apk",
                    "/data/megler-aot-gms/oat/arm/GmsCore.odex", ctx, filter, boot_option, locations_option, &plan, tries == 0,
                    APP_IMAGE_WANTED() && !mg_flag("art-no-gms-image") ? GMS_IMAGE_AT : 0);
    if ((keep[nkeep] = gms_verified_path(g_gms_apk, verifier_rules(lib))) != NULL) nkeep++;
    n = g_gms_splits_dir ? mg_apk_list_splits(g_gms_splits_dir, &paths) : 0;
    for (i = 0; i < n; i++) {
        char name[96], *guest, *location, *oat;
        if (!apk_has_dex(paths[i])) continue;
        gms_split_name(paths[i], name, sizeof(name));
        guest = mg_sprintf("/data/megler-aot/gms_split_%s.apk", name);
        location = mg_sprintf("/system/priv-app/GmsCore/split_%s.apk", name);
        oat = mg_sprintf("/data/megler-aot-gms/oat/arm/split_%s.odex", name);
        mg_fs_mount(guest, paths[i]);
        tried++;
        made += gms_one(lib, entry, paths[i], guest, location, oat, ctx, filter, boot_option, locations_option, &plan, tries == 0, 0);
        if (nkeep < (int)MG_COUNT(keep) - 1 && (keep[nkeep] = gms_verified_path(paths[i], verifier_rules(lib))) != NULL) nkeep++;
        free(guest);
        free(location);
        free(oat);
    }
    mg_apk_free_list(paths, n);
    /* (And Google Services Framework's, beside its APK at /system/priv-app/GoogleServicesFramework.) */
    if (g_gsf_apk && apk_has_dex(g_gsf_apk)) {
        char *gsf = mg_sprintf("%s/gsf/oat/arm", dir);
        if (mg_path_mkdirs(gsf)) {
            mg_fs_mount("/data/megler-aot/GoogleServicesFramework.apk", g_gsf_apk);
            tried++;
            made += gms_one(lib, entry, g_gsf_apk, "/data/megler-aot/GoogleServicesFramework.apk",
                            "/system/priv-app/GoogleServicesFramework/GoogleServicesFramework.apk",
                            "/data/megler-aot-gms/gsf/oat/arm/GoogleServicesFramework.odex", ctx, filter, boot_option, locations_option, &plan, tries == 0, 0);
            if ((keep[nkeep] = gms_verified_path(g_gsf_apk, verifier_rules(lib))) != NULL) nkeep++;
        }
        free(gsf);
    }
    {
        char *line = mg_sprintf("%d of %d APKs of Google Play services compiled in %.1f s\n", made, tried, (double)(mg_time_monotonic_ns() - t0) / 1e9);
        mg_info("art: %.*s", (int)strlen(line) - 1, line);
        if (made) {
            const char *slash = strrchr(dir, '/');
            struct gms_old o;
            struct gms_verified v;
            char *aot = mg_sprintf("%.*s", (int)(slash - dir), dir), *text = mg_sprintf("%simage %016llx\n", line, (unsigned long long)image_id());
            g_gms_tries = NULL;
            mg_file_write_all(done, text, strlen(text));
            free(text);
            o.aot = aot;
            o.keep = slash + 1;
            o.image = NULL;
            mg_path_list(aot, gms_old_one, &o, NULL);
            v.aot = aot;
            v.keep = keep;
            v.n = nkeep;
            mg_path_list(aot, gms_verified_old_one, &v, NULL);
            free(aot);
        }
        n_said = strlen(said);
        if (n_said < said_size) snprintf(said + n_said, said_size - n_said, "; Google Play services: %d of %d APKs", made, tried);
        free(line);
    }
    mg_aot_watch_end();
    /* The boot image's addresses, given up by dex2oat's runtime, held again (as after compile_app). */
    mg_mmap_hold_for_art_again();
out:
    g_gms_tries = NULL;
    while (nkeep) free(keep[--nkeep]);
    free(had);
    free(dir);
    free(done);
    free(tries_path);
    free(tries_text);
    free(arm);
    free(ctx);
}

bool mg_artvm_prepare(const char *root)
{
    if (P.routed) return true;
    P.routed = true;
    P.root = mg_strdup(root);
    /* libopenjdkjvm.so is ART's own then, not the system library whose JVM_* Megler's runtime answers. */
    mg_bionic_set_art_runtime(true);
    mg_info("art: Android's own runtime (ART) is to run the app's Java (the flag art), started when first needed");
    return true;
}

void mg_artvm_note_split(const char *host_path, const char *name)
{
    if (!host_path || !name || P.nsplits >= (int)MG_COUNT(P.split_hosts)) return;
    P.split_hosts[P.nsplits] = mg_strdup(host_path);
    P.split_names[P.nsplits] = mg_strdup(name);
    P.nsplits++;
}

bool mg_artvm_add_apk(const char *host_path)
{
    /* The app's APK and splits: loaded by the app's own PathClassLoader (AppRunner's), as on Android, not the system's. */
    if (P.app) {
        if (!P.apk) P.apk = mg_strdup(host_path);
        return true;
    }
    return mg_artvm_add_path(host_path);
}

/*
 * The framework's classes ready made, as an app's own are (APP_IMAGE_WANTED): "....art" beside the odex of a DEX file of Megler's framework, where the root has one
 * (tools/android9-art-image.sh, MEGLER_FRAMEWORK_CLASSES). ART looks for it there itself as it opens the odex, for the system class loader. An app of the platform's
 * own goes without: some of its classes are Android's own under a name the framework has a stand-in of (mg_artvm_fill_standins), and one in the image would be found first.
 * The flag art-no-framework-image leaves them out.
 */
static struct { char *guest, *host; } g_framework_image[4];
static int g_nframework_images;

static void framework_images_mount(void)
{
    int i;
    if (P.fill_standins || !APP_IMAGE_WANTED() || mg_flag("art-no-framework-image")) return;
    for (i = 0; i < g_nframework_images; i++) mg_fs_mount_host_file(g_framework_image[i].guest, g_framework_image[i].host);
    if (g_nframework_images) mg_info("art: classes of the framework's ready made, in %d image%s", g_nframework_images, g_nframework_images == 1 ? "" : "s");
}

bool mg_artvm_add_path(const char *host_path)
{
    mg_stat st;
    const char *dot = strrchr(host_path, '.');
    char *guest;
    if (!mg_path_stat(host_path, &st, NULL) || st.is_dir) return false;
    if (A.on) {
        mg_warn("art: %s comes after ART started: not on its class path yet", host_path);
        return false;
    }
    /*
     * Each seen by ART under a path of its own (the driver's are host paths): /system/megler-art/<its file's name>, or
     * <n>-<name> where the name is taken. And its code compiled ahead of time where the root has it beside the file, as
     * Android has an odex (tools/android9-art-image.sh: <folder>/oat/arm/<name>.odex and .vdex, compiled for that same
     * path): mounted where ART looks for it, /system/megler-art/oat/arm/.
     */
    {
        const char *slash = strrchr(host_path, '/'), *base = slash ? slash + 1 : host_path;
        const char *bslash = strrchr(base, '\\');
        int i;
        bool taken = false;
        if (bslash) base = bslash + 1;
        guest = mg_sprintf("/system/megler-art/%s", base);
        for (i = 0; i < P.npaths && !taken; i++) taken = !strcmp(P.paths[i], guest);
        if (taken || !dot || strlen(dot) > 5) {
            free(guest);
            guest = mg_sprintf("/system/megler-art/%d%s", P.npaths, dot && strlen(dot) <= 5 ? dot : ".apk");
        } else {
            char *stem = mg_strdup(base), *folder = mg_strdup(host_path), *e;
            const char *kinds[] = {"odex", "vdex"};
            stem[strlen(stem) - strlen(dot)] = 0;
            folder[base - host_path] = 0;
            for (i = 0; i < 2; i++) {
                char *host = mg_sprintf("%soat/arm/%s.%s", folder, stem, kinds[i]);
                if (mg_path_stat(host, &st, NULL) && !st.is_dir) {
                    e = mg_sprintf("/system/megler-art/oat/arm/%s.%s", stem, kinds[i]);
                    mg_fs_mount_host_file(e, host);
                    if (i == 0) mg_info("art: %s compiled ahead of time (%s)", base, e);
                    free(e);
                }
                free(host);
            }
            {
                char *image = mg_sprintf("%soat/arm/%s.art", folder, stem);
                if (g_nframework_images < (int)MG_COUNT(g_framework_image) && mg_path_stat(image, &st, NULL) && !st.is_dir) {
                    g_framework_image[g_nframework_images].host = image;
                    g_framework_image[g_nframework_images++].guest = mg_sprintf("/system/megler-art/oat/arm/%s.art", stem);
                } else {
                    free(image);
                }
            }
            free(stem);
            free(folder);
        }
    }
    mg_fs_mount_host_file(guest, host_path);
    P.paths = (char **)realloc(P.paths, sizeof(char *) * (size_t)(P.npaths + 1));
    P.paths[P.npaths++] = guest;
    return true;
}

void mg_artvm_app_follows(void) { P.app = true; }

void mg_artvm_fill_standins(void) { P.fill_standins = true; }

/*
 * For an app of the platform's own (mg_artvm_fill_standins): ART's class path lookups give the name of one of Megler's
 * generated stand-ins -- an interface with no method, an abstract class with no instance field (core/framework/gen-src) --
 * to Android 9's whole definition in a later file of the class path (platform-framework*.dex), as Megler's own runtime does
 * (mg_dvm_fill_empty_interfaces). libart's MeglerFillStandIns (tools/android9-art/patch-art.py, "fillstandinsfind"); `lib`
 * is libart, or libdex2oat, which needs it, for such an app's compile (compile_app).
 */
static void fill_standins_to_art(mg_lib *lib)
{
    int *fill;
    if (!P.fill_standins) return;
    fill = (int *)mg_ld_sym_deep(lib, "MeglerFillStandIns", NULL);
    if (fill) {
        *fill = 1;
        mg_info("art: an app of the platform's own: Megler's empty stand-ins of the platform's interfaces and classes give their "
                "names to Android 9's own (IOverlayManager, IConnectivityManager...)");
    } else {
        mg_warn("art: an app of the platform's own, and this ART takes Megler's empty stand-ins of the platform's interfaces for "
                "Android 9's (no MeglerFillStandIns: tools/android9-art/patch-art.py, \"fillstandinsfind\"): its calls through "
                "them end in NoSuchMethodError");
    }
}

/*
 * A shared library of the app's (org.apache.http.legacy, android.test.base): on the app's own class loader, ahead of its
 * APK, as Android's package manager puts it (the framework's megler.AppRunner asks for them: Native.appLibraryPaths), not
 * on the framework's class path -- the library's classes are the app's loader's.
 */

bool mg_artvm_add_app_library(const char *host_path)
{
    static int n;
    mg_stat st;
    const char *dot = strrchr(host_path, '.');
    char *guest, *joined;
    if (!mg_path_stat(host_path, &st, NULL) || st.is_dir) return false;
    guest = mg_sprintf("/system/megler-art/library-%d%s", n++, dot && strlen(dot) <= 5 ? dot : ".dex");
    mg_fs_mount_host_file(guest, host_path);
    joined = g_app_libraries ? mg_sprintf("%s:%s", g_app_libraries, guest) : mg_strdup(guest);
    free(g_app_libraries);
    {
        char *hosts = g_app_library_hosts ? mg_sprintf("%s\n%s", g_app_library_hosts, host_path) : mg_strdup(host_path);
        free(g_app_library_hosts);
        g_app_library_hosts = hosts;
    }
    free(guest);
    g_app_libraries = joined;
    return true;
}

const char *mg_artvm_app_libraries(void) { return g_app_libraries; }

/*
 * The app's string constants given to its code as others (mg_dvm_string_swap_add: the flag string-swap-<old>=<new>, a
 * compatibility profile's), told to ART's class linker before the runtime is made: libart's MeglerStringSwapAdd
 * (tools/android9-art/patch-art.py, "swaphelpers"), which gives one wherever a DEX file's string becomes an object -- the
 * interpreter's const-string, compiled code's .bss entries and runtime calls, the JIT's compile -- and calls
 * MeglerStringSwapped the first time each is given, for the log. Never in dex2oat (compile_app): the code it compiles for
 * an app holds none of the app's strings ("stringbss"), so the oat is the same with the flag or without.
 */
bool mg_dvm_string_swap_at(int i, const char **from, const char **to, const char **why);
typedef int (*f_i_ss)(const char *, const char *);
static int g_art_swap_of[4];  /* by ART's index: Megler's */

static void art_string_swapped(int i, const char *location)
{
    const char *from, *to, *why;
    if (i >= 0 && i < (int)MG_COUNT(g_art_swap_of) && mg_dvm_string_swap_at(g_art_swap_of[i], &from, &to, &why))
        mg_info("strings: a string %s names was given as \"%s\": \"%s\" of %s (ART; said once)", why, to, from, location ? location : "?");
}

static void string_swaps_to_art(mg_lib *art)
{
    const char *from, *to, *why;
    void **said = (void **)mg_ld_sym(art, "MeglerStringSwapped");
    mg_addr add = (mg_addr)mg_ld_sym(art, "MeglerStringSwapAdd");
    int i;
    for (i = 0; mg_dvm_string_swap_at(i, &from, &to, &why); i++) {
        int at;
        if (!add || !said) {
            mg_warn("strings: this ART gives no string constant as another (no MeglerStringSwapAdd: tools/android9-art/patch-art.py, "
                    "\"stringswap\"): \"%s\" stays itself (%s)", from, why);
            continue;
        }
        *said = entry((void *)art_string_swapped);
        at = MG_GFN(f_i_ss, add)(from, to);
        if (at >= 0 && at < (int)MG_COUNT(g_art_swap_of)) g_art_swap_of[at] = i;
        else mg_warn("strings: ART took no more strings to give as others: \"%s\" stays itself (%s)", from, why);
    }
}

typedef struct { const char *option; void *extra; } jvm_option;
typedef struct { i32 version, n; jvm_option *options; u8 ignore_unrecognized; } jvm_init_args;

/* (ART looks for the part in a class's descriptor, com/netease/nis: a flag is a file's name, so it has dots.) */
static void jnitrace_flag(const char *rest, void *user)
{
    char *p = (char *)user;
    snprintf(p, 160, "-Xjnitrace:%s", rest);
    while ((p = strchr(p, '.')) != NULL) *p = '/';
}

static void verbose_flag(const char *rest, void *user) { snprintf((char *)user, 40, "-verbose:%s", rest); }
static void large_kb_flag(const char *rest, void *user)
{
    const int n = atoi(rest);
    if (n >= 12 && n <= 4096) *(u32 *)user = (u32)n;
}

static void stacks_flag(const char *rest, void *user)
{
    int *every = (int *)user;
    if (rest[0] >= '1' && rest[0] <= '9') sscanf(rest, "%d-%d", &every[0], &every[1]);
}

/* A library of ART's own folder (`dir`) made the file of its path in Android, /system/lib/<name>, over the root's lib's. */
static MG_HOSTCB void own_lib_mount(const char *name, bool is_dir, void *dir)
{
    char *guest, *host;
    if (is_dir) return;
    guest = mg_sprintf(MG_SYSTEM_LIB_DIR "/%s", name);
    host = mg_sprintf("%s/%s", (const char *)dir, name);
    mg_fs_mount(guest, host);
    free(guest);
    free(host);
}

/*
 * Where the locales' data that libcore has made of ICU's bundles is kept for the app's next start (core/libcore-overlay/libcore/icu/LocaleData.java.members): a folder of the app's code_cache named by ICU's data, by its
 * size and time. Libcore is told of it by a variable of the environment, which it takes out as it reads it. The flag no-kept-locales: none is kept.
 */
static void name_locale_folder(void)
{
    char *data = mg_sprintf("%s/usr/icu/icudt60l.dat", P.root), *guest, *host;
    mg_stat st;
    const bool has = mg_path_stat(data, &st, NULL);
    free(data);
    if (!has || mg_flag("no-kept-locales")) return;
    guest = mg_sprintf("%s/code_cache/megler-locale-%08x", mg_fs_internal_dir(), (unsigned)(st.size * 31u ^ (u64)(st.mtime_ns / 1000000000)));
    host = mg_fs_host_path(guest);
    if (host && mg_path_mkdirs(host)) mg_env_add("MEGLER_LOCALE_DATA", guest);
    free(host);
    free(guest);
}

static bool create_vm(void)
{
    static const char *const boot[] = { "core-oj", "core-libart", "conscrypt", "okhttp", "bouncycastle", "apache-xml" };
    char *lib_dir, *path, *boot_path, *boot_locations, *class_path;
    jvm_option options[64];
    jvm_init_args args;
    mg_lib *art;
    void *create, *vm = NULL, *env = NULL;
    mg_stat st;
    size_t i, at;
    int n = 0, rc;
    P.starting = true;
    mg_fs_mount("/system", P.root);
    /* ART's own libraries in a folder of their own, ahead of the root's lib (which has Megler's stand-in libart.so for its
       runtime): both are the runtime's, never an app's (ld/mg_ld.h) -- as Android's linker keeps the system's namespace,
       /proc/self/maps naming them /system/lib/<name> -- and what they open by name is found there (libdl's open_from). */
    lib_dir = mg_sprintf("%s/lib-art", P.root);
    mg_ld_add_runtime_dir(lib_dir);
    /*
     * And what is opened by such a path is that library's file, not the stand-in's: packers and hooks look a function of ART's up in the file
     * that maps names and add where the library lies. In the stand-in, 180 KB with a dozen functions, dpt-shell found no ClassLinker::DefineClass
     * to hook, the classes' code stayed as it had packed it, and the app ended with a VerifyError (Reezn, megler-reports' 383).
     */
    mg_path_list(lib_dir, own_lib_mount, lib_dir, NULL);
    lib_dir[strlen(lib_dir) - 4] = 0;
    mg_ld_add_runtime_dir(lib_dir);
    free(lib_dir);
    art = mg_ld_load_runtime("libart.so");
    /* ART's fault handler, for the faults of its implicit null and stack-overflow checks that the layer does not repair
       (bionic/mg_libc_misc.c, mg_signal_runtime_fault; tools/android9-art/sigchain.cc). Its handlers are there once the
       runtime's fault manager is made (Runtime::Init); before that it takes no fault. */
    if (art) mg_signal_set_runtime_handler((mg_addr)mg_ld_sym(art, "MeglerHandleFault"));
    if (art) {
        P.art_lo = (mg_addr)mg_ld_lib_base(art);
        P.art_hi = P.art_lo + (mg_addr)mg_ld_lib_span(art);
    }
    if (art) A.set_app_loader = (mg_addr)mg_ld_sym(art, "MeglerSetAppLoader");
    if (art) A.share_code = (mg_addr)mg_ld_sym(art, "MeglerShareCode");
    if (art) A.first_frame = (mg_addr)mg_ld_sym(art, "MeglerFirstFrame");
    if (art) A.may_leave = (mg_addr)mg_ld_sym(art, "MeglerMayLeave");
    if (art) A.leave_wait = (mg_addr)mg_ld_sym(art, "MeglerLeaveWait");
    if (art) A.forget_frames = (mg_addr)mg_ld_sym(art, "MeglerForgetFrames");
    /*
     * A Java thread's stack: STACK_EXTRA_KB more than it asks for, not ART's 1 MB (tools/android9-art/patch-art.py,
     * stackextradef): the 1 MB each held 213 MB of Facebook's 2 GB of addresses on 0.1.0.938. The flag art-stack-1m: 1 MB,
     * as ART has it; art-stack-kb-<N>: N KB.
     */
    if (art) {
        mg_addr set = (mg_addr)mg_ld_sym(art, "MeglerSetNativeStackExtra");
        u32 kb = STACK_EXTRA_KB;
        if (mg_flag("art-stack-1m")) kb = 1024;
        mg_flags_each("art-stack-kb-", stack_kb_flag, &kb);
        if (set) {
            MG_GFN(void (*)(u32), set)(kb << 10);
            if (kb == STACK_EXTRA_KB) g_set_stack_extra = set;
            mg_info("art: a Java thread's stack is what it asks for and %u KB more%s", (unsigned)kb,
                    kb >= 1024 ? "" : "; one the app sized itself, a GL or render thread, 1024 KB more");
        }
    }
    if (art) A.gc_totals = (mg_addr)mg_ld_sym(art, "MeglerGcTotals");
    if (art && sizeof(void *) == 4) H.set = (volatile u32 *)mg_ld_sym(art, "MeglerHeapLimit");
    if (art) A.throwable_loader = (mg_addr)mg_ld_sym(art, "MeglerThrowableLoader");
    if (art) {
        void **enter = (void **)mg_ld_sym(art, "MeglerLibraryScopeEnter"), **leave = (void **)mg_ld_sym(art, "MeglerLibraryScopeLeave");
        if (enter && leave) {
            *enter = entry((void *)library_scope_enter);
            *leave = entry((void *)library_scope_leave);
        }
        /* (By its older name it answers nothing: libraries of ART's built before 2026-12-25.) */
        enter = (void **)mg_ld_sym(art, "MeglerNativeCallBegins");
        if (!enter) enter = (void **)mg_ld_sym(art, "MeglerNativeScopeEnter");
        leave = (void **)mg_ld_sym(art, "MeglerNativeScopeLeave");
        {
            void **refused = (void **)mg_ld_sym(art, "MeglerCallRefused");
            if (refused) *refused = entry((void *)call_refused);
        }
        stubs_set(art);
        {
            void **find = (void **)mg_ld_sym(art, "MeglerFindNative");
            if (find) *find = entry((void *)find_native);
            g_find_hook = find != NULL;
            g_bind_all = mg_flag("art-bind-all");
        }
#if defined(__QNXNTO__)
        {
            void **lend = (void **)mg_ld_sym(art, "MeglerLend");
            if (lend && !mg_flag("no-lending")) *lend = (void *)monitor_waits;
        }
#endif
        A.object_address = (mg_addr)mg_ld_sym(art, "MeglerObjectAddress");
        if (enter && leave && A.object_address) {
            *enter = entry((void *)native_scope_enter);
            *leave = entry((void *)native_scope_leave);
        }
    }
    if (!art || !mg_ld_init(art) || !(create = mg_ld_sym(art, "JNI_CreateJavaVM"))) {
        mg_err("art: libart.so did not load from %s/lib-art (tools/android9-art.sh builds it)", P.root);
        P.failed = true;
        P.starting = false;
        return false;
    }
    string_swaps_to_art(art);
    fill_standins_to_art(art);
    /* The boot class path: Megler's libcore overlay first (its classes win), then libcore's own -- as a jar with its
       resources where the root has one (framework/art/<name>.jar, ICU's and Xalan's resources are read out of it). */
    boot_path = mg_strdup("-Xbootclasspath:");
    boot_locations = mg_strdup("-Xbootclasspath-locations:");
    path = mg_sprintf("%s/framework/megler-libcore.dex", P.root);
    if (mg_path_stat(path, &st, NULL)) {
        char *b = mg_sprintf("%s/system/framework/megler-libcore.dex", boot_path), *l = mg_sprintf("%s/system/framework/megler-libcore.dex", boot_locations);
        free(boot_path); free(boot_locations);
        boot_path = b; boot_locations = l;
    }
    free(path);
    /* And Megler's changes to boot classes made from their bytecode (Conscrypt's Platform with ALPN through SSLParameters:
       tools/android9-art-conscrypt.sh), ahead of the files they come from. */
    path = mg_sprintf("%s/framework/art/megler-art-boot.jar", P.root);
    if (mg_path_stat(path, &st, NULL)) {
        const char *jar = "/system/framework/art/megler-art-boot.jar";
        char *b = mg_sprintf("%s%s%s", boot_path, boot_path[strlen(boot_path) - 1] == ':' ? "" : ":", jar);
        char *l = mg_sprintf("%s%s%s", boot_locations, boot_locations[strlen(boot_locations) - 1] == ':' ? "" : ":", jar);
        free(boot_path); free(boot_locations);
        boot_path = b; boot_locations = l;
    }
    free(path);
    for (i = 0; i < MG_COUNT(boot); i++) {
        char *jar = mg_sprintf("%s/framework/art/%s.jar", P.root, boot[i]), *guest, *b, *l;
        guest = mg_path_stat(jar, &st, NULL) ? mg_sprintf("/system/framework/art/%s.jar", boot[i]) : mg_sprintf("/system/framework/%s.dex", boot[i]);
        free(jar);
        at = strlen(boot_path);
        b = mg_sprintf("%s%s%s", boot_path, boot_path[at - 1] == ':' ? "" : ":", guest);
        l = mg_sprintf("%s%s%s", boot_locations, boot_locations[strlen(boot_locations) - 1] == ':' ? "" : ":", guest);
        free(boot_path); free(boot_locations); free(guest);
        boot_path = b; boot_locations = l;
    }
    class_path = mg_strdup("-Djava.class.path=");
    for (i = 0; i < (size_t)P.npaths; i++) {
        char *c = mg_sprintf("%s%s%s", class_path, i ? ":" : "", P.paths[i]);
        free(class_path);
        class_path = c;
    }
    options[n++].option = boot_path;
    options[n++].option = boot_locations;
    options[n++].option = class_path;
    name_locale_folder();
    /* (A weak phone's code cache and heap, below: weak as the compiler's plan has it, so the flag art-aot-memory-<MB> tries
       them on any phone.) */
    mg_aot_plan plan;
    char plan_said[256];
    mg_aot_plan_here(&plan, plan_said, sizeof(plan_said));
    const bool weak_phone = plan.weak;
    /* The boot image, where the root has one (framework/arm/boot.art: tools/android9-art-image.sh): the boot class path's
       classes as the heap has them and their code compiled ahead of time, run as compiled code. The flag art-no-image:
       without it, from the boot class path's DEX alone; the flag art-int: with it, but interpreted. */
    {
        char *image = mg_sprintf("%s/framework/arm/boot.art", P.root);
        bool have_image = mg_path_stat(image, &st, NULL) && !mg_flag("art-no-image");
        free(image);
        if (have_image) {
            options[n++].option = "-Ximage:/system/framework/boot.art";
            options[n++].option = "-Xnorelocate";
            mg_info("art: the boot image (framework/arm/boot.art)%s", mg_flag("art-int") ? ", interpreted (the flag art-int)" : "");
        } else {
            options[n++].option = "-Xnoimage-dex2oat";
        }
        if (!have_image || mg_flag("art-int")) {
            options[n++].option = "-Xint";
            options[n++].option = "-Xusejit:false";
        } else if (mg_flag("art-nojit")) {
            /* The flag art-nojit: the boot image's code compiled, the app's interpreted, as before the JIT (0.1.0.247). */
            options[n++].option = "-Xusejit:false";
            mg_info("art: no JIT (the flag art-nojit)");
        } else {
            /* ART's JIT (milestone 6): the app's methods that run often compiled as they run, by the compiler libdex2oat.so
               holds (patch-art.py, "jitlibrary"), with explicit null and stack checks ("jitexplicit"). Its code cache grows
               to 16 MB at most, a quarter of ART's default: the whole range is reserved up front, and committed, and an app
               is short of addresses before it is short of memory. Spotify, compiled by its profile, had 1067 methods
               compiled as they ran in its first 24 s, 2.2 MB of the cache; a cache that is full lets go of what does not
               run. (32 MB up to 0.1.0.1016.) On a weak phone (MG_AOT_WEAK_PHONE_MB or less, where Windows gives each app a
               390 MB commit limit) 8 MB. */
            options[n++].option = "-Xusejit:true";
            options[n++].option = weak_phone ? "-Xjitmaxsize:8m" : "-Xjitmaxsize:16m";
            mg_info("art: the JIT on%s", weak_phone ? " (8 MB cache on a weak phone)" : "");
        }
    }
    /* A collector that never moves objects, in the foreground or the back (tools/android9-art.sh says why). */
    options[n++].option = "-Xgc:CMS";
    options[n++].option = "-XX:BackgroundGC=CMS";
    options[n++].option = "-XX:DisableHSpaceCompactForOOM";
    /* What may be allocated before the first collection (the flag art-heap-start-<MB>: Telegram's comes before its first frame, 97 ms on another core of the HP Elite x3). */
    {
        static char start[24];
        u32 mb = 0;
        mg_flags_each("art-heap-start-", heap_start_flag, &mb);
        snprintf(start, sizeof(start), "-Xms%um", (unsigned)(mb ? mb : weak_phone ? 8u : HEAP_START_MB));
        options[n++].option = start;
        if (mb) mg_info("art: the heap starts with %u MB (the flag art-heap-start-<MB>)", (unsigned)mb);
    }
    {
        static char most[24];
        snprintf(most, sizeof(most), "-Xmx%um", HEAP_CAPACITY_MB);
        options[n++].option = most;
    }
    /*
     * An array or a string of 64 KB or more has a mapping of its own, not one of 12 KB as ART has it: Windows hands out addresses
     * by 64 KB, so that Subway Surfers' 767 such objects of 29 MB took 54 (0.1.0.1015), each a call to the system to make and one to
     * let go, with its pages faulted in anew. The smaller ones are the main space's, in runs of pages it keeps. The flag art-large-kb-<N>.
     */
    {
        static char large[40];
        u32 kb = 64;
        mg_flags_each("art-large-kb-", large_kb_flag, &kb);
        snprintf(large, sizeof(large), "-XX:LargeObjectThreshold=%uk", (unsigned)kb);
        options[n++].option = large;
    }
    /* The heap's growth limit below its capacity, its main space in pieces (see "the heap's tail"). */
    {
        static char limit[40];
        if (heap_limit_choose()) {
            snprintf(limit, sizeof(limit), "-XX:HeapGrowthLimit=%um", (unsigned)H.limit_mb);
            options[n++].option = limit;
        }
    }
    /* A phone's heap settings, not ART's own defaults: ART alone leaves at most 2 MB free after a
       collection, so a busy app (TikTok Lite: 63 collections in 70 s, a heap 4% free) collects
       every second. Phones set more room than that through dalvik.vm.heap*; these are the 2 GB
       phones' values (halved on a weak phone), with more free room at the top, which costs little at Megler's heap sizes.
       Twice that on BlackBerry 10: with two processors a collection takes a second or three beside what the app does, and
       stops every thread for 0.1 to 0.2 s of it, which is heard (TikTok Lite's first 75 s: twelve of them). */
#if defined(__QNXNTO__)
    options[n++].option = weak_phone ? "-XX:HeapTargetUtilization=0.75" : "-XX:HeapTargetUtilization=0.6";
    options[n++].option = weak_phone ? "-XX:HeapMinFree=2m" : "-XX:HeapMinFree=8m";
    options[n++].option = weak_phone ? "-XX:HeapMaxFree=8m" : "-XX:HeapMaxFree=32m";
#else
    options[n++].option = "-XX:HeapTargetUtilization=0.75";
    options[n++].option = "-XX:HeapMinFree=2m";
    options[n++].option = weak_phone ? "-XX:HeapMaxFree=8m" : "-XX:HeapMaxFree=16m";
#endif
    /* No dex2oat of ART's own for a DEX the app loads with none compiled (a plug-in's, a split Megler did not compile): it
       forks and execs /system/bin/dex2oat, which is not there -- 17 tries in TikTok Lite's first seconds, 20-30 ms each on
       its main thread (0.1.0.929) -- and loads the DEX without it all the same. */
    options[n++].option = "-Xnodex2oat";
    /* The phone's language and region (mg_locale_tag: the shell's, or the one set in Megler's Settings), which libcore makes
       Locale.getDefault() of, as Android's AndroidRuntime passes persist.sys.locale. Megler's own runtime says it in
       VMRuntime.properties (dvm/mg_dvm_art.c); without it here, apps on ART ran in en-US whatever the phone's language
       (#127, 0.1.0.953). */
    {
        static char locale[64];
        snprintf(locale, sizeof(locale), "-Duser.locale=%s", mg_locale_tag());
        options[n++].option = locale;
        mg_info("art: the language and region %s (user.locale)", mg_locale_tag());
    }
    /*
     * The app's bytecode not verified as it runs, on a slow phone (BlackBerry 10): what Android's Developer options have for debuggable apps
     * ("Verify bytecode of debuggable apps", ActivityManager's DISABLE_VERIFIER). A class whose methods name others that are not in the
     * app is left for the run by dex2oat, which could not resolve them, and verified at every start as it is first used; of a method that
     * names a thousand classes every one is loaded for it. TikTok Lite's main thread spent 5 s of its start so on the Leap: its first
     * frame came after 11.6 s with it and 8.0 without. The flags art-verify and art-no-verify say it either way.
     */
    if (mg_flag("art-no-verify") || (ART_UNVERIFIED && !mg_flag("art-verify"))) {
        options[n++].option = "-Xverify:none";
        mg_info("art: the app's bytecode is not verified as it runs (the flag art-verify: it is)");
    }
    /* The flag art-verbose: ART's own word of its start, its image and oat files, its heap and collections (VLOG). */
    if (mg_flag("art-verbose")) options[n++].option = "-verbose:startup,image,heap,oat,gc";
    /* The flag art-verbose-<part>: ART's word of one part of it, by its own name (class: each class as it is made, and of which file; profiler, jit, verifier). */
    {
        static char part[40];
        mg_flags_each("art-verbose-", verbose_flag, part);
        if (part[0]) options[n++].option = part;
    }
    /* The flag art-jnitrace-<part of a class's name, com.netease.nis>: ART's own trace of the JNI calls made by the native methods of such classes, its CheckJNI on for it. It
       says what a library asks for by name: one that looks for a method Android has and Megler has not clears the exception, and nothing else tells of it. */
    {
        static char trace[160];
        mg_flags_each("art-jnitrace-", jnitrace_flag, trace);
        if (trace[0]) {
            options[n++].option = "-Xcheck:jni";
            options[n++].option = trace;
            mg_info("art: %s, with CheckJNI (the flag art-jnitrace-<part of a class's name>)", trace);
        }
    }
    for (i = 0; i < (size_t)n; i++) options[i].extra = NULL;
    args.version = 0x00010006;
    args.n = n;
    args.options = options;
    args.ignore_unrecognized = 1;
    /* The app's own code compiled ahead of time where it is not yet, with the JIT on only (the boot image's runtime). */
    {
        char said[200];
        int compiled = MEGLER_COMPILE_NONE;
        snprintf(said, sizeof(said), "the app's code is not compiled ahead of time with the flag art-no-image, art-int or art-nojit");
        if (mg_compile_only()) mg_thread_runs_app_code(); /* (below normal: mg_app_threads_give_way) */
#if defined(__QNXNTO__)
        /* (First here: they are every app's, take some seconds where a compile takes minutes, and an app opened meanwhile ends this process.) */
        if (mg_compile_only()) mg_ld_records_ahead();
#endif
        if (mg_flag("art-no-image") == false && !mg_flag("art-int") && !mg_flag("art-nojit")) compiled = compile_app(boot_path, boot_locations, said, sizeof(said));
        /* Started for that alone (megler_compile_ahead_only): Google Play services' code too where no app compiled it yet
           (compile_gms); the app's runtime is not made; the process ends. */
        if (mg_compile_only()) {
            if (mg_flag("art-no-image") == false && !mg_flag("art-int") && !mg_flag("art-nojit") && !mg_flag("art-noaot"))
                compile_gms(boot_path, boot_locations, said, sizeof(said));
#if !defined(__QNXNTO__)
            mg_ld_records_ahead();
#endif
            mg_aot_progress_end();
            mg_compile_only_done(compiled, said);
        }
        mg_aot_progress_end();
        /* (Behind the app's own image and code, app_code_bring: ART reads it whole, when the app first asks for them.) */
        if (g_gms_image) mg_file_bring(g_gms_image, 0, 0, false);
    }
    /* What the app runs is noted this time (own_profile_ready): its classes twelve seconds after it starts, whether its code is compiled ahead of time or not.
       (start_takes_ms.) */
    if (g_own_profile || gms_noted_wanted() || framework_noted_wanted()) {
        static char after[64];
        const char *const own[] = { "-Xjitsaveprofilinginfo", after, "-Xps-min-save-period-ms:60000", "-Xps-profile-aot-code", "-Xps-profile-boot-class-path" };
        const size_t nown = MG_COUNT(own) - (framework_noted_wanted() ? 0 : 1);
        size_t k;
        snprintf(after, sizeof(after), "-Xps-save-resolved-classes-delay-ms:%u", start_takes_ms());
        for (k = 0; k < nown; k++) {
            options[n].option = own[k];
            options[n++].extra = NULL;
        }
        args.n = n;
        own_profile_calls(art);
    }
    lookups_kept(art);
    framework_images_mount();
    mg_info("art: starting ART: %s; %s", boot_path, class_path);
    rc = MG_GFN(i32 (*)(void **, void **, void *), create)(&vm, &env, &args);
    free(boot_path); free(boot_locations); free(class_path);
    if (rc != 0 || !env || !mg_artvm_start(vm, env)) {
        mg_err("art: ART did not start (JNI_CreateJavaVM %d)", (int)rc);
        P.failed = true;
        P.starting = false;
        return false;
    }
    mg_mmap_art_started();
    mg_info("art: ART started; %d of Megler's natives registered%s", mg_artvm_bind(),
            g_find_hook && !g_bind_all ? ", the framework's bound as each is first called (the flag art-bind-all: all now)" : "");
    /* The main thread's sampler, started from the main thread once it is known (mg_artvm_hot_start). */
    HS.start = (mg_addr)mg_ld_sym(art, "MeglerHotStart");
    HS.report = (mg_addr)mg_ld_sym(art, "MeglerHotReport");
    HS.interval = (mg_addr)mg_ld_sym(art, "MeglerHotInterval");
    trace_when_flagged();
    views_when_flagged();
    /* The flag trace-stacks: ART's dump of its threads every 10 s, 60 times (tools/android9-art/patch-art.py, "dumper"); trace-stacks-<s>-<times>: as often as that, for a start. */
    {
        int every[2] = { mg_flag("trace-stacks") ? 10 : 0, 60 };
        mg_flags_each("trace-stacks-", stacks_flag, every);
        if (every[0] > 0) {
            mg_addr dumper = (mg_addr)mg_ld_sym(art, "MeglerStartThreadDumper");
            if (dumper) {
                MG_GFN(f_v_ii, dumper)(every[0], every[1]);
                mg_info("art: every Java thread's stack in the log every %d s, %d times (the flags trace-stacks, trace-stacks-<s>-<times>)", every[0], every[1]);
            }
        }
    }
    /* The phone's time zone as libcore's default (the dvm gives TimeZone a getter before its initialiser runs). */
    if (mg_timezone_id()[0]) {
        mg_jvalue name, zone;
        name.j = zone.j = 0;
        name.l = mg_artvm_new_string(mg_timezone_id());
        if (mg_artvm_call_static("java/util/TimeZone", "getTimeZone", "(Ljava/lang/String;)Ljava/util/TimeZone;", &name, &zone) && zone.l)
            mg_artvm_call_static("java/util/TimeZone", "setDefault", "(Ljava/util/TimeZone;)V", &zone, NULL);
        if (mg_artvm_pending()) mg_artvm_clear_pending();
    }
    P.starting = false;
    return true;
}

#else /* not 32-bit ARM */

bool mg_artvm_start(void *vm, void *env) { (void)vm; (void)env; return false; }
bool mg_artvm_on(void) { return false; }
bool mg_artvm_routed(void) { return false; }
bool mg_artvm_flagged(void) { return false; }
int mg_artvm_thread_state(const mg_gthread *t) { (void)t; return 0; }
void mg_artvm_stuck_say(int seconds) { (void)seconds; }
bool mg_artvm_is_code(mg_addr a) { (void)a; return false; }
bool mg_artvm_monitor_exit(mg_jobj *o) { (void)o; return false; }
bool mg_artvm_leave(const mg_gthread *t) { (void)t; return true; }
void mg_artvm_thread_ends(void) {}
void mg_artvm_call_begin(mg_artvm_call *c) { (void)c; }
void mg_artvm_call_end(mg_artvm_call *c) { (void)c; }
bool mg_artvm_presumed(void) { return false; }
void mg_artvm_set_root(const char *root)
{
    (void)root;
    if (mg_compile_only()) mg_compile_only_done(MEGLER_COMPILE_NONE, "ART runs only on 32-bit ARM: nothing to compile ahead of time");
}
mg_jobj *mg_artvm_in(void *jobject) { return (mg_jobj *)jobject; }
void *mg_artvm_out(mg_jobj *o) { return mg_jni_local(o); }
bool mg_artvm_prepare(const char *root) { (void)root; mg_warn("art: ART runs only on 32-bit ARM"); return false; }

/* The rest of the layer: never reached where nothing is routed to ART (MG_ART_ROUTE), there for the linker. */
bool mg_artvm_add_path(const char *host_path) { (void)host_path; return false; }
void mg_artvm_app_follows(void) { }
void mg_artvm_fill_standins(void) { }
bool mg_artvm_add_apk(const char *host_path) { (void)host_path; return false; }
void mg_artvm_note_split(const char *host_path, const char *name) { (void)host_path; (void)name; }
void mg_artvm_note_gms(const char *host_apk, const char *splits_dir) { (void)host_apk; (void)splits_dir; }
void mg_artvm_note_gsf(const char *host_apk) { (void)host_apk; }
void mg_artvm_gms_mount(void) { }
void mg_artvm_compile_left(void) { }
void mg_artvm_set_app_loader(mg_jobj *loader) { (void)loader; }
bool mg_artvm_is_app_loader(mg_jobj *loader) { (void)loader; return false; }
void mg_artvm_add_root(mg_jobj **slot) { (void)slot; }
void *mg_artvm_env(void) { return NULL; }
void mg_artvm_register(const mg_jhle *table) { (void)table; }
int mg_artvm_bind(void) { return 0; }
mg_jobj *mg_artvm_handle(void *ref) { (void)ref; return NULL; }
void *mg_artvm_ref(const mg_jobj *o) { (void)o; return NULL; }
void mg_artvm_flush(void) { }
bool mg_artvm_call_static(const char *cls, const char *name, const char *sig, const mg_jvalue *args, mg_jvalue *ret) { (void)cls; (void)name; (void)sig; (void)args; (void)ret; return false; }
bool mg_artvm_call_virtual(mg_jobj *self, const char *name, const char *sig, const mg_jvalue *args, mg_jvalue *ret) { (void)self; (void)name; (void)sig; (void)args; (void)ret; return false; }
mg_jobj *mg_artvm_new(const char *cls, const char *ctor_sig, const mg_jvalue *args) { (void)cls; (void)ctor_sig; (void)args; return NULL; }
mg_jobj *mg_artvm_class_object(const char *cls) { (void)cls; return NULL; }
const char *mg_artvm_class_name(const mg_jobj *o) { (void)o; return NULL; }
bool mg_artvm_instance_of(mg_jobj *o, const char *cls) { (void)o; (void)cls; return false; }
mg_jobj *mg_artvm_new_string(const char *utf8) { (void)utf8; return NULL; }
mg_jobj *mg_artvm_new_string_utf16(const u16 *chars, i32 len) { (void)chars; (void)len; return NULL; }
const u16 *mg_artvm_string_utf16(mg_jobj *s, i32 *len) { (void)s; (void)len; return NULL; }
const char *mg_artvm_string_utf8(mg_jobj *s) { (void)s; return NULL; }
mg_jobj *mg_artvm_new_array(const char *array_class, i32 len) { (void)array_class; (void)len; return NULL; }
bool mg_artvm_get_static(const char *cls, const char *name, mg_jvalue *out) { (void)cls; (void)name; (void)out; return false; }
bool mg_artvm_set_static(const char *cls, const char *name, mg_jvalue v) { (void)cls; (void)name; (void)v; return false; }
bool mg_artvm_get_field(mg_jobj *o, const char *name, mg_jvalue *out) { (void)o; (void)name; (void)out; return false; }
bool mg_artvm_set_field(mg_jobj *o, const char *name, mg_jvalue v) { (void)o; (void)name; (void)v; return false; }
bool mg_artvm_throw_msg(const char *cls, const char *msg) { (void)cls; (void)msg; return false; }
void *mg_artvm_vm(void) { return NULL; }
mg_jobj *mg_artvm_alloc_object(const char *cls) { (void)cls; return NULL; }
mg_jobj *mg_artvm_new_direct_buffer(void *address, i64 capacity) { (void)address; (void)capacity; return NULL; }
void *mg_artvm_direct_buffer(mg_jobj *o, i64 *capacity) { (void)o; (void)capacity; return NULL; }
void *mg_artvm_array_address(mg_jobj *o) { (void)o; return NULL; }
bool mg_artvm_attach(const char *name, bool daemon) { (void)name; (void)daemon; return false; }
void mg_artvm_detach(void) { }
void mg_artvm_throw_object(mg_jobj *e) { (void)e; }
bool mg_artvm_add_app_library(const char *host_path) { (void)host_path; return false; }
const char *mg_artvm_app_libraries(void) { return NULL; }
void mg_artvm_note_scope_loader(mg_jobj *loader, int scope) { (void)loader; (void)scope; }
void mg_artvm_share_code(bool on) { (void)on; }
void mg_artvm_first_frame(void) { }
void mg_artvm_ended(bool fault) { (void)fault; }
void mg_artvm_may_leave(bool on) { (void)on; }
bool mg_artvm_leave_wait(mg_jobj *e) { (void)e; return false; }
bool mg_artvm_in_platform_native(void) { return false; }
bool mg_artvm_hot_start(void) { return false; }
bool mg_artvm_hot_say(void) { return false; }
void mg_artvm_hot_rest(bool rest) { (void)rest; }
void mg_artvm_stubs_say(void) {}
mg_jobj *mg_artvm_throwable_loader(mg_jobj *t) { (void)t; return NULL; }
struct mg_thread *mg_artvm_host_of_peer(mg_jobj *peer) { (void)peer; return NULL; }
void mg_artvm_gc_totals(u64 *collections, u64 *ns)
{
    if (collections) *collections = 0;
    if (ns) *ns = 0;
}
bool mg_artvm_gc(const char *reason) { (void)reason; return false; }
void mg_artvm_handle_counts(u32 *handles, u32 *strong, u32 *weak, u32 *released)
{
    if (handles) *handles = 0;
    if (strong) *strong = 0;
    if (weak) *weak = 0;
    if (released) *released = 0;
}
void mg_artvm_run_finalization(void) { }
void mg_artvm_native_allocation(i64 bytes) { (void)bytes; }
void mg_artvm_heap_bound(bool large_heap) { (void)large_heap; }
void mg_artvm_heap_short(const char *why) { (void)why; }
void mg_artvm_heap_out(const char *why, u64 bytes) { (void)why; (void)bytes; }
void mg_artvm_heap_low(const char *why) { (void)why; }
bool mg_artvm_heap_await(void) { return false; }
void mg_artvm_heap_tick(void) { }
bool mg_artvm_heap_wanted(void) { return false; }
void mg_artvm_stacks_short(bool is_short) { (void)is_short; }
u32 mg_artvm_heap_limit_mb(void) { return 0; }
bool mg_artvm_heap_give(const char *why) { (void)why; return false; }
bool mg_artvm_heap_give_last(const char *why) { (void)why; return false; }
void mg_artvm_heap_said(char *out, size_t cap)
{
    if (cap) out[0] = 0;
}
bool mg_artvm_throw_fmt(const char *cls, const char *fmt, va_list ap) { (void)cls; (void)fmt; (void)ap; return false; }
mg_jobj *mg_artvm_pending(void) { return NULL; }
void mg_artvm_clear_pending(void) { }
const char *mg_artvm_describe_pending(char *buf, size_t n) { (void)buf; (void)n; return NULL; }
size_t mg_artvm_pending_stacks(char *buf, size_t n) { (void)buf; (void)n; return 0; }

#endif
