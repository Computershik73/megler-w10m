/*
 * What the core's tests (core/tests) ask of Windows itself, past the layer, in a desktop build: they are in the core's ELF there, which has
 * no such calls of its own. For Megler.exe as well as for the test program: the app's core has the tests too.
 *
 * Compiled only into the desktop builds (MG_ELF_HOST).
 */
#if defined(MG_ELF_HOST)

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <winsock2.h>
#include <windows.h>

/*
 * Whether Windows tells a plain socket now that nobody listens where its datagram went: 1 or 0 (core/tests/mg_net_tests.c, which has
 * the same for the builds whose tests are Windows' own code). Called by the ELF beside this program.
 */
int mg_test_plain_refusal(void)
{
    SOCKET c = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP), d = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    struct sockaddr_in a = { 0 };
    DWORD ms = 20;
    int len = sizeof(a), told = 0;
    char b;
    BOOL there;
    a.sin_family = AF_INET;
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    there = bind(d, (struct sockaddr *)&a, len) == 0 && getsockname(d, (struct sockaddr *)&a, &len) == 0;
    closesocket(d);
    if (there && setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, (const char *)&ms, sizeof(ms)) == 0 && connect(c, (struct sockaddr *)&a, len) == 0 &&
        send(c, "x", 1, 0) == 1 && recv(c, &b, 1, 0) < 0)
        told = WSAGetLastError() == WSAECONNRESET;
    closesocket(c);
    return told;
}

/* Whether every block of the process's heap is as the heap left it: 0 where something was written past the end of one (core/tests/mg_gfx_tests.h). */
#if WINAPI_FAMILY_PARTITION(WINAPI_PARTITION_DESKTOP)
int mg_test_heap_whole(void) { return HeapValidate(GetProcessHeap(), 0, NULL) != 0; }
#else
/* (In a package, which has the tests and never runs them: the SDK keeps HeapValidate from an app.) */
int mg_test_heap_whole(void) { return 1; }
#endif

#endif
