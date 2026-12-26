/*
 * A channel between two processes: an app's and Google Play services' own (docs/MICROG.md, "A process of their own"). On
 * Windows 10 Mobile they are two packages, each in an app container of its own, and what both reach is the publisher's
 * shared folder: the channel is a file there (the host's mg_xfile), mapped by both, and its byte-range locks are the signals.
 *
 * The client (the app) makes the file and holds its bytes first; the server (Google Play services' process) attaches to it.
 * The file has MG_IPC_SLOTS slots, each a place for one exchange at a time: the first MG_IPC_UP for the client's calls (the
 * server has a thread on each), the rest for the server's calls back (the client has a thread on each). On a slot the two
 * sides take turns: one sends a message (mg_ipc_send), the other receives it (mg_ipc_receive) and sends the next -- an
 * answer, or a call back of its own (a binder call made while it serves one, as Binder runs it on the waiting thread) --
 * and so on. A message longer than a slot goes in pieces, each let through by the receiver. The last slot of each direction is
 * for the messages of the streams alone (megler.IpcFd: a pipe between the two processes), which the receiver only puts by: a
 * call that waits for a stream's data, on any other slot, never keeps it from coming.
 *
 * How a slot signals (each step is one byte's lock): every slot has two bytes for each direction, and the sender in a
 * direction holds one of them. To send it takes the other (free: the receiver let it go as it woke the last time) and lets
 * the one it held go; the receiver, waiting on that one, wakes, lets it go at once and reads. A byte let go before the other
 * side waits on it is simply free when it asks: no signal is lost. The turns keep each take from waiting.
 *
 * Each side holds a byte of its own for as long as it lives, and Windows (or Linux) lets a process's locks go when it ends,
 * however it ends: mg_ipc_watch waits on the other's, and a side waiting on a slot is woken too, finds no message, and the
 * channel is dead (mg_ipc_dead).
 *
 * MG_IPC_TRACE (in the environment): each signal and wake said on stderr, with the slot, the direction, the byte and the
 * pieces' numbers -- what tells a lost turn from a busy other side.
 */
#ifndef MG_IPC_H
#define MG_IPC_H

#include "../host/mg_host.h"

enum { MG_IPC_UP = 9, MG_IPC_DOWN = 5, MG_IPC_SLOTS = MG_IPC_UP + MG_IPC_DOWN };

typedef struct mg_ipc mg_ipc;

/* The version of the file's layout: a server takes a file of its own version alone (mg_ipc_attach). */
u32 mg_ipc_version(void);
/*
 * The client: the file at `host_path` made afresh, its bytes held. NULL with *err where the host has no such files. `level` is
 * what this side can read of the messages (megler.Ipc's own number): two apps' packages may be of two versions of Megler's, and
 * each side asks the other's (mg_ipc_peer_level) before it sends what an earlier one did not know.
 */
mg_ipc *mg_ipc_create(const char *host_path, u32 uid, u32 level, int *err);
/* The server: attached to a client's file, its bytes held, the client told. NULL where the file is not a live client's. */
mg_ipc *mg_ipc_attach(const char *host_path, u32 uid, u32 level, int *err);
/* The client: whether the server attached within `timeout_ms`. */
bool mg_ipc_ready(mg_ipc *c, u32 timeout_ms);
bool mg_ipc_is_server(const mg_ipc *c);
/* One of this side's slots for a call of its own (the client's first MG_IPC_UP, the server's last MG_IPC_DOWN, but the last of
   them), or for `stream` that last one: free, waited for; -1 when the channel is dead. Given back by mg_ipc_slot_give. */
int mg_ipc_slot_take(mg_ipc *c, bool stream);
void mg_ipc_slot_give(mg_ipc *c, int slot);
/* A message on a slot, this side's turn; false when the channel is dead. */
bool mg_ipc_send(mg_ipc *c, int slot, const void *msg, size_t n);
/* The other side's message on a slot, waited for (malloc'd, *n bytes); NULL when the channel is dead. */
u8 *mg_ipc_receive(mg_ipc *c, int slot, size_t *n);
/* Returns when the other side has ended (or this one is closed). A server's takes away the file its client left. */
void mg_ipc_watch(mg_ipc *c);
/* The channel's file at the path taken away where its client is gone (and no server was there to do it); false where one has it. */
bool mg_ipc_sweep(const char *host_path);
bool mg_ipc_dead(const mg_ipc *c);
u32 mg_ipc_peer_pid(const mg_ipc *c);
u32 mg_ipc_peer_uid(const mg_ipc *c);
u32 mg_ipc_peer_level(const mg_ipc *c);
/*
 * A word of this side's (megler.Importance: what its process is to the system now) that the other side reads as it is at that
 * moment, whatever messages are on their way and however long either process was suspended; 0 until the first is said.
 */
void mg_ipc_say(mg_ipc *c, u32 word);
u32 mg_ipc_said(mg_ipc *c);
/* This side's end: its bytes let go (the other side learns it), the file unmapped. The client's file is removed. */
void mg_ipc_close(mg_ipc *c);

#endif
