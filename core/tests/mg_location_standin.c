/* The tests' stand-in for the shell's location: mg_location_standin.h. */
#include "mg_location_standin.h"

#include "../src/mg_core.h"
#include "../src/host/mg_host.h"

static volatile i32 g_starts, g_stops, g_cell, g_every_ms;
static volatile long long g_found_ms;           /* when the newest fix was found */

static MEGLER_CB int access_fn(void *user, bool ask)
{
    (void)user;
    (void)ask;
    return MEGLER_LOCATION_ON;
}

static MEGLER_CB bool start_fn(void *user, int interval_ms)
{
    (void)user;
    g_every_ms = interval_ms < 1000 ? 1000 : interval_ms;
    mg_atomic_add(&g_starts, 1);
    return true;
}

static MEGLER_CB void stop_fn(void *user)
{
    (void)user;
    g_every_ms = 0;
    mg_atomic_add(&g_stops, 1);
}

static MEGLER_CB bool last_fn(void *user, megler_location *fix)
{
    long long now_ms = (long long)(mg_time_realtime_ns() / 1000000ull);
    const i32 every = g_every_ms;
    (void)user;
    /* A new fix each second, as a phone's satellites give one, or as seldom as is asked for; and none while nobody follows it: the last one stays (the first there is, of just now, too). */
    if (every > 0) now_ms = now_ms / every * every;
    if (every > 0 || !g_found_ms) g_found_ms = now_ms / 1000 * 1000;
    now_ms = g_found_ms;
    fix->latitude = 55.751244 + (double)(now_ms / 1000 % 100) * 0.00001;
    fix->longitude = 37.618423;
    fix->altitude = 144.0;
    fix->accuracy_m = g_cell ? 600.0f : 12.0f;
    fix->speed_mps = 1.5f;
    fix->bearing_deg = 0.0f;
    fix->has = MEGLER_LOCATION_HAS_ALTITUDE | MEGLER_LOCATION_HAS_SPEED | MEGLER_LOCATION_HAS_BEARING;
    fix->time_ms = now_ms;
    fix->source = g_cell ? MEGLER_LOCATION_NETWORK : MEGLER_LOCATION_SATELLITES;
    return true;
}

static const megler_location_host k_host = { NULL, access_fn, start_fn, stop_fn, last_fn };

const megler_location_host *mg_location_standin(void) { return &k_host; }

void mg_location_standin_counts(int *starts, int *stops)
{
    *starts = (int)g_starts;
    *stops = (int)g_stops;
}

void mg_location_standin_cell(bool cell) { mg_atomic_xchg(&g_cell, cell ? 1 : 0); }
