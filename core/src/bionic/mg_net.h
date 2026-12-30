/*
 * What the network's two files share: mg_net.c (sockets) and mg_netdb.c
 * (names, addresses, interfaces). Android's numbers and structures here are
 * bionic's for 32-bit ARM, which are Linux's.
 */
#ifndef MG_NET_H
#define MG_NET_H

#include "mg_bionic.h"

#ifdef __cplusplus
extern "C" {
#endif

/* What went over the app's sockets since the process started: bytes and calls received, bytes and calls sent (mg_net.c). */
void mg_net_traffic(i64 out[4]);

/*
 * What the streams of android.net.LocalSocket send and receive (megler.Native.socketSend, socketReceive): a message of one piece with `count` descriptors
 * to go with it (0: none), or what there is with the descriptors that came with it (`most` at most, those past it closed), which are the app's from then on:
 * how many bytes, 0 at the end, -errno for what failed. A signal's handler that ran meanwhile does not end the call.
 */
i32 mg_net_send_fds(int fd, const void *buf, u32 n, const int *fds, int count);
i32 mg_net_recv_fds(int fd, void *buf, u32 n, int *fds, int most, int *count);

#define G_AF_UNSPEC 0
#define G_AF_UNIX 1
#define G_AF_INET 2
#define G_AF_INET6 10
#define G_AF_NETLINK 16
#define G_AF_PACKET 17

#define G_SOCK_STREAM 1
#define G_SOCK_DGRAM 2
#define G_SOCK_RAW 3
#define G_SOCK_SEQPACKET 5

/* sockaddr_in is 16 bytes, sockaddr_in6 28, sockaddr_un 110, sockaddr_storage 128. */
#define G_SIN_LEN 16u
#define G_SIN6_LEN 28u

/*
 * Android's sockaddr from the host's, into `out` (room for 28 bytes): its
 * length. `v6`: as a socket of AF_INET6 has its addresses, an IPv4 one written
 * ::ffff:a.b.c.d. A host address with no family is the wildcard of `v6`'s.
 */
/* The address as Android's struct sockaddr_in6 or sockaddr_in at `out`, and its length: G_SIN6_LEN or G_SIN_LEN bytes, nothing written after them. */
u32 mg_net_sockaddr_out(const mg_sockaddr *a, bool v6, u8 *out);
/* The host's sockaddr from Android's: 0, or the errno for one that is not an internet address (EINVAL, EAFNOSUPPORT). AF_UNSPEC: family 0. */
int mg_net_sockaddr_in(const void *sa, u32 len, mg_sockaddr *a);
/* The flag trace-net: whether it is on, and a line of it (mg_net.c). */
bool mg_net_trace_wanted(void);
/* megler_set_push_elsewhere (mg_netdb.c). */
void mg_net_push_elsewhere(bool on);
void mg_net_trace(const char *fmt, ...) MG_PRINTF(1, 2);
/* Into a buffer the app gave with its length: as much as fits; *len then says how long the whole was. */
void mg_net_give(const u8 *what, u32 n, void *out, u32 *len);

/* The host's interfaces under the names Android gives them: lo, wlan0, eth0, rmnet0. */
typedef struct mg_gif {
    char name[16];
    mg_netif host;
} mg_gif;
/*
 * A malloc'd array, the loopback first, and how many. Interfaces of the host's that Android would not have (tunnels of its own, ones
 * that are down) are left out. When the host will not list them, the loopback alone (and the log says so once).
 */
int mg_net_interfaces_android(mg_gif **out);
/* Android's IFF_* flags of an interface. */
u32 mg_net_if_flags(const mg_gif *f);
/* The ioctls that ask about interfaces (SIOCGIFCONF, SIOCGIFFLAGS and the rest): 0, -1 with errno set, or -2 for a request that is not one of them. */
int mg_net_if_ioctl(unsigned request, void *arg);
/*
 * NETLINK_ROUTE (mg_netdb.c): what Linux's kernel answers the messages an app sent it on a socket of AF_NETLINK, `put` called
 * once for each datagram of the answer, in their order. `pid`: the socket's port number, which every answer carries.
 */
void mg_net_rtnetlink(const u8 *req, u32 n, u32 pid, void (*put)(void *to, const u8 *msg, u32 len), void *to);
/*
 * The answer android_res_nquery's descriptor gives for a query (mg_netdb.c), as a DNS server writes it, from what the host's
 * resolver said of the name of its first question: `host_eai` MG_EAI_*, and the addresses it gave. *out is malloc'd, *rcode
 * the answer's; its length, or -1 (and *out NULL) when `query` is no query. For the tests, which give it outcomes a resolver
 * gives only now and then.
 */
int mg_net_dns_answer(const u8 *query, u32 qlen, int host_eai, const mg_sockaddr *addrs, int count, u8 **out, int *rcode);

#ifdef __cplusplus
}
#endif

#endif
