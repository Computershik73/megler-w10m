/*
 * A Unity "game" for the test of the Unity driver (core/src/drivers/mg_unity.c; mg_tests --unity, in
 * core/tests/mg_tests_app.inc), in four libraries of unity-test.apk (tools/build-guest.sh):
 *
 *   libmain.so (-DMAIN)             Unity's loader: its JNI_OnLoad keeps the JavaVM and registers NativeLoader.load, which
 *                                   opens libunity.so in the folder it is given and runs that library's JNI_OnLoad;
 *   libunity.so (-DENGINE)          the engine: UnityPlayer's natives, the driver's calls counted. Its first frame does
 *                                   through JNI what Firebase's C# side does in Temple Run 2 -- UnityPlayer's class
 *                                   loader's findLibrary for libFirebaseCppApp, System.load of the path, then the
 *                                   library opened by dlopen (IL2CPP's P/Invoke) and called -- and then what else
 *                                   System.load and System.loadLibrary are asked in a game; its third frame quits;
 *   libt_unity_fb.so (-DFIREBASE)   Firebase's C++ App as far as this goes: its JNI_OnLoad keeps the JavaVM, and a later
 *                                   call asks that JavaVM for the thread's JNIEnv and finds a class through it, as
 *                                   firebase::util::GetThreadsafeJNIEnv does (null there ended the game);
 *   libt_unity_bad.so (-DBAD)       a JNI_OnLoad that answers a JNI version there is none of.
 *
 * What the engine found is kept in t_unity_state, for the test to check.
 */
#include "t_abi.h"

/* jni.h, as far as this uses it: the environment and the JavaVM are pointers to tables of functions. */
typedef void *jobject;
typedef union { long long j; void *l; int i; unsigned char z; } jvalue;
typedef const struct JNINativeInterface *JNIEnv;
struct JNINativeInterface {
    void *reserved[4];
    void *slots[229];
};
typedef const struct JNIInvokeInterface *JavaVM;
struct JNIInvokeInterface {
    void *reserved[3];
    void *slots[5];
};
typedef struct { const char *name, *sig; void *fn; } JNINativeMethod;
#define JNI(env, index, type) ((type)(*(env))->slots[(index) - 4])
#define VM(vm, index, type) ((type)(*(vm))->slots[(index) - 3])
#define JNI_VERSION_1_6 0x10006

void *dlopen(const char *, int);
void *dlsym(void *, const char *);
int strcmp(const char *, const char *);
size_t strlen(const char *);

#if defined(MAIN)
static JavaVM *g_vm;

/* NativeLoader.load(String dir): the engine opened from the app's library folder, and its JNI_OnLoad run with the JavaVM. */
static unsigned char loader_load(JNIEnv *env, jobject cls, jobject dir)
{
    char path[400];
    const char *d = JNI(env, 169, const char *(*)(JNIEnv *, jobject, void *))(env, dir, 0);           /* GetStringUTFChars */
    size_t n = d ? strlen(d) : 0, i;
    static const char name[] = "/libunity.so";
    void *engine, *onload;
    (void)cls;
    if (!d || n + sizeof(name) > sizeof(path)) return 0;
    /* dlopen can resolve by basename even if Unity received a directory for the wrong CPU. */
#if defined(__x86_64__)
    if (strcmp(d, "/data/app/org.megler.test.unity-1/lib/x86_64")) return 0;
#elif defined(__aarch64__)
    if (strcmp(d, "/data/app/org.megler.test.unity-1/lib/arm64")) return 0;
#elif defined(__arm__)
    if (strcmp(d, "/data/app/org.megler.test.unity-1/lib/arm")) return 0;
#elif defined(__i386__)
    if (strcmp(d, "/data/app/org.megler.test.unity-1/lib/x86")) return 0;
#endif
    for (i = 0; i < n; i++) path[i] = d[i];
    for (i = 0; i < sizeof(name); i++) path[n + i] = name[i];
    engine = dlopen(path, 2 /* RTLD_NOW */);
    onload = engine ? dlsym(engine, "JNI_OnLoad") : 0;
    if (!onload) return 0;
    return ((int (*)(JavaVM *, void *))onload)(g_vm, 0) == JNI_VERSION_1_6;
}

int JNI_OnLoad(JavaVM *vm, void *reserved)
{
    JNIEnv *env = 0;
    jobject cls;
    JNINativeMethod m = { "load", "(Ljava/lang/String;)Z", (void *)loader_load };
    (void)reserved;
    g_vm = vm;
    if (VM(vm, 6, int (*)(JavaVM *, void **, int))(vm, (void **)&env, JNI_VERSION_1_6) != 0 || !env) return -1;      /* GetEnv */
    cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "com/unity3d/player/NativeLoader");               /* FindClass */
    JNI(env, 215, int (*)(JNIEnv *, jobject, const JNINativeMethod *, int))(env, cls, &m, 1);                    /* RegisterNatives */
    return JNI_VERSION_1_6;
}

#elif defined(ENGINE)
struct t_unity_state {
    int onload, init_jni, gfx, resumed, focused, paused, done, frames;
    /* The first frame's steps, each 1 for what Android does, 0 or -1 otherwise. */
    int found_path, loaded, fb_onload_calls, fb_env, fb_vm_same, loaded_again, fb_calls_after, by_name, fb_calls_by_name;
    int missing_threw, relative_threw, player_false, player_clean, bad_threw, system_lib, steps_done;
    int current_activity;              /* UnityPlayer.currentActivity: the Context initJni was given (1), null (0), another (-1) */
    int wm_display;                    /* the activity's getWindowManager().getDefaultDisplay(): a display that says its rate (1), null (0) */
    int touch_flags;                   /* MotionEvent.FLAG_WINDOW_IS_OBSCURED 1, _PARTIALLY_OBSCURED 2, KeyEvent.KEYCODE_VOLUME_DOWN 25 (1) */
    int trust;                         /* TrustManagerFactory's PKIX, its one X509TrustManager, its issuers the root's one CA (1) */
    int locales;                       /* Configuration.getLocales(): one, the phone's Locale (1) */
};
struct t_unity_state t_unity_state;

static JavaVM *g_vm;
static jobject g_context;              /* what initJni was given, a global reference */

static int ends_with(const char *s, const char *end)
{
    size_t n = s ? strlen(s) : 0, k = strlen(end);
    return s && n >= k && !strcmp(s + n - k, end);
}

/* 0 when no exception is pending, 1 when one of the class `dotted` names is, -1 for another; it is cleared. */
static int threw(JNIEnv *env, const char *dotted)
{
    jobject e, cls, name;
    void *get_name;
    const char *text;
    int same;
    if (!JNI(env, 228, unsigned char (*)(JNIEnv *))(env)) return 0;                                               /* ExceptionCheck */
    e = JNI(env, 15, jobject (*)(JNIEnv *))(env);                                                                  /* ExceptionOccurred */
    JNI(env, 17, void (*)(JNIEnv *))(env);                                                                         /* ExceptionClear */
    cls = JNI(env, 31, jobject (*)(JNIEnv *, jobject))(env, e);                                                    /* GetObjectClass */
    get_name = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(
        env, JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "java/lang/Class"), "getName", "()Ljava/lang/String;");
    name = JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, cls, get_name, 0);            /* CallObjectMethodA */
    text = name ? JNI(env, 169, const char *(*)(JNIEnv *, jobject, void *))(env, name, 0) : 0;
    same = text && !strcmp(text, dotted);
    return same ? 1 : -1;
}

static jobject string(JNIEnv *env, const char *text) { return JNI(env, 167, jobject (*)(JNIEnv *, const char *))(env, text); }

/* System.load(path) or System.loadLibrary(name), through JNI. */
static void system_call(JNIEnv *env, const char *method, const char *arg)
{
    jobject system = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "java/lang/System");
    void *id = JNI(env, 113, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, system, method, "(Ljava/lang/String;)V");
    jvalue a[1];
    a[0].j = 0;
    a[0].l = string(env, arg);
    JNI(env, 143, void (*)(JNIEnv *, jobject, void *, const jvalue *))(env, system, id, a);                      /* CallStaticVoidMethodA */
}

static int fb_calls(void *fb)
{
    int (*calls)(void) = fb ? (int (*)(void))dlsym(fb, "t_unity_fb_onload_calls") : 0;
    return calls ? calls() : -1;
}

/* What Firebase's C# side does before its App is made, and what else a game asks of System.load and System.loadLibrary. */
static void firebase_steps(JNIEnv *env)
{
    struct t_unity_state *s = &t_unity_state;
    jobject player = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "com/unity3d/player/UnityPlayer");
    jobject class_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "java/lang/Class");
    jobject loader_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "java/lang/ClassLoader");
    void *get_loader = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, class_cls, "getClassLoader", "()Ljava/lang/ClassLoader;");
    void *find = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, loader_cls, "findLibrary", "(Ljava/lang/String;)Ljava/lang/String;");
    jobject loader = JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, player, get_loader, 0);
    jvalue a[1];
    jobject found;
    const char *path;
    void *fb, *bad_id;
    /* The activity, where plugins and Firebase's C++ App (UnityGetActivity) look for it: UnityPlayer.currentActivity. */
    {
        void *fid = JNI(env, 144, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, player, "currentActivity", "Landroid/app/Activity;");
        jobject current = fid ? JNI(env, 145, jobject (*)(JNIEnv *, jobject, void *))(env, player, fid) : 0;           /* GetStaticObjectField */
        s->current_activity = !current ? 0 : JNI(env, 24, unsigned char (*)(JNIEnv *, jobject, jobject))(env, current, g_context) ? 1 : -1;
    }
    /*
     * Unity 6's frame pacing: the activity's window manager and its default display, for the refresh rate. getWindowManager()
     * was answered as getSystemService with a name it has not, a service of no kind, whose getDefaultDisplay() was null.
     */
    {
        jobject act_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/app/Activity");
        jobject wm_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/view/WindowManager");
        jobject disp_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/view/Display");
        void *get_wm = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, act_cls, "getWindowManager", "()Landroid/view/WindowManager;");
        void *get_disp = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, wm_cls, "getDefaultDisplay", "()Landroid/view/Display;");
        void *get_rate = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, disp_cls, "getRefreshRate", "()F");
        jobject wm = g_context ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, g_context, get_wm, 0) : 0;
        jobject disp = wm ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, wm, get_disp, 0) : 0;
        float rate = disp ? JNI(env, 57, float (*)(JNIEnv *, jobject, void *, const jvalue *))(env, disp, get_rate, 0) : 0;   /* CallFloatMethodA */
        s->wm_display = !wm ? -1 : !disp ? 0 : rate > 0 ? 1 : -2;
    }
    /*
     * Unity 2021.3's touch filter: a touch is dropped when its flags have MotionEvent.FLAG_WINDOW_IS_OBSCURED, a constant
     * the engine reads through JNI at its first touch. Read as zero, QB (de.goebel.QBpaid) took none of the finger's taps.
     */
    {
        jobject motion = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/view/MotionEvent");
        jobject key = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/view/KeyEvent");
        void *f1 = motion ? JNI(env, 144, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, motion, "FLAG_WINDOW_IS_OBSCURED", "I") : 0;
        void *f2 = motion ? JNI(env, 144, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, motion, "FLAG_WINDOW_IS_PARTIALLY_OBSCURED", "I") : 0;
        void *f3 = key ? JNI(env, 144, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, key, "KEYCODE_VOLUME_DOWN", "I") : 0;
        int obscured = f1 ? JNI(env, 150, int (*)(JNIEnv *, jobject, void *))(env, motion, f1) : -1;          /* GetStaticIntField */
        int partly = f2 ? JNI(env, 150, int (*)(JNIEnv *, jobject, void *))(env, motion, f2) : -1;
        int volume = f3 ? JNI(env, 150, int (*)(JNIEnv *, jobject, void *))(env, key, f3) : -1;
        s->touch_flags = obscured == 1 && partly == 2 && volume == 25 ? 1 : obscured == 0 ? 0 : -1;
    }
    /*
     * The system's certificate authorities as Unity's TLS asks for them, and the configuration's locales as Unity 6 does. A game
     * in the Unity driver got null from TrustManagerFactory and every HTTPS request failed (report #298, "Curl error 60").
     */
    {
        jobject tmf_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "javax/net/ssl/TrustManagerFactory");
        jobject x509_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "javax/net/ssl/X509TrustManager");
        void *alg_id = JNI(env, 113, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, tmf_cls, "getDefaultAlgorithm", "()Ljava/lang/String;");
        void *inst_id = JNI(env, 113, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, tmf_cls, "getInstance", "(Ljava/lang/String;)Ljavax/net/ssl/TrustManagerFactory;");
        void *init_id = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, tmf_cls, "init", "(Ljava/security/KeyStore;)V");
        void *tms_id = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, tmf_cls, "getTrustManagers", "()[Ljavax/net/ssl/TrustManager;");
        void *issuers_id = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, x509_cls, "getAcceptedIssuers", "()[Ljava/security/cert/X509Certificate;");
        jvalue b[1];
        jobject alg = alg_id ? JNI(env, 116, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, tmf_cls, alg_id, 0) : 0;     /* CallStaticObjectMethodA */
        const char *alg_text = alg ? JNI(env, 169, const char *(*)(JNIEnv *, jobject, void *))(env, alg, 0) : 0;
        jobject tmf, tms, tm = 0, issuers = 0;
        b[0].j = 0;
        b[0].l = alg;
        tmf = inst_id ? JNI(env, 116, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, tmf_cls, inst_id, b) : 0;
        b[0].l = 0;
        if (tmf && init_id) JNI(env, 63, void (*)(JNIEnv *, jobject, void *, const jvalue *))(env, tmf, init_id, b);      /* CallVoidMethodA */
        tms = tmf && tms_id ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, tmf, tms_id, 0) : 0;
        if (tms && JNI(env, 171, int (*)(JNIEnv *, jobject))(env, tms) == 1)                                            /* GetArrayLength */
            tm = JNI(env, 173, jobject (*)(JNIEnv *, jobject, int))(env, tms, 0);                                      /* GetObjectArrayElement */
        if (tm && JNI(env, 32, unsigned char (*)(JNIEnv *, jobject, jobject))(env, tm, x509_cls) && issuers_id)          /* IsInstanceOf */
            issuers = JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, tm, issuers_id, 0);
        /* The test's Android root holds one, Amazon Root CA 3: 442 bytes of DER, 30 82 01 b6 first. */
        {
            void *enc_id = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "java/security/cert/X509Certificate"), "getEncoded", "()[B");
            int count = issuers ? JNI(env, 171, int (*)(JNIEnv *, jobject))(env, issuers) : -1;
            jobject cert = count == 1 ? JNI(env, 173, jobject (*)(JNIEnv *, jobject, int))(env, issuers, 0) : 0;
            jobject der = cert && enc_id ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, cert, enc_id, 0) : 0;
            unsigned char *bytes = der ? JNI(env, 184, unsigned char *(*)(JNIEnv *, jobject, void *))(env, der, 0) : 0;   /* GetByteArrayElements */
            int good = der && JNI(env, 171, int (*)(JNIEnv *, jobject))(env, der) == 442 && bytes && bytes[0] == 0x30 && bytes[1] == 0x82 && bytes[3] == 0xb6;
            s->trust = alg_text && !strcmp(alg_text, "PKIX") && good ? 1 : !tmf ? 0 : count == 0 ? -2 : -1;
        }
    }
    {
        jobject conf_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/content/res/Configuration");
        jobject list_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/os/LocaleList");
        jobject res_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/content/res/Resources");
        jobject ctx_cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "android/content/Context");
        void *get_res = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, ctx_cls, "getResources", "()Landroid/content/res/Resources;");
        void *get_conf = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, res_cls, "getConfiguration", "()Landroid/content/res/Configuration;");
        void *get_locales = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, conf_cls, "getLocales", "()Landroid/os/LocaleList;");
        void *size_id = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, list_cls, "size", "()I");
        void *get_id = JNI(env, 33, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, list_cls, "get", "(I)Ljava/util/Locale;");
        jobject res = g_context ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, g_context, get_res, 0) : 0;
        jobject conf = res ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, res, get_conf, 0) : 0;
        jobject list = conf ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, conf, get_locales, 0) : 0;
        jvalue i0[1];
        int n = list ? JNI(env, 51, int (*)(JNIEnv *, jobject, void *, const jvalue *))(env, list, size_id, 0) : -1;   /* CallIntMethodA */
        i0[0].j = 0;
        i0[0].i = 0;
        s->locales = n == 1 && JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, list, get_id, i0) ? 1 : !conf ? -2 : !list ? 0 : -1;
    }
    a[0].j = 0;
    a[0].l = string(env, "t_unity_fb");
    found = loader ? JNI(env, 36, jobject (*)(JNIEnv *, jobject, void *, const jvalue *))(env, loader, find, a) : 0;
    path = found ? JNI(env, 169, const char *(*)(JNIEnv *, jobject, void *))(env, found, 0) : 0;
    s->found_path = path && path[0] == '/' && ends_with(path, "/libt_unity_fb.so") ? 1 : -1;
    if (!path) return;

    /* System.load(path): the library loaded and its JNI_OnLoad run, once; then opened as IL2CPP opens it and called. */
    system_call(env, "load", path);
    s->loaded = threw(env, "java.lang.UnsatisfiedLinkError") == 0 ? 1 : -1;
    fb = dlopen(path, 2);
    s->fb_onload_calls = fb_calls(fb);
    {
        int (*env_of)(void) = fb ? (int (*)(void))dlsym(fb, "t_unity_fb_env") : 0;
        void *(*vm_of)(void) = fb ? (void *(*)(void))dlsym(fb, "t_unity_fb_vm") : 0;
        s->fb_env = env_of ? env_of() : -2;
        s->fb_vm_same = vm_of && vm_of() == (void *)g_vm ? 1 : -1;
    }
    /* Again, by its path and by its name: loaded already, its JNI_OnLoad not run again. */
    system_call(env, "load", path);
    s->loaded_again = threw(env, "java.lang.UnsatisfiedLinkError") == 0 ? 1 : -1;
    s->fb_calls_after = fb_calls(fb);
    system_call(env, "loadLibrary", "t_unity_fb");
    s->by_name = threw(env, "java.lang.UnsatisfiedLinkError") == 0 ? 1 : -1;
    s->fb_calls_by_name = fb_calls(fb);

    /* A library the app does not have, and a path that is not one: UnsatisfiedLinkError, as Android throws. */
    system_call(env, "loadLibrary", "t_no_such_library");
    s->missing_threw = threw(env, "java.lang.UnsatisfiedLinkError");
    system_call(env, "load", "libt_unity_fb.so");
    s->relative_threw = threw(env, "java.lang.UnsatisfiedLinkError");
    /* UnityPlayer.loadLibrary: System.loadLibrary's false, the error caught, as the player's Java catches it. */
    bad_id = JNI(env, 113, void *(*)(JNIEnv *, jobject, const char *, const char *))(env, player, "loadLibrary", "(Ljava/lang/String;)Z");
    a[0].l = string(env, "t_no_such_library");
    s->player_false = JNI(env, 119, unsigned char (*)(JNIEnv *, jobject, void *, const jvalue *))(env, player, bad_id, a) == 0 ? 1 : -1;  /* CallStaticBooleanMethodA */
    s->player_clean = threw(env, "java.lang.UnsatisfiedLinkError") == 0 ? 1 : -1;
    /* A JNI_OnLoad that answers a version there is none of: "Bad JNI version returned from JNI_OnLoad", an UnsatisfiedLinkError. */
    system_call(env, "loadLibrary", "t_unity_bad");
    s->bad_threw = threw(env, "java.lang.UnsatisfiedLinkError");
    /* One of the system's: there already, nothing to load. */
    system_call(env, "loadLibrary", "log");
    s->system_lib = threw(env, "java.lang.UnsatisfiedLinkError") == 0 ? 1 : -1;
    s->steps_done = 1;
}

static void init_jni(JNIEnv *env, jobject self, jobject context)
{
    (void)self;
    g_context = context ? JNI(env, 21, jobject (*)(JNIEnv *, jobject))(env, context) : 0;                          /* NewGlobalRef */
    t_unity_state.init_jni++;
}
static void recreate_gfx(JNIEnv *env, jobject self, int which, jobject surface) { (void)env; (void)self; (void)which; (void)surface; t_unity_state.gfx++; }
static void resume(JNIEnv *env, jobject self) { (void)env; (void)self; t_unity_state.resumed++; }
static void focus(JNIEnv *env, jobject self, unsigned char on) { (void)env; (void)self; t_unity_state.focused += on ? 1 : 0; }
static unsigned char pause_(JNIEnv *env, jobject self) { (void)env; (void)self; t_unity_state.paused++; return 1; }
static unsigned char done(JNIEnv *env, jobject self) { (void)env; (void)self; t_unity_state.done++; return 1; }
static unsigned char render(JNIEnv *env, jobject self)
{
    (void)self;
    if (++t_unity_state.frames == 1) firebase_steps(env);
    return t_unity_state.frames < 3;
}

int JNI_OnLoad(JavaVM *vm, void *reserved)
{
    JNIEnv *env = 0;
    jobject cls;
    static const JNINativeMethod natives[] = {
        { "initJni", "(Landroid/content/Context;)V", (void *)init_jni },
        { "nativeRecreateGfxState", "(ILandroid/view/Surface;)V", (void *)recreate_gfx },
        { "nativeResume", "()V", (void *)resume },
        { "nativeFocusChanged", "(Z)V", (void *)focus },
        { "nativePause", "()Z", (void *)pause_ },
        { "nativeDone", "()Z", (void *)done },
        { "nativeRender", "()Z", (void *)render },
    };
    (void)reserved;
    g_vm = vm;
    t_unity_state.onload++;
    if (VM(vm, 6, int (*)(JavaVM *, void **, int))(vm, (void **)&env, JNI_VERSION_1_6) != 0 || !env) return -1;
    cls = JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "com/unity3d/player/UnityPlayer");
    JNI(env, 215, int (*)(JNIEnv *, jobject, const JNINativeMethod *, int))(env, cls, natives, (int)(sizeof(natives) / sizeof(natives[0])));
    return JNI_VERSION_1_6;
}

#elif defined(FIREBASE)
static JavaVM *g_jvm;                  /* firebase::g_jvm: what JNI_OnLoad was given */
static int g_onload_calls;

int JNI_OnLoad(JavaVM *vm, void *reserved)
{
    (void)reserved;
    g_jvm = vm;
    g_onload_calls++;
    return JNI_VERSION_1_6;
}

int t_unity_fb_onload_calls(void) { return g_onload_calls; }
void *t_unity_fb_vm(void) { return g_jvm; }

/* GetThreadsafeJNIEnv(g_jvm), and a class found through what it gives: 1; -1 with no JavaVM kept (where the game ended). */
int t_unity_fb_env(void)
{
    JNIEnv *env = 0;
    if (!g_jvm) return -1;
    if (VM(g_jvm, 6, int (*)(JavaVM *, void **, int))(g_jvm, (void **)&env, JNI_VERSION_1_6) != 0 || !env) return 0;
    return JNI(env, 6, jobject (*)(JNIEnv *, const char *))(env, "java/lang/String") ? 1 : 0;
}

#elif defined(BAD)
int t_unity_bad_onload_calls;
int JNI_OnLoad(void *vm, void *reserved)
{
    (void)vm; (void)reserved;
    t_unity_bad_onload_calls++;
    return 0x12345;
}
#endif
