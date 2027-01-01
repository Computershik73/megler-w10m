/* megler.h over the core. */
#include "../include/megler.h"

#include <stdio.h>
#include <stdlib.h>

#include "artvm/mg_aot.h"
#include "bionic/mg_bionic.h"
#include "bionic/mg_net.h"
#include "mg_core.h"
#include "host/mg_host.h"
#include "drivers/mg_java.h"
#include "drivers/mg_java_gfx.h"
#include "dvm/mg_dvm.h"
#include "ndk/mg_egl.h"
#include "run/mg_run.h"
#include "run/mg_storage_use.h"
#include "sqlite/mg_sqlite.h"
#include "webp/mg_webp.h"
#include "ndk/mg_egl.h"

static megler_log_fn g_log;
static void *g_log_user;
static char g_data_dir[600], g_package_dir[600], g_storage_dir[600];

static void log_sink(int level, const char *line, void *user)
{
    (void)user;
    if (g_log) g_log(level, line, g_log_user);
}

void mg_mmap_hold_for_art(void *base);
bool mg_artvm_presumed(void);
void mg_artvm_compile_left(void);
const char *megler_data_dir(void) { return g_data_dir; }

bool mg_arm64_translation_available(void)
{
#if MG_ARCH_X86_64
    static const char *const files[] = {
        "megler-arm64-runtime.dll", "megler-core-arm64.so", "libEGL.dll", "libGLESv2.dll"
    };
    char path[700];
    mg_stat st;
    size_t i;
    if (!g_package_dir[0]) return false;
    for (i = 0; i < MG_COUNT(files); i++) {
        snprintf(path, sizeof(path), "%s/%s", g_package_dir, files[i]);
        if (!mg_path_stat(path, &st, NULL) || st.is_dir) return false;
    }
    return true;
#else
    return false;
#endif
}

/*
 * A switch for trying something on a device without building for it: on when
 * a file of that name is in <data_dir>/flags. (It only has to be there: a
 * file put there through the Device Portal cannot be opened by the app, but
 * it can be seen.) The folder is made at start-up so that there is somewhere
 * to put one.
 */
/*
 * The flags folder is made once for each data folder, not at every flag asked: that was a folder made and a file looked
 * for each time, and the framework asks some at every turn.
 */
static mg_lock g_flags_lock = MG_LOCK_INIT;
static char g_flags_made_for[700];

/* The lock of this file a fork's child must not find held (bionic/mg_proc.c). */
int mg_api_fork_locks(mg_lock **out, int max)
{
    if (max < 1) return 0;
    out[0] = &g_flags_lock;
    return 1;
}

/*
 * What is in that folder, listed and kept a tenth of a second, or until this process makes, renames or removes a file
 * there (mg_path_changes): 165 flags were asked before an app's first frame, each by a question to the file system of its
 * own -- one in five of all the start's -- about a folder that is empty on nearly every phone. One put there by another
 * process counts a tenth of a second later at most; by this one, at once, as the tests need.
 */
#define FLAGS_LISTED 48
/* (A second on QNX, whose file system takes 1 to 9 ms to list a folder.) */
#if defined(__QNXNTO__)
#define FLAGS_KEPT_NS 1000000000ull
#else
#define FLAGS_KEPT_NS 100000000ull
#endif
static struct {
    struct { char name[96]; bool is_dir; } one[FLAGS_LISTED];
    int n;
    bool whole;                        /* every name of it is in the list */
    u32 changes;
    u64 at_ns;                         /* 0: not listed yet */
} g_flags_list;

static MG_HOSTCB void flags_list_one(const char *name, bool is_dir, void *user)
{
    (void)user;
    if (g_flags_list.n == FLAGS_LISTED || strlen(name) >= sizeof(g_flags_list.one[0].name)) {
        g_flags_list.whole = false;
        return;
    }
    mg_strlcpy(g_flags_list.one[g_flags_list.n].name, name, sizeof(g_flags_list.one[0].name));
    g_flags_list.one[g_flags_list.n++].is_dir = is_dir;
}

/* The list as it is to be now, the folder made the first time (g_flags_lock held); false where it cannot be told whole. */
static bool flags_listed(void)
{
    const u64 now = mg_time_monotonic_ns();
    const u32 changes = mg_path_changes();
    char path[700];
    int err = 0;
    snprintf(path, sizeof(path), "%s/flags", g_data_dir);
    if (strcmp(g_flags_made_for, path)) {
        mg_path_mkdirs(path);
        mg_strlcpy(g_flags_made_for, path, sizeof(g_flags_made_for));
        g_flags_list.at_ns = 0;
    }
    if (g_flags_list.at_ns && changes == g_flags_list.changes && now - g_flags_list.at_ns < FLAGS_KEPT_NS) return g_flags_list.whole;
    g_flags_list.n = 0;
    g_flags_list.whole = true;
    g_flags_list.changes = changes;
    g_flags_list.at_ns = now ? now : 1;
    if (!mg_path_list(path, flags_list_one, NULL, &err) && err != MG_E_NOENT) g_flags_list.whole = false;
    return g_flags_list.whole;
}

/* (As Windows tells names apart: without regard to the case of A to Z.) */
static bool same_flag(const char *a, const char *b)
{
    for (; *a && *b; a++, b++) {
        const char x = *a >= 'A' && *a <= 'Z' ? (char)(*a + 32) : *a, y = *b >= 'A' && *b <= 'Z' ? (char)(*b + 32) : *b;
        if (x != y) return false;
    }
    return *a == *b;
}

bool mg_flag(const char *name)
{
    char path[700];
    mg_stat st;
    bool on = false, told;
    int i;
    if (!g_data_dir[0]) return false;
    mg_lock_acquire(&g_flags_lock);
    told = flags_listed();
    for (i = 0; told && i < g_flags_list.n && !on; i++) on = same_flag(g_flags_list.one[i].name, name);
    mg_lock_release(&g_flags_lock);
    if (!told) {
        snprintf(path, sizeof(path), "%s/flags/%s", g_data_dir, name);
        on = mg_path_stat(path, &st, NULL);
    }
    if (on) mg_warn("flag: %s is on (a file of that name is in the data folder's flags)", name);
    return on;
}

/*
 * A flag the app's Java side asks (megler/Native.flag), its answer kept a second: the framework's own code asks some at
 * every turn, and Play Store's main thread spent up to 12% of its first minute in megler/Native.flag on BlackBerry 10,
 * whose shared folder answers slowly. One put there or taken away counts within a second; the core's own (mg_flag) are
 * looked for each time, as the tests that put one there and go on at once need.
 */
#define FLAGS_KEPT 64
static struct {
    char name[64];
    u64 at_ns;
    bool on;
} g_flags_kept[FLAGS_KEPT];
static u32 g_flags_kept_next;

bool mg_flag_kept(const char *name)
{
    u64 now = mg_time_monotonic_ns();
    u32 i;
    bool on;
    if (!name || strlen(name) >= sizeof(g_flags_kept[0].name)) return mg_flag(name);
    mg_lock_acquire(&g_flags_lock);
    for (i = 0; i < FLAGS_KEPT; i++)
        if (g_flags_kept[i].at_ns && !strcmp(g_flags_kept[i].name, name) && now - g_flags_kept[i].at_ns < 1000000000ull) {
            on = g_flags_kept[i].on;
            mg_lock_release(&g_flags_lock);
            return on;
        }
    mg_lock_release(&g_flags_lock);
    on = mg_flag(name);
    mg_lock_acquire(&g_flags_lock);
    for (i = 0; i < FLAGS_KEPT && strcmp(g_flags_kept[i].name, name); i++) {}
    if (i == FLAGS_KEPT) i = g_flags_kept_next++ % FLAGS_KEPT;
    mg_strlcpy(g_flags_kept[i].name, name, sizeof(g_flags_kept[i].name));
    g_flags_kept[i].on = on;
    g_flags_kept[i].at_ns = now;
    mg_lock_release(&g_flags_lock);
    return on;
}

struct flags_each {
    const char *prefix;
    void (*fn)(const char *rest, void *user);
    void *user;
};

static MG_HOSTCB void flags_each_one(const char *name, bool is_dir, void *user)
{
    struct flags_each *e = (struct flags_each *)user;
    size_t n = strlen(e->prefix);
    if (!is_dir && !strncmp(name, e->prefix, n) && name[n]) {
        mg_warn("flag: %s is on (a file of that name is in the data folder's flags)", name);
        e->fn(name + n, e->user);
    }
}

/* Flags whose names carry what they are about (trace-calls-<class name prefix>): every one that starts with `prefix`. */
void mg_flags_each(const char *prefix, void (*fn)(const char *rest, void *user), void *user)
{
    char path[700], (*names)[96] = NULL;
    struct flags_each e;
    int err = 0, i, n = 0;
    bool told;
    if (!g_data_dir[0]) return;
    e.prefix = prefix;
    e.fn = fn;
    e.user = user;
    mg_lock_acquire(&g_flags_lock);
    told = flags_listed();
    if (told && g_flags_list.n) {
        names = (char (*)[96])mg_alloc((size_t)g_flags_list.n * sizeof(*names));
        for (i = 0; i < g_flags_list.n; i++)
            if (!g_flags_list.one[i].is_dir) mg_strlcpy(names[n++], g_flags_list.one[i].name, sizeof(*names));
    }
    mg_lock_release(&g_flags_lock);
    if (told) {
        for (i = 0; i < n; i++) flags_each_one(names[i], false, &e);
        free(names);
        return;
    }
    snprintf(path, sizeof(path), "%s/flags", g_data_dir);
    mg_path_list(path, flags_each_one, &e, &err);
}

void mg_props_each(void (*fn)(const char *name, const char *value, void *user), void *user)
{
    char path[700];
    size_t size = 0;
    u8 *text;
    char *line, *next;
    if (!g_data_dir[0]) return;
    snprintf(path, sizeof(path), "%s/props.txt", g_data_dir);
    text = mg_file_read_all(path, &size);
    if (!text) return;
    /* (mg_file_read_all ends what it reads with a 0.) */
    for (line = (char *)text; line && *line; line = next) {
        char *eq, *end;
        next = strchr(line, '\n');
        if (next) *next++ = 0;
        end = line + strlen(line);
        while (end > line && (end[-1] == '\r' || end[-1] == ' ' || end[-1] == '\t')) *--end = 0;
        while (*line == ' ' || *line == '\t') line++;
        if (!*line || *line == '#' || !(eq = strchr(line, '=')) || eq == line) continue;
        *eq = 0;
        mg_info("props: %s=%s (the app's profile: props.txt in its data folder)", line, eq + 1);
        fn(line, eq + 1, user);
    }
    free(text);
}

/*
 * The flag memory-<MB>: the app is told the phone has that much memory, where it is told the process's limit otherwise (2 GB
 * on the HP Elite x3) -- MemTotal of /proc/meminfo, sysinfo's totalram, sysconf's _SC_PHYS_PAGES and ActivityManager's
 * totalMem, its free part what of it is not in use. For a game that chooses its textures by it: Asphalt 9's GameOptions.json
 * gives under 1800 MB textures one mipmap level smaller (a quarter of their memory), from 1900 a texture streamer of 300 MB,
 * from 2900 of 400. The process's own measures (the collector, the memory lines) keep its limit.
 *
 * Without the flag, the limit, but never more than the machine has (mg_mem_physical): a phone's app limit can be set above
 * its memory -- Chimera's 6 GB on the Lumia 950 XL's 3 GB -- and AIDA64 showed 6 GB, and Chromium's apps sized their caches
 * for twice the memory there is.
 */
static void mem_told_flag(const char *rest, void *user)
{
    long mb = strtol(rest, NULL, 10);
    if (mb > 0 && mb <= 65536) *(u64 *)user = (u64)mb << 20;
}

static u64 told_by_flag(void)
{
    static volatile i32 asked, known;
    static u64 told;
    if (!known) {
        /* (Asked once; a second thread meanwhile waits for the answer: a game reads it as it chooses its detail.) */
        if (!mg_atomic_xchg(&asked, 1)) {
            u64 n = 0;
            mg_flags_each("memory-", mem_told_flag, &n);
            told = n;
            mg_atomic_xchg(&known, 1);
        } else {
            while (!known) mg_sleep_ns(100000ull);
        }
    }
    return told;
}

u64 mg_mem_told(void)
{
    const u64 told = told_by_flag();
    if (told) return told;
    {
#if defined(__APPLE__)
        /* (iOS has no number for a process: its limit goes with what is free. The machine's memory, then, as Android says it.) */
        const u64 limit = 0, physical = mg_mem_physical();
#else
        const u64 limit = mg_mem_limit(), physical = mg_mem_physical();
#endif
        return physical && (!limit || limit > physical) ? physical : limit;
    }
}

u64 mg_mem_told_free(u64 total)
{
    const u64 used = mg_mem_usage(), left = total > used ? total - used : 0, room = told_by_flag() ? ~(u64)0 : mg_mem_room();
    return left < room ? left : room;
}

const char *megler_package_dir(void) { return g_package_dir; }
const char *megler_storage_dir(void) { return g_storage_dir[0] ? g_storage_dir : g_data_dir; }

static void copy_dir(char *out, size_t cap, const char *in)
{
    size_t n;
    char *p;
    mg_strlcpy(out, in ? in : ".", cap);
    for (p = out; *p; p++)
        if (*p == '\\') *p = '/';
    n = strlen(out);
    while (n > 1 && out[n - 1] == '/') out[--n] = 0;
}

void megler_set_gl_provider(void *(*resolve)(const char *name)) { mg_egl_set_provider(resolve); }

/*
 * The flag fork-probe: what the system lets this process do about a copy of itself (mg_host_probe_fork), at the core's
 * start, in the log line by line and in fork-probe.txt in the data folder.
 */
static void probe_fork(void)
{
    enum { CAP = 96 * 1024 };
    char *out = (char *)malloc(CAP), *line, *next, path[700];
    bool made;
    if (!out) return;
    made = mg_host_probe_fork(g_data_dir, g_storage_dir[0] ? g_storage_dir : NULL, out, CAP);
    snprintf(path, sizeof(path), "%s/fork-probe.txt", g_data_dir);
    mg_file_write_all(path, out, strlen(out));
    for (line = out; line && *line; line = next) {
        next = strchr(line, '\n');
        if (next) *next++ = 0;
        mg_warn("fork-probe: %s", line);
    }
    mg_warn("fork-probe: %s", made ? "a copy of the process was made" : "no copy of the process was made");
    /*
     * The flag fork-probe-big: the same with 256 MB more of private memory, committed and written, as a big app has it:
     * what a copy of such a process costs in time and in commit, against the app's limit (fork-probe-big.txt).
     */
    if (mg_flag("fork-probe-big")) {
        const size_t big = 256u << 20;
        u8 *ballast = (u8 *)mg_mem_reserve(big);
        size_t i;
        if (ballast && mg_mem_commit(ballast, big, MG_PROT_RW)) {
            for (i = 0; i < big; i += MG_PAGE) ballast[i] = (u8)i;
            made = mg_host_probe_fork(g_data_dir, g_storage_dir[0] ? g_storage_dir : NULL, out, CAP);
            snprintf(path, sizeof(path), "%s/fork-probe-big.txt", g_data_dir);
            mg_file_write_all(path, out, strlen(out));
            for (line = out; line && *line; line = next) {
                next = strchr(line, '\n');
                if (next) *next++ = 0;
                mg_warn("fork-probe (256 MB more): %s", line);
            }
        } else {
            mg_warn("fork-probe (256 MB more): the 256 MB were not to be had");
        }
        if (ballast) mg_mem_release(ballast, big);
    }
    free(out);
}

static void MG_HOSTCB probe_fork_thread(void *arg)
{
    (void)arg;
    probe_fork();
}

bool megler_init(const megler_config *config)
{
    copy_dir(g_data_dir, sizeof(g_data_dir), config->data_dir);
    copy_dir(g_package_dir, sizeof(g_package_dir), config->package_dir);
    if (config->storage_dir && config->storage_dir[0]) {
        copy_dir(g_storage_dir, sizeof(g_storage_dir), config->storage_dir);
        mg_path_mkdirs(g_storage_dir);
    }
    g_log = config->log;
    g_log_user = config->log_user;
    if (g_log) mg_log_set_sink(log_sink, NULL);
    mg_mem_set_probe(config->memory_limit, config->memory_usage);
    mg_path_mkdirs(g_data_dir);
    /* (Where a file still open is put as it is deleted: the app's data's disk, and the shared storage's, mg_path_remove.) */
    mg_path_add_trash(g_data_dir);
    if (g_storage_dir[0]) mg_path_add_trash(g_storage_dir);
    /* (And what lies in them asked about from there: the flag whole-paths leaves that out, to compare.) */
    if (!mg_flag("whole-paths")) {
        mg_path_add_root(g_data_dir);
        if (g_storage_dir[0]) mg_path_add_root(g_storage_dir);
    }
    if (!mg_core_init()) return false;
    /* ART's boot image's addresses, held before anything else takes them (mg_mmap_hold_for_art; its base, --base in
     * tools/android9-art-image.sh). */
    if (mg_artvm_presumed() && !mg_flag("art-no-image")) mg_mmap_hold_for_art((void *)(uintptr_t)MG_ART_IMAGE_AT);
    /*
     * The flag mesa-probe: what the graphics kernel's driver lets Mesa's D3DKMT core do, step by step, on a thread of its
     * own from the start (host/mg_kmt_probe.c): a GPU that Mesa was never tried on (the Lumia 950 XL's Adreno 430), and
     * the same frames timed on ANGLE and on Mesa. The flags mesa-probe-nosubmit, mesa-probe-noangle and mesa-probe-nomesa
     * leave out the steps that give the GPU work; mesa-sysmem and mesa-gmem have Mesa's step render in system memory or
     * in GMEM tiles.
     */
    if (mg_flag("mesa-probe")) {
        unsigned what = (mg_flag("mesa-probe-nosubmit") ? 0u : (unsigned)MG_KMT_PROBE_SUBMIT) |
                        (mg_flag("mesa-probe-noangle") ? 0u : (unsigned)MG_KMT_PROBE_ANGLE) |
                        (mg_flag("mesa-probe-nomesa") ? 0u : (unsigned)MG_KMT_PROBE_MESA) |
                        (mg_flag("mesa-sysmem") ? (unsigned)MG_KMT_PROBE_SYSMEM : 0u) |
                        (mg_flag("mesa-gmem") ? (unsigned)MG_KMT_PROBE_GMEM : 0u);
        if (!mg_host_kmt_probe(g_package_dir, g_data_dir, what)) mg_warn("mesa-probe: not started");
    }
    /*
     * The flag fork-probe, on a thread of its own: in Megler's packaged process the probe's copies took the core's start past
     * the time Windows gives an app's first window, and Windows ended the app as hung (0.1.0.828 on this PC). Its report
     * comes when it is done.
     */
    if (mg_flag("fork-probe")) {
        mg_thread *t = mg_thread_start(probe_fork_thread, NULL, 256 * 1024, "fork probe");
        if (t) mg_thread_detach(t);
    }
    return true;
}

bool megler_webp_size(const void *data, size_t size, int *width, int *height) { return mg_webp_size(data, size, width, height); }
bool megler_webp_decode(const void *data, size_t size, void *pixels, int width, int height, int stride)
{
    return mg_webp_decode(data, size, pixels, width, height, stride);
}

bool megler_file_by_handle(const char *path, megler_handle_opener open, void *user) { return mg_file_by_handle(path, open, user); }

const char *megler_version(void) { return "0.1"; }
void megler_free(void *p) { free(p); }

/* (The app's own malloc comes to the reserve the same way: mg_libc_mem.c, no_room.) */
bool megler_spare_addresses(void) { return mg_host_reserve_free_for(1u << 20, "an allocation of the shell's own that found no room"); }

bool megler_run(const megler_run_config *config) { return mg_run_start(config); }
bool megler_running(void) { return mg_run_active(); }
const char *megler_last_error(void) { return mg_run_last_error(); }
const char *megler_gles(void) { return mg_egl_gles(); }
void megler_touch(int phase, int pointer_id, float x, float y) { mg_run_touch(phase, pointer_id, x, y); }
void megler_key(int android_keycode, bool down) { mg_run_key(android_keycode, down); }
void megler_gamepad(unsigned buttons, float lx, float ly, float rx, float ry, float lt, float rt)
{
    mg_run_gamepad(buttons, lx, ly, rx, ry, lt, rt);
}
void megler_key_meta(int android_keycode, bool down, int meta_state) { mg_run_key_meta(android_keycode, down, meta_state); }
void megler_mouse(int what, float x, float y, float amount) { mg_run_mouse(what, x, y, amount); }
void megler_input_device(int id, int kind, bool present, const char *name, int vendor, int product) { mg_run_input_device(id, kind, present, name, vendor, product); }
void megler_device_key(int device_id, int android_keycode, bool down, int meta_state) { mg_run_device_key(device_id, android_keycode, down, meta_state); }
void megler_gamepad_axes(int device_id, const float *axes) { mg_run_gamepad_axes(device_id, axes); }
int megler_back(unsigned quiet_ms, unsigned max_ms) { return mg_run_back(quiet_ms, max_ms, 0, NULL, NULL); }
int megler_back_answered(unsigned quiet_ms, unsigned max_ms, unsigned by_ms, void (*answered)(int verdict, void *user), void *user)
{
    return mg_run_back(quiet_ms, max_ms, by_ms, answered, user);
}
/* Text entry is the Java driver's alone: its framework has the text fields. For any other app these do nothing. */
void megler_text_commit(const char *utf8) { mg_java_text(utf8); }
void megler_text_key(int key) { mg_java_text_key(key); }
void megler_text_edit(int field, int what, const char *utf8, int a, int b) { mg_java_text_edit(field, what, utf8, a, b); }
void megler_text_watch(void (MEGLER_CB *moved)(void *user), void *user) { mg_java_text_watch(moved, user); }
bool megler_text_state_read(megler_text_state *out, int wait_ms) { return mg_java_text_state(out, wait_ms); }
void megler_keyboard_closed(void) { mg_java_keyboard_closed(); }
void megler_keyboard_height(int pixels) { mg_java_keyboard_height(pixels); }
void megler_set_insets(int left, int top, int right, int bottom) { mg_java_set_insets(left, top, right, bottom); }
void megler_redraw(void) { mg_java_redraw(); }
bool megler_between_frames(void (MEGLER_CB *fn)(void *user), void *user) { return mg_java_gfx_between(fn, user); }
void megler_set_surface(int width, int height, int density_dpi, int rotation) { mg_run_set_surface(width, height, density_dpi, rotation); }
void megler_set_paused(bool paused) { mg_run_set_paused(paused); }

/* (The shell calls these as Windows suspends the app and as it resumes it: the collector counts the time frozen apart.) */
bool megler_settle_databases(int ms)
{
    mg_dvm_gc_app_frozen(true);
    return mg_sqlite_settle(ms);
}
void megler_resume_databases(void)
{
    mg_dvm_gc_app_frozen(false);
    mg_sqlite_resume();
}
/* (A second at most for the lock: Windows gives the suspending app little time, and the UI thread is the one asking.) */
void megler_settle_files(void)
{
    mg_mem_write_back_all_until(mg_time_monotonic_ns() + 1000000000ull);
    /* And the JIT's caches, where it compiled anything since they were written (dvm/mg_dvm_jit_cache.c). */
    mg_java_suspending();
}
void megler_set_focused(bool focused) { mg_run_set_focused(focused); }
void megler_stop(void) { mg_run_stop(); }
void megler_start_activity(const char *activity_class) { mg_java_start_activity(activity_class); }

/*
 * The app's code compiled ahead of time alone (megler.h): the shell's to be told how it went, once, from the thread that
 * starts ART (artvm/mg_artvm.c, compile_app), which never goes on to start the app's runtime.
 */
static megler_compiled_fn g_compiled;
static void *g_compiled_user;
static volatile i32 g_compile_only, g_compile_said;

void megler_compile_ahead_only(megler_compiled_fn done, void *user)
{
    g_compiled = done;
    g_compiled_user = user;
    g_compile_only = 1;
    mg_info("art: this process compiles the app's code ahead of time and runs nothing of the app (the shell's request)");
}

static unsigned g_compile_left_out;
void megler_compile_leaves_out(unsigned what) { g_compile_left_out = what; }
bool mg_compile_shared(void) { return !(g_compile_left_out & MEGLER_COMPILE_NOT_SHARED); }
bool mg_compile_into_memory(void) { return !(g_compile_left_out & MEGLER_COMPILE_NOT_IN_MEMORY); }

/* (The flag art-compile-only: so with no shell to tell -- a test's run of an app (tools/android9-art-app.sh): the process
   ends once the compile is over, with 0, or 1 where it failed.) */
static volatile i32 g_compile_flag = -1;

bool mg_compile_only(void)
{
    if (g_compile_only) return true;
    if (g_compile_flag < 0) g_compile_flag = mg_flag("art-compile-only") ? 1 : 0;
    return g_compile_flag > 0;
}

void mg_compile_only_done(int result, const char *said)
{
    if (mg_atomic_xchg(&g_compile_said, 1)) return;
    /* What the app takes now, its compiled code with it, for Android's Storage page: also of an app never started. */
    mg_storage_use_now();
    if (!g_compiled) {
        mg_info("art: compiled ahead of time alone (the flag art-compile-only): %s (%d); the process ends", said ? said : "", result);
        exit(result == MEGLER_COMPILE_FAILED ? 1 : 0);
    }
    mg_info("art: compiled ahead of time alone: %s (%d); the process waits for its end", said ? said : "", result);
    g_compiled(g_compiled_user, result, said ? said : "");
    for (;;) mg_sleep_ns(1000000000ull);
}
int megler_compile_progress(void) { return mg_aot_progress(); }
void megler_compile_left(void) { mg_artvm_compile_left(); }
bool megler_restart_asked(void) { return mg_run_restart_wanted(); }
bool megler_notification_answer(const char *key, int what, const char *reply) { return mg_java_notified(key, what, reply); }
void megler_sms_received(const char *from, const char *body, int64_t time_ms) { mg_java_phone_sms(from, body, time_ms); }
void megler_call_logged(const char *number, int64_t time_ms, int type, int duration_s) { mg_java_phone_call(number, time_ms, type, duration_s); }
void megler_pick_done(unsigned id, int status, int count, const char *const *names) { mg_java_picked(id, status, count, names); }

bool megler_clear_data_asked(const char *package) { return g_data_dir[0] && mg_run_clear_data_asked(megler_storage_dir(), package); }
bool megler_clear_cache_asked(const char *package) { return g_data_dir[0] && mg_run_clear_cache_asked(megler_storage_dir(), package); }

/* An ask that the app's next start carries out: an empty file named after the package in the shared storage's folder `folder`
   (clear-data, clear-cache; core/src/run/mg_run.c). `what` says it in the log. */
static bool ask_at_start(const char *folder, const char *package, const char *what)
{
    char *dir, *path;
    mg_file *f;
    int err = 0;
    if (!package || !package[0] || strchr(package, '/') || strchr(package, '\\') || !g_data_dir[0]) return false;
    dir = mg_sprintf("%s/%s", megler_storage_dir(), folder);
    path = mg_sprintf("%s/%s", dir, package);
    mg_path_mkdirs(dir);
    f = mg_file_open(path, MG_O_WRITE | MG_O_CREATE | MG_O_TRUNC, &err);
    if (f) mg_file_close(f);
    if (f) mg_info("run: %s's %s is to be cleared when it next starts", package, what);
    else mg_warn("run: the ask to clear %s's %s could not be written (%s, error %d)", package, what, path, err);
    free(dir);
    free(path);
    return f != NULL;
}

bool megler_ask_clear_data(const char *package) { return ask_at_start("clear-data", package, "data"); }
bool megler_ask_clear_cache(const char *package) { return ask_at_start("clear-cache", package, "cache"); }

bool megler_storage_used(const char *package, const char *apk_path, megler_storage_use *use)
{
    mg_storage_use u;
    bool known = g_data_dir[0] && mg_storage_use_read(g_data_dir, megler_storage_dir(), package, apk_path, &u);
    memset(use, 0, sizeof(*use));
    if (!known) return false;
    use->code = u.code;
    use->data = u.data;
    use->cache = u.cache;
    use->measured_ms = u.measured_ms;
    return true;
}

bool megler_settle_storage(const char *package, const char *apk_path)
{
    return g_data_dir[0] && mg_storage_use_settle(g_data_dir, megler_storage_dir(), package, apk_path, megler_running());
}
uint32_t megler_frames(void) { return mg_run_frames(); }

/* The phone, for an app. The time zone is kept where Android's own code looks for it (bionic/mg_bionic.h). */
void megler_set_timezone(const char *id)
{
    mg_timezone_set(id);
    if (id && id[0]) mg_info("phone: the time zone is %s", mg_timezone_id());
}

void megler_set_locale(const char *tag)
{
    mg_locale_set(tag);
    mg_info("phone: the language and region are %s", mg_locale_tag());
}

void megler_set_theme(uint32_t accent_argb, bool night)
{
    mg_java_set_theme(accent_argb, night);
    mg_info("phone: the accent colour is #%06X, the theme %s", (unsigned)(accent_argb & 0xFFFFFF), night ? "dark" : "light");
}

void megler_set_radio_version(const char *version)
{
    mg_java_set_radio_version(version);
}

/*
 * The battery is the core's mg_battery (run/mg_run.h), which has all that Android's intent says; the shell's has what a
 * phone with Windows can say, and the rest is made up here, plausibly: a lithium cell's voltage runs from about 3.4 V
 * empty to 4.2 V full, and an app that shows it wants a number in that range more than it wants the truth of the curve.
 */
void megler_set_cellular(const megler_cellular *now)
{
    mg_cellular c;
    memset(&c, 0, sizeof(c));
    if (now) {
        c.sim_ready = now->sim_ready;
        if (now->operator_name) mg_strlcpy(c.operator_name, now->operator_name, sizeof(c.operator_name));
        if (now->mcc_mnc) mg_strlcpy(c.mcc_mnc, now->mcc_mnc, sizeof(c.mcc_mnc));
        c.network_type = now->network_type;
        c.roaming = now->roaming;
    }
    mg_cellular_set(&c);
    if (c.sim_ready)
        mg_info("phone: a SIM, %s (%s), network type %d%s", c.operator_name[0] ? c.operator_name : "operator not said",
                c.mcc_mnc[0] ? c.mcc_mnc : "no MCC/MNC", c.network_type, c.roaming ? ", roaming" : "");
    else
        mg_info("phone: no SIM");
}

/* The network (run/mg_run.h, mg_network_set, which gives it its netId), and the log says each change of it. */
void megler_set_network(const megler_network *now)
{
    static const char *const reach[] = { "no network", "the local network alone", "the Internet behind a captive portal", "the Internet" };
    static const char *const over[] = { "Wi-Fi", "cellular", "Ethernet" };
    mg_network n;
    u32 before = mg_network_changes();
    memset(&n, 0, sizeof(n));
    if (now) {
        n.access = now->access;
        n.transport = now->transport;
        n.metered = now->metered;
        n.roaming = now->roaming;
    }
    mg_network_set(now ? &n : NULL);
    if (mg_network_changes() == before) return;
    mg_network_read(&n);
    if (n.access == MEGLER_NETWORK_NONE) mg_info("phone: no network: the %s one (netId %d) is gone", over[n.transport], n.net_id);
    else mg_info("phone: a %s network (netId %d) that reaches %s, %s%s%s", over[n.transport], n.net_id, reach[n.access], n.metered ? "metered" : "not metered",
                 n.roaming ? ", roaming" : "", now ? "" : " (as before the shell said one)");
}

void megler_set_push_elsewhere(bool on) { mg_net_push_elsewhere(on); }

void megler_set_audio_output(int type, const char *name)
{
    static const struct {
        int type;
        const char *said;
    } kinds[] = {
        { MEGLER_AUDIO_OUT_SPEAKER, "the loudspeaker" }, { MEGLER_AUDIO_OUT_WIRED_HEADSET, "a wired headset" },
        { MEGLER_AUDIO_OUT_WIRED_HEADPHONES, "wired headphones" }, { MEGLER_AUDIO_OUT_LINE, "a line output" },
        { MEGLER_AUDIO_OUT_BLUETOOTH_SCO, "a Bluetooth headset (hands-free)" }, { MEGLER_AUDIO_OUT_BLUETOOTH_A2DP, "Bluetooth audio (A2DP)" },
        { MEGLER_AUDIO_OUT_HDMI, "HDMI" }, { MEGLER_AUDIO_OUT_USB_DEVICE, "a USB audio device" }, { MEGLER_AUDIO_OUT_USB_HEADSET, "a USB headset" },
    };
    const char *said = NULL;
    mg_audio_output now;
    size_t k;
    for (k = 0; k < MG_COUNT(kinds); k++)
        if (kinds[k].type == type) said = kinds[k].said;
    if (!said) {
        type = MEGLER_AUDIO_OUT_SPEAKER;
        said = kinds[0].said;
    }
    if (!mg_audio_output_set(type, name)) return;
    mg_audio_output_read(&now);
    mg_info("audio: the sound goes to %s%s%s%s (Android's device type %d, id %d)", said, now.name[0] ? ", \"" : "", now.name, now.name[0] ? "\"" : "",
            now.type, now.id);
}

void megler_set_media_volume(float level, bool muted, bool settable)
{
    /* (The first forty changes are said: a volume key held down is a change every few hundred milliseconds.) */
    static volatile i32 said;
    mg_media_volume now;
    if (!mg_media_volume_set(level, muted, settable)) return;
    mg_media_volume_read(&now);
    if (mg_atomic_add(&said, 1) > 40) return;
    if (!now.followed)
        mg_info("audio: Windows' volume is not followed here: Android's media volume is each app's own");
    else
        mg_info("audio: Windows' volume, Android's media volume: %.3f%s, %s by an app", (double)now.level, now.muted ? ", muted" : "",
                now.settable ? "may be set" : "not to be set");
}

/* What a lithium cell's label has as its voltage: milliwatt-hours become the milliampere-hours that are printed beside it. */
#define CELL_MV 3800

static int uah_of(int mwh) { return mwh > 0 && mwh < 8000000 ? (int)((i64)mwh * 1000000 / CELL_MV) : 0; }

void megler_set_battery(const megler_battery *now)
{
    mg_battery b;
    if (!now) {
        mg_battery_set(NULL);
        return;
    }
    memset(&b, 0, sizeof(b));
    b.level = now->level < 0 ? 0 : now->level > 100 ? 100 : now->level;
    b.scale = 100;
    b.status = now->status >= 1 && now->status <= 5 ? now->status : 1;
    b.plugged = now->plugged > 0 ? now->plugged : 0;
    b.present = now->present;
    b.health = now->present ? 2 : 1;
    b.voltage_mv = now->voltage_mv > 0 ? now->voltage_mv : 3400 + 8 * b.level;
    b.temperature = now->temperature == INT_MIN ? 250 : now->temperature;
    mg_strlcpy(b.technology, "Li-ion", sizeof(b.technology));
    b.has_current = now->present && now->rate_known && now->rate_mw > -1000000 && now->rate_mw < 1000000;
    if (b.has_current) b.current_ua = (int)((i64)now->rate_mw * 1000000 / b.voltage_mv);
    if (now->present) {
        b.charge_uah = uah_of(now->remaining_mwh);
        b.full_uah = uah_of(now->full_mwh);
        b.design_uah = uah_of(now->design_mwh);
        if (b.charge_uah) b.energy_mwh = now->remaining_mwh;
    }
    mg_battery_set(&b);
}
