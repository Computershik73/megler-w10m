#include "mg_mic.h"

#include "../mg_core.h"
#include "../host/mg_host.h"

static struct {
    mg_lock lock;
    mg_cond more;
    bool inited, on;
    i16 *ring;
    u32 cap, head, count;   /* samples */
    int channels;
    u32 owner, tokens;      /* the recording the ring is for, and the last token handed out */
    const megler_microphone_host *host;
    /* For the log's line at a recording's end: when it began, the samples heard, given to the app, and lost as the ring was full, the loudest of them, and the longest between two pushes. */
    u64 began, last, longest, heard, given, lost;
    int rate, loudest;
    bool muted;             /* what is heard is dropped for silence, and what the ring still holds of before (mg_mic_mute) */
    /*
     * Held over the shell's start and stop, so that the stop of a recording taken over from cannot come after the start of
     * the one that took over and silence it (an AudioRecord released on one thread while an OpenSL ES recorder starts on
     * another).
     */
    mg_lock shell;
} MIC = { MG_LOCK_INIT };

static void mic_init(void)
{
    static mg_lock once = MG_LOCK_INIT;
    mg_lock_acquire(&once);
    if (!MIC.inited) {
        mg_cond_init(&MIC.more);
        mg_lock_init(&MIC.shell);
        MIC.inited = true;
    }
    mg_lock_release(&once);
}

/* A recording is over: what came of it. (With the lock held.) */
static void mic_said(void)
{
    const double all = (double)MIC.rate * MIC.channels;
    if (!MIC.began || all <= 0) return;
    mg_info("audio: a recording ended after %.1f s: %.1f s heard%s, the loudest sample %d of 32767, the longest wait for more %d ms; the app took %.1f s of it, %.1f s were lost to it",
            (double)(mg_time_monotonic_ns() - MIC.began) / 1e9, (double)MIC.heard / all, MIC.muted ? ", muted now" : "", MIC.loudest, (int)(MIC.longest / 1000000), (double)MIC.given / all, (double)MIC.lost / all);
    MIC.began = 0;
}

void megler_microphone_push(const int16_t *samples, int frames)
{
    u32 n, i;
    u64 now;
    if (!MIC.inited || frames <= 0 || !samples) return;
    mg_lock_acquire(&MIC.lock);
    if (MIC.on && MIC.ring) {
        n = (u32)frames * (u32)MIC.channels;
        now = mg_time_monotonic_ns();
        if (now - MIC.last > MIC.longest) MIC.longest = now - MIC.last;
        MIC.last = now;
        MIC.heard += n;
        for (i = 0; i < n; i++) {
            const int loud = samples[i] < 0 ? -samples[i] : samples[i];
            if (loud > MIC.loudest) MIC.loudest = loud;
            MIC.ring[(MIC.head + MIC.count) % MIC.cap] = MIC.muted ? 0 : samples[i];
            if (MIC.count < MIC.cap) MIC.count++;
            else MIC.head = (MIC.head + 1) % MIC.cap, MIC.lost++;   /* full: the oldest goes */
        }
        mg_cond_broadcast(&MIC.more);
    }
    mg_lock_release(&MIC.lock);
}

int (*mg_mic_asks)(void);

void mg_mic_mute(bool muted)
{
    mic_init();
    mg_lock_acquire(&MIC.lock);
    /* (What was heard before and not read yet is not said any more either.) */
    if (muted && MIC.ring) memset(MIC.ring, 0, sizeof(i16) * MIC.cap);
    MIC.muted = muted;
    mg_lock_release(&MIC.lock);
}

bool mg_mic_muted(void) { return MIC.muted; }

u32 mg_mic_start(const megler_microphone_host *h, int rate, int channels)
{
    u32 token;
    bool ok;
    if (!h || rate < 4000 || rate > 192000 || channels < 1 || channels > 2) return 0;
    mic_init();
    mg_lock_acquire(&MIC.shell);
    mg_lock_acquire(&MIC.lock);
    if (MIC.on) mic_said();
    free(MIC.ring);
    MIC.cap = (u32)rate * (u32)channels * 2u;
    MIC.ring = (i16 *)mg_alloc(sizeof(i16) * MIC.cap);
    MIC.channels = channels;
    MIC.head = MIC.count = 0;
    MIC.rate = rate;
    MIC.heard = MIC.given = MIC.lost = MIC.longest = 0;
    MIC.loudest = 0;
    MIC.began = MIC.last = mg_time_monotonic_ns();
    MIC.on = true;
    if (!++MIC.tokens) MIC.tokens = 1;
    token = MIC.owner = MIC.tokens;
    MIC.host = h;
    mg_cond_broadcast(&MIC.more);      /* the recording taken over from waits no longer */
    mg_lock_release(&MIC.lock);
    ok = h->start ? h->start(h->user, rate, channels) : false;
    if (!ok) {
        mg_lock_acquire(&MIC.lock);
        MIC.on = false;
        MIC.began = 0;
        mg_lock_release(&MIC.lock);
    }
    mg_lock_release(&MIC.shell);
    return ok ? token : 0;
}

void mg_mic_stop(u32 token)
{
    const megler_microphone_host *h = NULL;
    if (!token) return;
    mic_init();
    mg_lock_acquire(&MIC.shell);
    mg_lock_acquire(&MIC.lock);
    if (MIC.on && MIC.owner == token) {
        MIC.on = false;
        mic_said();
        h = MIC.host;
        mg_cond_broadcast(&MIC.more);
    }
    mg_lock_release(&MIC.lock);
    if (h && h->stop) h->stop(h->user);
    mg_lock_release(&MIC.shell);
}

int mg_mic_read(u32 token, i16 *out, int want, bool blocking)
{
    int got = 0;
    if (!token || !out || want <= 0) return 0;
    /* (An app that asks again and again without waiting takes no lock while there is nothing.) */
    if (!blocking && !*(volatile u32 *)&MIC.count) return 0;
    mic_init();
    mg_lock_acquire(&MIC.lock);
    while (got < want && MIC.owner == token) {
        while (MIC.count > 0 && got < want) {
            out[got++] = MIC.ring[MIC.head];
            MIC.head = (MIC.head + 1) % MIC.cap;
            MIC.count--;
            MIC.given++;
        }
        if (got >= want || !blocking || !MIC.on) break;
        if (!mg_cond_wait_ns(&MIC.more, &MIC.lock, 1000000000ull) && MIC.count == 0 && MIC.on && MIC.owner == token) {
            /* Nothing for a second: silence for the rest, as a microphone that hears nothing gives. */
            while (got < want) out[got++] = 0;
        }
    }
    mg_lock_release(&MIC.lock);
    return got;
}

int mg_mic_read_for(u32 token, i16 *out, int want, u64 wait_ns)
{
    const u64 end = mg_time_monotonic_ns() + wait_ns;
    int got = 0;
    if (!token || !out || want <= 0) return 0;
    mic_init();
    mg_lock_acquire(&MIC.lock);
    while (MIC.owner == token) {
        u64 now;
        while (MIC.count > 0 && got < want) {
            out[got++] = MIC.ring[MIC.head];
            MIC.head = (MIC.head + 1) % MIC.cap;
            MIC.count--;
            MIC.given++;
        }
        if (got >= want || !MIC.on || (now = mg_time_monotonic_ns()) >= end) break;
        mg_cond_wait_ns(&MIC.more, &MIC.lock, end - now);
    }
    mg_lock_release(&MIC.lock);
    return got;
}

void mg_mic_keep(u32 token, u32 samples)
{
    if (!token) return;
    mic_init();
    mg_lock_acquire(&MIC.lock);
    if (MIC.owner == token && MIC.count > samples) {
        MIC.lost += MIC.count - samples;
        MIC.head = (MIC.head + MIC.count - samples) % MIC.cap;
        MIC.count = samples;
    }
    mg_lock_release(&MIC.lock);
}

int mg_mic_waiting(u32 token)
{
    int n = -1;
    if (!token) return -1;
    mic_init();
    mg_lock_acquire(&MIC.lock);
    if (MIC.on && MIC.owner == token) n = (int)MIC.count;
    mg_lock_release(&MIC.lock);
    return n;
}
