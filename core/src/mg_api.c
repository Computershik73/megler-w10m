/* megler.h over the core. */
#include "../include/megler.h"

#include <stdio.h>

#include "bionic/mg_bionic.h"
#include "mg_core.h"
#include "host/mg_host.h"
#include "drivers/mg_java.h"
#include "ndk/mg_egl.h"
#include "run/mg_run.h"
#include "sqlite/mg_sqlite.h"
#include "webp/mg_webp.h"

static megler_log_fn g_log;
static void *g_log_user;
static char g_data_dir[600], g_package_dir[600], g_storage_dir[600];

static void log_sink(int level, const char *line, void *user)
{
    (void)user;
    if (g_log) g_log(level, line, g_log_user);
}

const char *megler_data_dir(void) { return g_data_dir; }

/*
 * A switch for trying something on a device without building for it: on when
 * a file of that name is in <data_dir>/flags. (It only has to be there: a
 * file put there through the Device Portal cannot be opened by the app, but
 * it can be seen.) The folder is made at start-up so that there is somewhere
 * to put one.
 */
bool mg_flag(const char *name)
{
    char path[700];
    mg_stat st;
    bool on;
    if (!g_data_dir[0]) return false;
    snprintf(path, sizeof(path), "%s/flags", g_data_dir);
    mg_path_mkdirs(path);
    snprintf(path, sizeof(path), "%s/flags/%s", g_data_dir, name);
    on = mg_path_stat(path, &st, NULL);
    if (on) mg_warn("flag: %s is on (a file of that name is in the data folder's flags)", name);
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
    char path[700];
    struct flags_each e;
    int err = 0;
    if (!g_data_dir[0]) return;
    e.prefix = prefix;
    e.fn = fn;
    e.user = user;
    snprintf(path, sizeof(path), "%s/flags", g_data_dir);
    mg_path_list(path, flags_each_one, &e, &err);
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

u64 mg_mem_told(void)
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
    if (told) return told;
    {
        const u64 limit = mg_mem_limit(), physical = mg_mem_physical();
        return physical && (!limit || limit > physical) ? physical : limit;
    }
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
    if (!mg_core_init()) return false;
    /*
     * On a thread of its own: in Megler's packaged process the probe's copies took the core's start past the time Windows
     * gives an app's first window, and Windows ended the app as hung (0.1.0.828 on this PC). Its report comes when it is done.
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

bool megler_run(const megler_run_config *config) { return mg_run_start(config); }
bool megler_running(void) { return mg_run_active(); }
const char *megler_last_error(void) { return mg_run_last_error(); }
const char *megler_gles(void) { return mg_egl_gles(); }
void megler_touch(int phase, int pointer_id, float x, float y) { mg_run_touch(phase, pointer_id, x, y); }
void megler_key(int android_keycode, bool down) { mg_run_key(android_keycode, down); }
int megler_back(unsigned quiet_ms, unsigned max_ms) { return mg_run_back(quiet_ms, max_ms); }
/* Text entry is the Java driver's alone: its framework has the text fields. For any other app these do nothing. */
void megler_text_commit(const char *utf8) { mg_java_text(utf8); }
void megler_text_key(int key) { mg_java_text_key(key); }
void megler_keyboard_closed(void) { mg_java_keyboard_closed(); }
void megler_keyboard_height(int pixels) { mg_java_keyboard_height(pixels); }
void megler_set_insets(int left, int top, int right, int bottom) { mg_java_set_insets(left, top, right, bottom); }
void megler_set_surface(int width, int height, int density_dpi, int rotation) { mg_run_set_surface(width, height, density_dpi, rotation); }
void megler_set_paused(bool paused) { mg_run_set_paused(paused); }

bool megler_settle_databases(int ms) { return mg_sqlite_settle(ms); }
void megler_resume_databases(void) { mg_sqlite_resume(); }
/* (A second at most for the lock: Windows gives the suspending app little time, and the UI thread is the one asking.) */
void megler_settle_files(void) { mg_mem_write_back_all_until(mg_time_monotonic_ns() + 1000000000ull); }
void megler_set_focused(bool focused) { mg_run_set_focused(focused); }
void megler_stop(void) { mg_run_stop(); }
void megler_start_activity(const char *activity_class) { mg_java_start_activity(activity_class); }
bool megler_restart_asked(void) { return mg_run_restart_wanted(); }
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
    mg_battery_set(&b);
}
