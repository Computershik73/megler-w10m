/*
 * What an input method needs of the text field being edited, and does to it (megler.h, megler_text_edit): the shell's half of Android's
 * InputConnection. What it does is queued with all else the keyboard sends (mg_java.c, push_text), so that everything arrives in
 * the order it was sent; what it asks is answered out of what the framework said of the field last (megler.TextState.told,
 * framework-overlay/megler/InputMethods.java) -- after every thing of the queue it has dealt with, and with the number of that
 * thing, by which a question waits for what was sent before it. The text goes to the shell alone, never into the log.
 */
#include "mg_java.h"

#include <stdlib.h>
#include <string.h>

#include "../dvm/mg_dvm.h"
#include "../host/mg_host.h"

#define N(name) static void name(mg_jcall *c)

/* How long what was said of the field stands without asking again: an input method asks for the text before the cursor, after it and for the place, one after another. */
#define STANDS_NS 30000000ull

static struct {
    mg_lock lock;
    mg_cond told;
    bool begun;
    u32 serial;                        /* of the queue's things, how many had been dealt with */
    u64 when;
    megler_text_state s;
    void (MEGLER_CB *moved)(void *user);
    void *user;
} T = { .lock = MG_LOCK_INIT };

/* UTF-16 as characters, at most `most`: of its end where `last`, else of its start. */
static int characters(const u16 *s, i32 n, uint32_t *out, int most, bool last)
{
    i32 i = 0;
    int k = 0;
    if (!s) return 0;
    if (last) {
        for (i = n; i > 0 && k < most; k++) i -= i > 1 && (s[i - 1] & 0xFC00) == 0xDC00 && (s[i - 2] & 0xFC00) == 0xD800 ? 2 : 1;
        k = 0;
    }
    while (i < n && k < most) {
        u32 u = s[i++];
        if ((u & 0xFC00) == 0xD800 && i < n && (s[i] & 0xFC00) == 0xDC00) u = 0x10000 + ((u & 0x3FF) << 10) + (s[i++] & 0x3FF);
        out[k++] = u;
    }
    return k;
}

/* wanted(): whether the shell has an input method that asks. */
N(TextState_wanted) { c->ret.z = T.moved != NULL; }

/* told(taken, field, start, caps, own, before, selected, after): the field as it is, once `taken` things of the queue were dealt with. `own`: this comes of them. */
N(TextState_told)
{
    i32 n[3] = { 0, 0, 0 };
    const u16 *text[3];
    void (MEGLER_CB *moved)(void *user) = NULL;
    void *user = NULL;
    megler_text_state was;
    int i;
    for (i = 0; i < 3; i++) text[i] = c->args[5 + i].l ? mg_dvm_string_utf16(c->args[5 + i].l, &n[i]) : NULL;
    mg_lock_acquire(&T.lock);
    if (!T.begun) {
        mg_cond_init(&T.told);
        T.begun = true;
    }
    was.field = T.s.field;
    was.position = T.s.position;
    was.selected_n = T.s.selected_n;
    T.s.field = c->args[1].i;
    T.s.caps = c->args[3].i;
    T.s.before_n = characters(text[0], n[0], T.s.before, MEGLER_TEXT_AROUND, true);
    T.s.selected_n = characters(text[1], n[1], T.s.selected, MEGLER_TEXT_AROUND, false);
    T.s.after_n = characters(text[2], n[2], T.s.after, MEGLER_TEXT_AROUND, false);
    T.s.position = c->args[2].i - n[0] + T.s.before_n;
    T.serial = (u32)c->args[0].i;
    T.when = mg_time_monotonic_ns();
    if (!c->args[4].z && T.s.field && was.field == T.s.field && (was.position != T.s.position || was.selected_n != T.s.selected_n)) {
        moved = T.moved;
        user = T.user;
    }
    mg_cond_broadcast(&T.told);
    mg_lock_release(&T.lock);
    if (moved) moved(user);
}

void mg_java_text_watch(void (MEGLER_CB *moved)(void *user), void *user)
{
    mg_lock_acquire(&T.lock);
    T.user = user;
    T.moved = moved;
    mg_lock_release(&T.lock);
}

bool mg_java_text_state(megler_text_state *out, int wait_ms)
{
    const u64 end = mg_time_monotonic_ns() + (u64)(wait_ms > 0 ? wait_ms : 0) * 1000000ull;
    u32 want = mg_java_text_sent();
    bool ok;
    mg_lock_acquire(&T.lock);
    if (!T.begun) {
        mg_cond_init(&T.told);
        T.begun = true;
    }
    ok = T.when && (i32)(T.serial - want) >= 0 && mg_time_monotonic_ns() - T.when < STANDS_NS;
    if (!ok && wait_ms > 0) {
        mg_lock_release(&T.lock);
        want = mg_java_text_ask();
        mg_lock_acquire(&T.lock);
        while (want && !(ok = T.when && (i32)(T.serial - want) >= 0)) {
            const u64 now = mg_time_monotonic_ns();
            if (now >= end) break;
            mg_cond_wait_ns(&T.told, &T.lock, end - now);
        }
    }
    if (ok) *out = T.s;
    mg_lock_release(&T.lock);
    return ok;
}

static const mg_jhle k_text[] = {
    { "megler/TextState", "wanted", NULL, TextState_wanted },
    { "megler/TextState", "told", NULL, TextState_told },
    { NULL, NULL, NULL, NULL }
};

const mg_jhle *mg_java_text_natives(void) { return k_text; }
