/*
 * A process of the app's copied, on Windows: what fork(2) is made of here (bionic/mg_proc.c), and the probe of what
 * Windows lets an app's process do about a copy of itself (the flag fork-probe).
 *
 * Windows has no fork, but its kernel has always been able to copy a process: ntdll's RtlCloneUserProcess asks
 * NtCreateUserProcess for a process with no program of its own, made from the caller's address space -- each private
 * page shared copy-on-write, each view handed down as its inheritance says (ViewShare: the same section's pages, ViewUnmap:
 * none) -- with one thread, which goes on from the call as the caller does, the call answering STATUS_PROCESS_CLONED
 * (0x129) there and STATUS_SUCCESS in the parent. The probe finds out whether an app container lets it be done, and what
 * then works in the copy.
 */
#if defined(_WIN32)

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>

#include "mg_host.h"

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#if defined(WINAPI_FAMILY) && (WINAPI_FAMILY == WINAPI_FAMILY_APP)
#define MG_UWP 1
/* Left out of the app partition by the SDK's headers, in every Windows 10's kernelbase. */
WINBASEAPI HMODULE WINAPI GetModuleHandleW(LPCWSTR lpModuleName);
WINBASEAPI DWORD WINAPI GetModuleFileNameW(HMODULE hModule, LPWSTR lpFilename, DWORD nSize);
WINBASEAPI PVOID WINAPI AddVectoredExceptionHandler(ULONG First, PVECTORED_EXCEPTION_HANDLER Handler);
WINBASEAPI ULONG WINAPI RemoveVectoredExceptionHandler(PVOID Handle);
#else
#define MG_UWP 0
#endif

typedef LONG mg_ntstatus;

/* ntdll's own, by name: none of them is in an app's import libraries. */
typedef struct {
    HANDLE process, thread;
} mg_client_id;
typedef struct {
    ULONG length;
    HANDLE process;
    HANDLE thread;
    mg_client_id client;
    u8 image[0x80];           /* SECTION_IMAGE_INFORMATION, 0x30 or 0x40 bytes: room for either */
} mg_rtl_process_info;
typedef struct {
    HANDLE process;
    HANDLE thread;
    mg_client_id client;
} mg_reflection_info;

typedef mg_ntstatus(NTAPI *rtl_clone_fn)(ULONG flags, PVOID process_sd, PVOID thread_sd, HANDLE debug_port, mg_rtl_process_info *info);
typedef mg_ntstatus(NTAPI *rtl_reflect_fn)(HANDLE process, ULONG flags, PVOID start, PVOID context, HANDLE event, mg_reflection_info *info);
typedef mg_ntstatus(NTAPI *nt_create_process_ex_fn)(PHANDLE process, ACCESS_MASK access, PVOID attributes, HANDLE parent, ULONG flags,
                                                    HANDLE section, HANDLE debug_port, HANDLE token, ULONG reserved);
typedef mg_ntstatus(NTAPI *nt_vm_fn)(HANDLE process, PVOID base, PVOID buffer, SIZE_T size, PSIZE_T done);
typedef mg_ntstatus(NTAPI *nt_terminate_fn)(HANDLE process, mg_ntstatus status);
typedef mg_ntstatus(NTAPI *nt_resume_fn)(HANDLE thread, PULONG count);
typedef mg_ntstatus(NTAPI *nt_context_fn)(HANDLE thread, PCONTEXT context);
typedef mg_ntstatus(NTAPI *nt_create_thread_ex_fn)(PHANDLE thread, ACCESS_MASK access, PVOID attributes, HANDLE process, PVOID start,
                                                   PVOID arg, ULONG flags, SIZE_T zero_bits, SIZE_T stack, SIZE_T max_stack, PVOID list);
typedef mg_ntstatus(NTAPI *nt_query_process_fn)(HANDLE process, ULONG what, PVOID out, ULONG size, PULONG got);
typedef mg_ntstatus(NTAPI *nt_query_job_fn)(HANDLE job, ULONG what, PVOID out, ULONG size, PULONG got);
typedef mg_ntstatus(NTAPI *nt_dup_fn)(HANDLE from_process, HANDLE from, HANDLE to_process, PHANDLE to, ACCESS_MASK access, ULONG attributes,
                                      ULONG options);
typedef mg_ntstatus(NTAPI *nt_map_view_fn)(HANDLE section, HANDLE process, PVOID *base, ULONG_PTR zero_bits, SIZE_T commit,
                                           PLARGE_INTEGER offset, PSIZE_T size, DWORD inherit, ULONG type, ULONG protect);
typedef mg_ntstatus(NTAPI *nt_close_fn)(HANDLE h);
typedef mg_ntstatus(NTAPI *nt_set_object_fn)(HANDLE h, ULONG what, PVOID info, ULONG size);
typedef mg_ntstatus(NTAPI *nt_wait_fn)(HANDLE h, BOOLEAN alertable, PLARGE_INTEGER timeout);
typedef mg_ntstatus(NTAPI *nt_delay_fn)(BOOLEAN alertable, PLARGE_INTEGER interval);
typedef mg_ntstatus(NTAPI *nt_open_process_fn)(PHANDLE process, ACCESS_MASK access, PVOID attributes, mg_client_id *client);
typedef void(NTAPI *rtl_void_fn)(void);
typedef mg_ntstatus(NTAPI *nt_query_vm_fn)(HANDLE process, PVOID base, int what, PVOID out, SIZE_T size, PSIZE_T got);
typedef mg_ntstatus(NTAPI *nt_alloc_vm_fn)(HANDLE process, PVOID *base, ULONG_PTR zero_bits, PSIZE_T size, ULONG type, ULONG protect);
typedef mg_ntstatus(NTAPI *nt_protect_vm_fn)(HANDLE process, PVOID *base, PSIZE_T size, ULONG protect, PULONG old);

static struct {
    HMODULE ntdll;
    rtl_clone_fn clone;
    rtl_reflect_fn reflect;
    rtl_void_fn prepare, complete;
    nt_create_process_ex_fn create_process_ex;
    nt_vm_fn read_vm, write_vm;
    nt_terminate_fn terminate;
    nt_resume_fn resume;
    nt_context_fn get_context;
    nt_create_thread_ex_fn create_thread_ex;
    nt_query_process_fn query_process;
    nt_query_job_fn query_job;
    nt_dup_fn dup;
    nt_map_view_fn map_view;
    nt_close_fn close;
    nt_set_object_fn set_object;
    nt_wait_fn wait;
    nt_delay_fn delay;
    nt_open_process_fn open_process;
    nt_query_vm_fn query_vm;
    nt_alloc_vm_fn alloc_vm;
    nt_protect_vm_fn protect_vm;
} nt;

static void nt_find(void)
{
    static volatile LONG done;
    HMODULE h;
    if (done) return;
    h = GetModuleHandleW(L"ntdll.dll");
    nt.ntdll = h;
    if (h) {
        nt.clone = (rtl_clone_fn)(void *)GetProcAddress(h, "RtlCloneUserProcess");
        nt.reflect = (rtl_reflect_fn)(void *)GetProcAddress(h, "RtlCreateProcessReflection");
        nt.prepare = (rtl_void_fn)(void *)GetProcAddress(h, "RtlPrepareForProcessCloning");
        nt.complete = (rtl_void_fn)(void *)GetProcAddress(h, "RtlCompleteProcessCloning");
        nt.create_process_ex = (nt_create_process_ex_fn)(void *)GetProcAddress(h, "NtCreateProcessEx");
        nt.read_vm = (nt_vm_fn)(void *)GetProcAddress(h, "NtReadVirtualMemory");
        nt.write_vm = (nt_vm_fn)(void *)GetProcAddress(h, "NtWriteVirtualMemory");
        nt.terminate = (nt_terminate_fn)(void *)GetProcAddress(h, "NtTerminateProcess");
        nt.resume = (nt_resume_fn)(void *)GetProcAddress(h, "NtResumeThread");
        nt.get_context = (nt_context_fn)(void *)GetProcAddress(h, "NtGetContextThread");
        nt.create_thread_ex = (nt_create_thread_ex_fn)(void *)GetProcAddress(h, "NtCreateThreadEx");
        nt.query_process = (nt_query_process_fn)(void *)GetProcAddress(h, "NtQueryInformationProcess");
        nt.query_job = (nt_query_job_fn)(void *)GetProcAddress(h, "NtQueryInformationJobObject");
        nt.dup = (nt_dup_fn)(void *)GetProcAddress(h, "NtDuplicateObject");
        nt.map_view = (nt_map_view_fn)(void *)GetProcAddress(h, "NtMapViewOfSection");
        nt.close = (nt_close_fn)(void *)GetProcAddress(h, "NtClose");
        nt.set_object = (nt_set_object_fn)(void *)GetProcAddress(h, "NtSetInformationObject");
        nt.wait = (nt_wait_fn)(void *)GetProcAddress(h, "NtWaitForSingleObject");
        nt.delay = (nt_delay_fn)(void *)GetProcAddress(h, "NtDelayExecution");
        nt.open_process = (nt_open_process_fn)(void *)GetProcAddress(h, "NtOpenProcess");
        nt.query_vm = (nt_query_vm_fn)(void *)GetProcAddress(h, "NtQueryVirtualMemory");
        nt.alloc_vm = (nt_alloc_vm_fn)(void *)GetProcAddress(h, "NtAllocateVirtualMemory");
        nt.protect_vm = (nt_protect_vm_fn)(void *)GetProcAddress(h, "NtProtectVirtualMemory");
    }
    InterlockedExchange(&done, 1);
}

#define MG_STATUS_PROCESS_CLONED 0x00000129
#define MG_CLONE_SUSPENDED 0x1
#define MG_CLONE_INHERIT_HANDLES 0x2

/* A handle made inheritable where it is, its value kept (ObjectHandleFlagInformation: SetHandleInformation is not an app's). */
static bool handle_inherit(HANDLE h)
{
    struct {
        BOOLEAN inherit, protect_from_close;
    } flags = { TRUE, FALSE };
    return nt.set_object && nt.set_object(h, 4, &flags, (ULONG)sizeof(flags)) >= 0;
}

/*
 * Locks of ntdll's own that a copy starts with held, for good, on an older Windows. RtlCloneUserProcess takes ntdll's locks
 * before the copy is made and lets them go on both sides after; the child cannot release one as its owner, so each is written
 * 1 (a held SRW lock with nobody waiting) and released. Windows 10 Mobile 15254's writes that 1 to two of them and goes on
 * without the release: the lock over ntdll's read-only-after-start data (LdrpMrdataLock, ntdll+0xf17cc there) and the
 * protected policies' (+0xf2824). The first is taken by AddVectoredExceptionHandler, by the function tables (RtlAddFunctionTable)
 * and by the loader: a copy that came to any of them waited for ever (the HP Elite x3, 2026-12-22: 20 copies of 20).
 *
 * Neither lock has a name to be found by, and each build has them elsewhere. So the parent keeps ntdll's data as it is just
 * before the copy, and the copy releases what was 0 then and is 1 now -- nothing else runs in it, and the locks the clone did
 * release are 0 again. What a copy finds it tells its parent, for the copies after: a lock another thread held at the moment
 * the data was kept is then known all the same. A Windows with RtlPrepareForProcessCloning (the PC's) has no such lock left.
 */
enum { CLONE_LOCKS = 8 };
static struct {
    u8 *data;                       /* ntdll's .data */
    size_t size;
    u8 *kept;
    volatile LONG known[CLONE_LOCKS];     /* offsets in it, each + 1 */
} g_clone_locks;

static void handler_locks_find(void);
static int handler_locks_mend(void);

static void clone_locks_keep(void)
{
    handler_locks_find();
    if (nt.prepare || !nt.ntdll) return;
    if (!g_clone_locks.data) {
        const u8 *base = (const u8 *)nt.ntdll;
        const IMAGE_NT_HEADERS *h = (const IMAGE_NT_HEADERS *)(base + ((const IMAGE_DOS_HEADER *)base)->e_lfanew);
        const IMAGE_SECTION_HEADER *s = IMAGE_FIRST_SECTION(h);
        int i;
        for (i = 0; i < h->FileHeader.NumberOfSections; i++)
            if (!memcmp(s[i].Name, ".data\0\0", 8)) {
                g_clone_locks.size = s[i].Misc.VirtualSize & ~(sizeof(void *) - 1);
                g_clone_locks.kept = (u8 *)malloc(g_clone_locks.size);
                if (g_clone_locks.kept) g_clone_locks.data = (u8 *)nt.ntdll + s[i].VirtualAddress;
            }
    }
    if (g_clone_locks.data) memcpy(g_clone_locks.kept, g_clone_locks.data, g_clone_locks.size);
}

/* In the copy, before anything else: the locks left held released. Their offsets in ntdll go to `offs`; the number is returned. */
static int clone_locks_mend(HANDLE parent, u32 *offs, int max)
{
    size_t o;
    int at_off = 0, n = handler_locks_mend();
    memset(offs, 0, (size_t)max * sizeof(*offs));
    if (nt.prepare || !g_clone_locks.data) return n;
    for (o = 0; o < g_clone_locks.size; o += sizeof(void *)) {
        volatile ULONG_PTR *w = (volatile ULONG_PTR *)(g_clone_locks.data + o);
        int k, at = -1;
        bool known = false;
        if (*w != 1) continue;
        for (k = 0; k < CLONE_LOCKS; k++) {
            if (g_clone_locks.known[k] == (LONG)o + 1) known = true;
            else if (!g_clone_locks.known[k] && at < 0) at = k;
        }
        if (!known && *(const ULONG_PTR *)(g_clone_locks.kept + o)) continue;
        ReleaseSRWLockExclusive((PSRWLOCK)w);
        if (at_off < max) offs[at_off++] = (u32)(g_clone_locks.data + o - (u8 *)nt.ntdll);
        n++;
        if (!known && at >= 0) {
            LONG v = (LONG)o + 1;
            SIZE_T done;
            g_clone_locks.known[at] = v;
            if (parent && nt.write_vm) nt.write_vm(parent, (PVOID)&g_clone_locks.known[at], &v, sizeof(v), &done);
        }
    }
    return n;
}

/*
 * The locks over ntdll's two lists of vectored handlers, which the clone does not take: every exception takes the first
 * list's twice for each handler it asks, and the layer has exceptions all along (its libraries' code filled as touched). A copy
 * made while another thread was at it had the lock held, or held with others waiting, by threads that are not in it, and
 * waited for ever at its own first exception (the HP Elite x3, 2026-12-22: 2 copies of 79 of an app's process).
 *
 * The lists' heads are { the lock's address, the list } one after the other in ntdll's .mrdata, reached from a handler's own
 * node: the list is a ring, and its one entry inside ntdll is the head. Found once, in the parent. In the copy both are
 * free: its one thread is not in the walk (the lock is let go of while a handler runs, so a fork from one holds it neither).
 */
static volatile ULONG_PTR *volatile g_handler_locks[2];

static LONG CALLBACK no_handler(EXCEPTION_POINTERS *info)
{
    (void)info;
    return EXCEPTION_CONTINUE_SEARCH;
}

static void handler_locks_find(void)
{
    static volatile LONG looked;
    const u8 *base = (const u8 *)nt.ntdll, *end;
    const IMAGE_NT_HEADERS *h;
    LIST_ENTRY *node, *e;
    volatile ULONG_PTR *volatile found[2] = { NULL, NULL };
    int i, k;
    if (!base || InterlockedCompareExchange(&looked, 1, 0) != 0) return;
    h = (const IMAGE_NT_HEADERS *)(base + ((const IMAGE_DOS_HEADER *)base)->e_lfanew);
    end = base + h->OptionalHeader.SizeOfImage;
    node = (LIST_ENTRY *)AddVectoredExceptionHandler(0, no_handler);
    if (!node) return;
    /* (A layout that is another's, or a node freed under the walk, faults at worst: then the locks are left alone.) */
    __try {
    for (e = node->Flink, i = 0; e && e != node && i < 256; e = e->Flink, i++) {
        if ((const u8 *)e < base || (const u8 *)e >= end) continue;
        for (k = 0; k < 2; k++) {
            /* The head's list entry, the lock's address before it; the second list's is the next such triple. */
            void *const *head = (void *const *)e - 1 + 3 * k;
            const u8 *lock = (const u8 *)head[0];
            if (lock < base || lock >= end - sizeof(void *) || ((mg_addr)lock & (sizeof(void *) - 1))) break;
            if (((LIST_ENTRY *)head[1])->Blink != (LIST_ENTRY *)(head + 1)) break;
            found[k] = (volatile ULONG_PTR *)(mg_addr)lock;
        }
        break;
    }
    } __except (EXCEPTION_EXECUTE_HANDLER) {
        found[0] = found[1] = NULL;
    }
    g_handler_locks[0] = found[0];
    g_handler_locks[1] = found[1];
    RemoveVectoredExceptionHandler(node);
}

/* In the copy, before anything that may fault. The number that were held is returned. */
static int handler_locks_mend(void)
{
    int k, n = 0;
    for (k = 0; k < 2; k++)
        if (g_handler_locks[k] && *g_handler_locks[k]) {
            *g_handler_locks[k] = 0;
            n++;
        }
    return n;
}

/* --------------------------------------------------------------- the probe */

/*
 * What parent and child share, in a view of a section both have (ViewShare): the child's lines, and the steps of their
 * exchange. Written with no help from the C library on the child's side: what of the C runtime still works in a copy is
 * one of the questions.
 */
enum { PROBE_TEXT = 60000 };
struct probe_shared {
    volatile LONG phase;            /* 1 the child is waiting for the parent's look at its memory, 2 the parent has looked */
    volatile LONG child_marker;     /* written by the child: the view shared */
    volatile LONG len;
    volatile LONG stress_held;      /* copies under load that had the vectored handlers' lock held */
    volatile LONG stress_said;      /* copies under load that said their exception (the first two) */
    volatile LONG mark;             /* how far a copy of one step came (probe_steps): 1 there, 2 its views made again, 3 the step done */
    char text[PROBE_TEXT];
};

struct probe {
    struct probe_shared *shared;
    HANDLE parent;                  /* the parent's own process, an inheritable handle given before the clone */
    void *unmap_view;               /* a view the child must not have (ViewUnmap) */
    volatile LONG *private_word;    /* private memory: 0x1234 before the clone */
    volatile LONG parent_word;      /* the child writes 0x600D through `parent` */
    volatile LONG *copy_view;       /* a copy-on-write view the parent wrote before the clone */
    void *parent_teb;
    DWORD tls_slot;
    WCHAR dirs[2][600];
    DWORD parent_pid;
    HANDLE inherited_socket;        /* a connected TCP socket of the parent's, made inheritable */
};

static struct probe g_probe;
static volatile LONG g_probe_thread_ran;

static void put(const char *s)
{
    struct probe_shared *sh = g_probe.shared;
    LONG n = sh->len;
    while (*s && n < PROBE_TEXT - 2) sh->text[n++] = *s++;
    sh->text[n] = 0;
    sh->len = n;
}

static void put_hex(u64 v)
{
    char b[20];
    int i = 0, j;
    char r[20];
    do { b[i++] = "0123456789abcdef"[v & 15]; v >>= 4; } while (v && i < 16);
    for (j = 0; j < i; j++) r[j] = b[i - 1 - j];
    r[i] = 0;
    put("0x");
    put(r);
}

static void put_dec(u64 v)
{
    char b[24];
    int i = 23;
    b[i] = 0;
    do { b[--i] = (char)('0' + v % 10); v /= 10; } while (v && i > 0);
    put(b + i);
}

static DWORD WINAPI probe_thread(LPVOID arg)
{
    (void)arg;
    InterlockedExchange(&g_probe_thread_ran, 1);
    return 7;
}

static VOID CALLBACK probe_work(PTP_CALLBACK_INSTANCE instance, PVOID arg, PTP_WORK work)
{
    (void)instance;
    (void)arg;
    (void)work;
    InterlockedExchange(&g_probe_thread_ran, 1);
}

static void probe_sleep_ms(u32 ms)
{
    LARGE_INTEGER t;
    t.QuadPart = -(LONGLONG)ms * 10000;
    if (nt.delay) nt.delay(FALSE, &t);
}

static void probe_file(const WCHAR *dir, const char *what)
{
    WCHAR path[700];
    size_t n = wcslen(dir);
    HANDLE h;
    DWORD done = 0;
    char buf[8] = { 0 };
    if (n + 32 >= MG_COUNT(path)) return;
    memcpy(path, dir, n * sizeof(WCHAR));
    memcpy(path + n, L"\\fork-probe-child.txt", 22 * sizeof(WCHAR));
    put("child: a file in ");
    put(what);
    put(": ");
    h = CreateFile2(path, GENERIC_READ | GENERIC_WRITE, 0, CREATE_ALWAYS, NULL);
    if (h == INVALID_HANDLE_VALUE) {
        put("not made, error ");
        put_dec(GetLastError());
        put("\n");
        return;
    }
    put(WriteFile(h, "child", 5, &done, NULL) && done == 5 ? "written" : "not written");
    {
        LARGE_INTEGER zero;
        zero.QuadPart = 0;
        SetFilePointerEx(h, zero, NULL, FILE_BEGIN);
    }
    put(ReadFile(h, buf, 5, &done, NULL) && done == 5 && !memcmp(buf, "child", 5) ? ", read back" : ", not read back");
    CloseHandle(h);
    put(DeleteFileW(path) ? ", deleted\n" : ", not deleted\n");
}

static DWORD process_exit_code(HANDLE process);

/* The child's steps after the exchange, each under an exception handler of its own: one that faults is said, and the next runs. */
/*
 * A clone is given no view whose inheritance is ViewUnmap, and the system maps such views into every process: the CSR's
 * shared section (PEB.ReadOnlySharedMemoryBase; KernelBase's BaseStaticServerData points into it, and GetLocalTime,
 * GetTimeZoneInformation, GetWindowsDirectory and GetSystemDirectory read it -- in a copy each one faults, and in Megler's
 * packaged process a DLL's thread attach did so at every new thread of a copy), and others. So in the copy every mapped
 * view of the parent's whose addresses are free here is made again as private memory at the same place, its committed
 * pages the parent's bytes (read through the parent's handle) with their protection: a snapshot, which is what the
 * system's read-only views need. Views of the app's own are ViewShare and are there already. A view with a writable page
 * is left out (a graphics driver's, the compositor's: shared with another process, which a snapshot would only pretend to
 * be; the copy has no use for them), and it is said in `names` as w:<address>+<size>. Up to `cap` bytes; the number of
 * views made again is returned, their size in *bytes.
 */
static int clone_views_mend(HANDLE parent, size_t cap, u64 *bytes, char *names, size_t names_size)
{
    MEMORY_BASIC_INFORMATION pm, cm, rm;
    HANDLE self = GetCurrentProcess();
    mg_addr a = 0;
    SIZE_T got;
    int n = 0;
    size_t used = 0;
    *bytes = 0;
    if (names_size) names[0] = 0;
    if (!parent || !nt.query_vm || !nt.alloc_vm || !nt.protect_vm || !nt.read_vm) return -1;
    while (nt.query_vm(parent, (PVOID)a, 0, &pm, sizeof(pm), &got) >= 0) {
        mg_addr alloc = (mg_addr)pm.AllocationBase, end = (mg_addr)pm.BaseAddress + pm.RegionSize, r;
        if (end <= a) break;
        if (pm.State != MEM_FREE && pm.Type == MEM_MAPPED && (mg_addr)pm.BaseAddress == alloc &&
            nt.query_vm(self, (PVOID)alloc, 0, &cm, sizeof(cm), &got) >= 0 && cm.State == MEM_FREE) {
            /* The whole view: every region of the parent's that has this allocation base. */
            mg_addr view_end = end;
            PVOID at = (PVOID)alloc;
            SIZE_T size;
            while (nt.query_vm(parent, (PVOID)view_end, 0, &rm, sizeof(rm), &got) >= 0 && (mg_addr)rm.AllocationBase == alloc &&
                   rm.State != MEM_FREE)
                view_end = (mg_addr)rm.BaseAddress + rm.RegionSize;
            size = (SIZE_T)(view_end - alloc);
            {
                /* Any writable page: left out. */
                bool writable = false;
                for (r = alloc; r < view_end && !writable && nt.query_vm(parent, (PVOID)r, 0, &rm, sizeof(rm), &got) >= 0;
                     r = (mg_addr)rm.BaseAddress + rm.RegionSize)
                    writable = rm.State == MEM_COMMIT && ((rm.Protect & 0xFF) == PAGE_READWRITE || (rm.Protect & 0xFF) == PAGE_EXECUTE_READWRITE);
                if (writable) {
                    if (names_size) {
                        size_t l = strlen(names);
                        snprintf(names + l, names_size - l, "%sw:%llx+%lluK", l ? " " : "", (unsigned long long)alloc,
                                 (unsigned long long)(size >> 10));
                    }
                    a = view_end > end ? view_end : end;
                    continue;
                }
            }
            if ((mg_addr)cm.BaseAddress + cm.RegionSize >= view_end && used + size <= cap &&
                nt.alloc_vm(self, &at, 0, &size, MEM_RESERVE, PAGE_NOACCESS) >= 0 && at == (PVOID)alloc) {
                for (r = alloc; r < view_end && nt.query_vm(parent, (PVOID)r, 0, &rm, sizeof(rm), &got) >= 0;
                     r = (mg_addr)rm.BaseAddress + rm.RegionSize) {
                    ULONG prot = rm.Protect & 0xFF, old;
                    PVOID ra = rm.BaseAddress;
                    SIZE_T rs = rm.RegionSize, done = 0;
                    if (rm.State != MEM_COMMIT || prot == PAGE_NOACCESS || !prot || (rm.Protect & PAGE_GUARD)) continue;
                    if (nt.alloc_vm(self, &ra, 0, &rs, MEM_COMMIT, PAGE_READWRITE) < 0) continue;
                    nt.read_vm(parent, rm.BaseAddress, rm.BaseAddress, rm.RegionSize, &done);
                    if (prot == PAGE_WRITECOPY) prot = PAGE_READONLY;
                    if (prot == PAGE_EXECUTE_WRITECOPY) prot = PAGE_EXECUTE_READ;
                    if (prot != PAGE_READWRITE) nt.protect_vm(self, &ra, &rs, prot, &old);
                }
                if (names_size) {
                    size_t l = strlen(names);
                    snprintf(names + l, names_size - l, "%s%llx+%lluK", l ? " " : "", (unsigned long long)alloc,
                             (unsigned long long)(size >> 10));
                }
                used += size;
                *bytes += size;
                n++;
            }
            end = view_end > end ? view_end : end;
        }
        a = end;
    }
    return n;
}

static int system_view_calls(void)
{
    int mask = 0, i;
    for (i = 0; i < 3; i++) {
        __try {
            SYSTEMTIME st;
            TIME_ZONE_INFORMATION tz;
            WCHAR b[MAX_PATH];
            if (i == 0) GetLocalTime(&st);
            else if (i == 1) GetTimeZoneInformation(&tz);
            else GetSystemDirectoryW(b, MAX_PATH);
        } __except (EXCEPTION_EXECUTE_HANDLER) {
            mask |= 1 << i;
        }
    }
    return mask;
}

static void step_views(struct probe *p)
{
    static char names[2048];
    u64 bytes = 0;
    int n, before = system_view_calls();
    put("child: GetLocalTime, GetTimeZoneInformation, GetSystemDirectory fault (bits): ");
    put_hex((u32)before);
    n = clone_views_mend(p->parent, 256u << 20, &bytes, names, sizeof(names));
    put("; the parent's mapped views not here, made again: ");
    put_dec(n < 0 ? 0 : (u32)n);
    put(" (");
    put_dec((u32)(bytes >> 10));
    put(" KB: ");
    put(names);
    put("); then they fault: ");
    put_hex((u32)system_view_calls());
    put("\n");
}

static void step_event(struct probe *p)
{
    HANDLE h;
    (void)p;
    put("child: a wait on an event of its own: ");
    h = CreateEventExW(NULL, NULL, CREATE_EVENT_MANUAL_RESET | CREATE_EVENT_INITIAL_SET, EVENT_ALL_ACCESS);
    if (h) {
        put(WaitForSingleObjectEx(h, 1000, FALSE) == WAIT_OBJECT_0 ? "made and waited\n" : "made, the wait failed\n");
        CloseHandle(h);
    } else {
        put("not made\n");
    }
}

static void step_heap(struct probe *p)
{
    void *a;
    (void)p;
    put("child: the heap: ");
    a = HeapAlloc(GetProcessHeap(), 0, 1000);
    put(a ? "allocated" : "NOT allocated");
    if (a) put(HeapFree(GetProcessHeap(), 0, a) ? ", freed" : ", not freed");
    a = malloc(5000);
    put(a ? ", malloc too\n" : ", malloc NOT\n");
    free(a);
}

static void step_nt_thread(struct probe *p)
{
    HANDLE h = NULL;
    mg_ntstatus st;
    (void)p;
    put("child: a thread (NtCreateThreadEx): ");
    InterlockedExchange(&g_probe_thread_ran, 0);
    st = nt.create_thread_ex ? nt.create_thread_ex(&h, 0x1FFFFF, NULL, GetCurrentProcess(), (PVOID)probe_thread, NULL, 0, 0, 0, 0, NULL) : -1;
    put_hex((u32)st);
    if (st >= 0 && h) {
        DWORD w = WaitForSingleObjectEx(h, 3000, FALSE);
        put(w == WAIT_OBJECT_0 && g_probe_thread_ran ? ", ran and ended\n" : ", did not end in 3 s\n");
        CloseHandle(h);
    } else {
        put("\n");
    }
}

static void step_thread(struct probe *p)
{
    HANDLE h;
    (void)p;
    put("child: a thread (CreateThread): ");
    InterlockedExchange(&g_probe_thread_ran, 0);
    h = CreateThread(NULL, 0, probe_thread, NULL, 0, NULL);
    if (h) {
        DWORD w = WaitForSingleObjectEx(h, 3000, FALSE);
        put(w == WAIT_OBJECT_0 && g_probe_thread_ran ? "ran and ended\n" : "made, did not end in 3 s\n");
        CloseHandle(h);
    } else {
        put("not made, error ");
        put_dec(GetLastError());
        put("\n");
    }
}

static void step_pool(struct probe *p)
{
    PTP_WORK work;
    (void)p;
    put("child: the thread pool: ");
    work = CreateThreadpoolWork(probe_work, NULL, NULL);
    if (work) {
        int i;
        InterlockedExchange(&g_probe_thread_ran, 0);
        SubmitThreadpoolWork(work);
        for (i = 0; i < 300 && !g_probe_thread_ran; i++) probe_sleep_ms(10);
        put(g_probe_thread_ran ? "work ran\n" : "work did not run in 3 s\n");
    } else {
        put("not made\n");
    }
}

static void step_socket(struct probe *p)
{
    int round;
    (void)p;
    for (round = 0; round < 2; round++) {
        WSADATA d;
        SOCKET so;
        put(round ? "child: a socket, Winsock started again: " : "child: a socket: ");
        if (round) {
            int k;
            for (k = 0; k < 8 && WSACleanup() == 0; k++) { }
            put("(started: ");
            put_dec((u64)WSAStartup(MAKEWORD(2, 2), &d));
            put(") ");
        }
        so = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
        if (so != INVALID_SOCKET) {
            struct sockaddr_in a;
            memset(&a, 0, sizeof(a));
            a.sin_family = AF_INET;
            a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
            put(bind(so, (struct sockaddr *)&a, sizeof(a)) == 0 ? "made and bound\n" : "made, not bound\n");
            closesocket(so);
            break;
        }
        put("not made, error ");
        put_dec((u64)WSAGetLastError());
        put("\n");
    }
}

static void step_inherited_socket(struct probe *p)
{
    DWORD done = 0;
    int n;
    if (!p->inherited_socket) return;
    put("child: the parent's connected socket: send ");
    n = send((SOCKET)p->inherited_socket, "fork", 4, 0);
    put(n == 4 ? "sent 4 bytes" : "failed, error ");
    if (n != 4) put_dec((u64)WSAGetLastError());
    put(WriteFile(p->inherited_socket, "FORK", 4, &done, NULL) && done == 4 ? ", WriteFile on its handle sent 4\n" :
                                                                           ", WriteFile on its handle failed\n");
}

static void step_open_parent(struct probe *p)
{
    HANDLE ph = NULL;
    struct {
        ULONG length;
        HANDLE root;
        PVOID name;
        ULONG attributes;
        PVOID sd, qos;
    } oa;
    mg_client_id cid;
    mg_ntstatus st;
    SIZE_T done = 0;
    put("child: the parent opened by its id: ");
    if (!nt.open_process) {
        put("no NtOpenProcess\n");
        return;
    }
    memset(&oa, 0, sizeof(oa));
    oa.length = sizeof(oa);
    cid.process = (HANDLE)(mg_addr)p->parent_pid;
    cid.thread = NULL;
    st = nt.open_process(&ph, PROCESS_VM_READ | PROCESS_VM_WRITE | PROCESS_VM_OPERATION | PROCESS_QUERY_LIMITED_INFORMATION, &oa, &cid);
    put_hex((u32)st);
    if (st >= 0 && ph) {
        LONG v = 0;
        st = nt.read_vm(ph, (PVOID)&p->parent_word, &v, sizeof(v), &done);
        put(", read ");
        put_hex((u32)st);
        CloseHandle(ph);
    }
    put("\n");
}

static void step_clone_again(struct probe *p)
{
    mg_rtl_process_info gi;
    mg_ntstatus st;
    (void)p;
    put("child: a copy of the copy: ");
    memset(&gi, 0, sizeof(gi));
    gi.length = sizeof(gi);
    clone_locks_keep();
    st = nt.clone(MG_CLONE_INHERIT_HANDLES, NULL, NULL, NULL, &gi);
    if (st == MG_STATUS_PROCESS_CLONED) {
        if (nt.terminate) nt.terminate(GetCurrentProcess(), 7);
        for (;;) probe_sleep_ms(1000);
    }
    put_hex((u32)st);
    if (st >= 0) {
        put(WaitForSingleObjectEx(gi.process, 5000, FALSE) == WAIT_OBJECT_0 ? ", it ended with " : ", it did not end: ");
        put_dec(process_exit_code(gi.process));
        CloseHandle(gi.process);
        CloseHandle(gi.thread);
    }
    put("\n");
}

static void step_files(struct probe *p)
{
    probe_file(p->dirs[0], "the app's folder");
    if (p->dirs[1][0]) probe_file(p->dirs[1], "the shared folder");
}

static void run_step(void (*fn)(struct probe *p), struct probe *p)
{
    __try {
        fn(p);
    } __except (EXCEPTION_EXECUTE_HANDLER) {
        put(" -- an exception, ");
        put_hex((u32)GetExceptionCode());
        put("\n");
    }
}

/* A module's name for an address, for the child's report of an exception: what of the system's raised it. */
static void put_where(mg_addr a)
{
    MEMORY_BASIC_INFORMATION m;
    WCHAR name[MAX_PATH];
    char n8[MAX_PATH];
    DWORD len;
    put_hex(a);
    if (VirtualQuery((LPCVOID)a, &m, sizeof(m)) != sizeof(m) || !m.AllocationBase) return;
    len = GetModuleFileNameW((HMODULE)m.AllocationBase, name, MAX_PATH);
    if (!len) return;
    WideCharToMultiByte(CP_UTF8, 0, name, -1, n8, sizeof(n8), NULL, NULL);
    put(" (");
    put(strrchr(n8, '\\') ? strrchr(n8, '\\') + 1 : n8);
    put("+");
    put_hex(a - (mg_addr)m.AllocationBase);
    put(")");
}

/* Every exception in the child, on any of its threads, said with where it was raised and the code addresses on its stack. */
static LONG CALLBACK probe_child_exception(EXCEPTION_POINTERS *e)
{
    const CONTEXT *c = e->ContextRecord;
    mg_addr sp, *w;
    int i, said = 0;
#if defined(_M_X64)
    sp = (mg_addr)c->Rsp;
#elif defined(_M_ARM64)
    sp = (mg_addr)c->Sp;
#elif defined(_M_ARM)
    sp = (mg_addr)c->Sp;
#else
    sp = (mg_addr)c->Esp;
#endif
    put("child: exception ");
    put_hex((u32)e->ExceptionRecord->ExceptionCode);
    put(" on thread ");
    put_dec(GetCurrentThreadId());
    put(" at ");
    put_where((mg_addr)e->ExceptionRecord->ExceptionAddress);
    put("; on its stack:");
    w = (mg_addr *)sp;
    for (i = 0; i < 64 && said < 8; i++) {
        MEMORY_BASIC_INFORMATION m;
        mg_addr v = w[i];
        if (v < 0x10000 || VirtualQuery((LPCVOID)v, &m, sizeof(m)) != sizeof(m) || m.Type != MEM_IMAGE ||
            !(m.Protect & (PAGE_EXECUTE | PAGE_EXECUTE_READ | PAGE_EXECUTE_READWRITE | PAGE_EXECUTE_WRITECOPY)))
            continue;
        put(" ");
        put_where(v);
        said++;
    }
    put("\n");
    return EXCEPTION_CONTINUE_SEARCH;
}

/*
 * A copy's last chance (SetUnhandledExceptionFilter): an exception nothing took ends it there and then, its code its exit
 * code, before Windows' error reporting sees a crash -- a crash of any process of the app's package ends the whole app
 * (Megler 0.1.0.830 on this PC was suspended and gone a second after a probe copy crashed).
 */
volatile LONG mg_host_probe_copy;

static LONG WINAPI copy_unhandled(EXCEPTION_POINTERS *e)
{
    nt.terminate(GetCurrentProcess(), (mg_ntstatus)e->ExceptionRecord->ExceptionCode);
    return EXCEPTION_EXECUTE_HANDLER;
}

static void probe_child(void)
{
    struct probe *p = &g_probe;
    void *teb = NtCurrentTeb();
    LONG seen;
    SIZE_T done = 0;
    mg_ntstatus st;
    void *mem;
    HANDLE s;

    /* The core's exception handler is the parent's: a probe copy's exceptions are its own (mg_host_win32.c, on_exception). */
    mg_host_probe_copy = 1;
    {
        u32 offs[CLONE_LOCKS];
        int i, n = clone_locks_mend(p->parent, offs, CLONE_LOCKS);
        if (n) {
            put("child: ntdll's locks left held, released: ");
            put_dec((u32)n);
            for (i = 0; i < n && i < CLONE_LOCKS; i++) {
                put(" ntdll+");
                put_hex(offs[i]);
            }
            put("\n");
        }
    }
    SetUnhandledExceptionFilter(copy_unhandled);
    /* The system's views first: put_where's calls read them (GetModuleFileName, the code pages). */
    run_step(step_views, p);
    AddVectoredExceptionHandler(1, probe_child_exception);
    put("child: running, pid ");
    put_dec(GetCurrentProcessId());
    put(" (the parent's ");
    put_dec(p->parent_pid);
    put("), thread ");
    put_dec(GetCurrentThreadId());
    put(", TEB ");
    put_hex((u64)(mg_addr)teb);
    put(teb == p->parent_teb ? " (the parent's thread's address)" : " (not the parent's thread's address)");
    put(", TLS slot ");
    put(TlsGetValue(p->tls_slot) == (void *)(mg_addr)0xABCD ? "kept\n" : "lost\n");

    seen = *p->private_word;
    put("child: private memory reads ");
    put_hex((u32)seen);
    put(seen == 0x1234 ? " (the parent's)" : " (NOT the parent's)");
    *p->private_word = 0x5678;
    put(", written 0x5678\n");
    p->shared->child_marker = 0xC41D;
    put("child: the shared view written\n");
    if (p->unmap_view) {
        MEMORY_BASIC_INFORMATION info;
        put("child: the ViewUnmap view is ");
        if (VirtualQuery(p->unmap_view, &info, sizeof(info)) == sizeof(info))
            put(info.State == MEM_FREE ? "not there\n" : info.State == MEM_RESERVE ? "reserved only\n" : "there\n");
        else
            put("unknown\n");
    }
    if (p->copy_view) {
        put("child: the copy-on-write view reads ");
        put_hex((u32)*p->copy_view);
        put(*p->copy_view == 0xC0DE ? " (the parent's copy)\n" : " (the section's)\n");
    }

    put("child: memory: ");
#if MG_UWP
    mem = VirtualAllocFromApp(NULL, 65536, MEM_RESERVE | MEM_COMMIT, PAGE_READWRITE);
#else
    mem = VirtualAlloc(NULL, 65536, MEM_RESERVE | MEM_COMMIT, PAGE_READWRITE);
#endif
    if (mem) {
        ULONG old = 0;
        ((volatile u8 *)mem)[100] = 1;
        put("allocated and written");
#if MG_UWP
        put(VirtualProtectFromApp(mem, 4096, PAGE_EXECUTE_READ, &old) ? ", made executable" : ", NOT made executable");
#else
        put(VirtualProtect(mem, 4096, PAGE_EXECUTE_READ, &old) ? ", made executable" : ", NOT made executable");
#endif
        put(VirtualFree(mem, 0, MEM_RELEASE) ? ", freed\n" : ", not freed\n");
    } else {
        put("not allocated, error ");
        put_dec(GetLastError());
        put("\n");
    }

    put("child: a section's view: ");
#if MG_UWP
    s = CreateFileMappingFromApp(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 65536, NULL);
#else
    s = CreateFileMappingW(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 0, 65536, NULL);
#endif
    if (s) {
#if MG_UWP
        void *v = MapViewOfFileFromApp(s, FILE_MAP_WRITE, 0, 65536);
#else
        void *v = MapViewOfFile(s, FILE_MAP_WRITE, 0, 0, 65536);
#endif
        if (v) {
            ((volatile u8 *)v)[5] = 5;
            UnmapViewOfFile(v);
            put("made, mapped, written\n");
        } else {
            put("made, NOT mapped, error ");
            put_dec(GetLastError());
            put("\n");
        }
        CloseHandle(s);
    } else {
        put("not made, error ");
        put_dec(GetLastError());
        put("\n");
    }

    put("child: the parent's memory through the handle given before: ");
    if (p->parent && nt.read_vm && nt.write_vm) {
        LONG v = 0, w = 0x600D;
        st = nt.read_vm(p->parent, (PVOID)&p->parent_word, &v, sizeof(v), &done);
        put("read ");
        put_hex((u32)st);
        put(" (");
        put_hex((u32)v);
        put(")");
        st = nt.write_vm(p->parent, (PVOID)&p->parent_word, &w, sizeof(w), &done);
        put(", written ");
        put_hex((u32)st);
        put("\n");
    } else {
        put("no handle\n");
    }

    put("child: waiting for the parent to look at its memory\n");
    p->shared->phase = 1;
    {
        int i;
        for (i = 0; i < 1000 && p->shared->phase != 2; i++) probe_sleep_ms(10);
    }
    put("child: its private word reads ");
    put_hex((u32)*p->private_word);
    put(*p->private_word == 0x7777 ? " (the parent wrote it)\n" : " (the parent did not write it)\n");

    run_step(step_event, p);
    run_step(step_heap, p);
    run_step(step_nt_thread, p);
    run_step(step_thread, p);
    run_step(step_pool, p);
    run_step(step_socket, p);
    run_step(step_inherited_socket, p);
    run_step(step_open_parent, p);
    run_step(step_clone_again, p);
    run_step(step_files, p);
    put("child: ending with 42\n");
    if (nt.terminate) nt.terminate(GetCurrentProcess(), 42);
    for (;;) probe_sleep_ms(1000);
}

struct probe_mem {
    u64 private_usage, peak_private;
    bool ok;
};

static struct probe_mem process_mem(HANDLE process)
{
    struct {
        SIZE_T peak_virtual, virtual_size;
        ULONG page_faults;
        SIZE_T peak_working_set, working_set, quota_peak_paged, quota_paged, quota_peak_nonpaged, quota_nonpaged, pagefile, peak_pagefile;
        SIZE_T private_usage;
    } vm;
    struct probe_mem m = { 0, 0, false };
    memset(&vm, 0, sizeof(vm));
    if (nt.query_process && nt.query_process(process, 3, &vm, (ULONG)sizeof(vm), NULL) >= 0) {
        m.private_usage = vm.private_usage;
        m.peak_private = vm.peak_pagefile;
        m.ok = true;
    }
    return m;
}

/* A process's exit status (ProcessBasicInformation's first field): STILL_ACTIVE while it runs. */
static DWORD process_exit_code(HANDLE process)
{
    struct {
        mg_ntstatus exit_status;
        PVOID peb;
        ULONG_PTR affinity;
        LONG priority;
        ULONG_PTR pid, parent_pid;
    } b;
    memset(&b, 0, sizeof(b));
    if (!nt.query_process || nt.query_process(process, 0, &b, (ULONG)sizeof(b), NULL) < 0) return (DWORD)-1;
    return (DWORD)b.exit_status;
}

static int say(char *out, size_t size, int at, const char *fmt, ...)
{
    va_list a;
    int n;
    if (at < 0 || (size_t)at >= size) return at;
    va_start(a, fmt);
    n = vsnprintf(out + at, size - (size_t)at, fmt, a);
    va_end(a);
    if (n < 0) return at;
    return (size_t)(at + n) < size ? at + n : (int)size - 1;
}

static int say_job(char *out, size_t size, int at, const char *when)
{
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION x;
    JOBOBJECT_BASIC_ACCOUNTING_INFORMATION b;
    mg_ntstatus s1, s2;
    if (!nt.query_job) return say(out, size, at, "job %s: no NtQueryInformationJobObject\n", when);
    memset(&x, 0, sizeof(x));
    memset(&b, 0, sizeof(b));
    s1 = nt.query_job(NULL, JobObjectExtendedLimitInformation, &x, (ULONG)sizeof(x), NULL);
    s2 = nt.query_job(NULL, JobObjectBasicAccountingInformation, &b, (ULONG)sizeof(b), NULL);
    if (s1 < 0 && s2 < 0) return say(out, size, at, "job %s: not asked (0x%08lx, 0x%08lx): no job, or not to be read\n", when, (unsigned long)s1, (unsigned long)s2);
    return say(out, size, at,
               "job %s: %lu processes now, %lu in all; limits 0x%lx, process memory limit %llu MB, job memory limit %llu MB, "
               "peak process %llu MB, peak job %llu MB\n", when, (unsigned long)b.ActiveProcesses, (unsigned long)b.TotalProcesses,
               (unsigned long)x.BasicLimitInformation.LimitFlags, (unsigned long long)x.ProcessMemoryLimit >> 20,
               (unsigned long long)x.JobMemoryLimit >> 20, (unsigned long long)x.PeakProcessMemoryUsed >> 20,
               (unsigned long long)x.PeakJobMemoryUsed >> 20);
}

static DWORD WINAPI reflection_start(LPVOID arg)
{
    (void)arg;
    if (nt.terminate) nt.terminate(GetCurrentProcess(), 44);
    return 0;
}

/*
 * Copies under load: 20 clones made while two threads allocate and free memory of every size and start and join threads
 * (each new thread's DLL_THREAD_ATTACH takes the loader lock) all along, each copy allocating, starting a thread of its
 * own and ending with 7. A copy made while another thread held a lock of ntdll's that RtlCloneUserProcess does not hold
 * across the clone (Windows 11's holds the loader's, the PEB's and the heap manager's) would wait for it for ever: such a
 * copy is counted after 3 s and ended. A copy that meets an exception ends with its code, and the first two say it with
 * the code on their stack: in Megler's packaged process on this PC (0.1.0.828) every copy crashed in GetLocalTime, which
 * reads the CSR's shared section (BaseStaticServerData), a view no clone is given.
 */
static volatile LONG g_stress_stop;

static DWORD WINAPI stress_nothing(void *arg) { (void)arg; return 0; }

/* A copy under load that meets an exception: the first two say it as the probe's child does, and it ends with its code. */
static LONG CALLBACK stress_child_exception(EXCEPTION_POINTERS *e)
{
    struct probe_shared *sh = g_probe.shared;
    if (sh && InterlockedIncrement(&sh->stress_said) <= 2) {
        /* (No call of the system's here: what the copy lacks may be what faulted. The parent names the addresses' modules.) */
        put("copy under load: exception ");
        put_hex((u32)e->ExceptionRecord->ExceptionCode);
        put(" at ");
        put_hex((mg_addr)e->ExceptionRecord->ExceptionAddress);
        put("\n");
    }
    nt.terminate(GetCurrentProcess(), (mg_ntstatus)e->ExceptionRecord->ExceptionCode);
    return EXCEPTION_CONTINUE_SEARCH;
}

/* An exception raised and taken, as the layer's own faults are: the walk of the vectored handlers, under their lock. */
static bool stress_raise(void)
{
    __try {
        RaiseException(0xE04D4701u, 0, 0, NULL);
    } __except (GetExceptionCode() == 0xE04D4701u ? EXCEPTION_EXECUTE_HANDLER : EXCEPTION_CONTINUE_SEARCH) {
        return true;
    }
    return false;
}

static DWORD WINAPI stress_faults(void *arg)
{
    (void)arg;
    while (!g_stress_stop) stress_raise();
    return 0;
}

static DWORD WINAPI stress_churn(void *arg)
{
    unsigned n = 0;
    while (!g_stress_stop) {
        void *b[16];
        int i;
        for (i = 0; i < 16; i++) b[i] = malloc(16 + (n++ * 7919u) % (arg ? 300000u : 4096u));
        for (i = 0; i < 16; i++) free(b[i]);
        if (arg && (n & 63) == 0) {
            HANDLE t = CreateThread(NULL, 0, stress_nothing, NULL, 0, NULL);
            if (t) {
                WaitForSingleObject(t, INFINITE);
                CloseHandle(t);
            }
        }
    }
    return 0;
}

static int say_hung(char *out, size_t size, int at, HANDLE process, HANDLE thread);

static int probe_stress(char *out, size_t size, int at)
{
    enum { COPIES = 60, THREADS = 4 };
    HANDLE churn[THREADS];
    int i, made = 0, hung = 0, other = 0, refused = 0;
    DWORD first_other = 0;
    LARGE_INTEGER f, c0, c1;
    g_stress_stop = 0;
    churn[0] = CreateThread(NULL, 0, stress_churn, NULL, 0, NULL);
    churn[1] = CreateThread(NULL, 0, stress_churn, (void *)1, 0, NULL);
    churn[2] = CreateThread(NULL, 0, stress_faults, NULL, 0, NULL);
    churn[3] = CreateThread(NULL, 0, stress_faults, NULL, 0, NULL);
    Sleep(50);
    QueryPerformanceFrequency(&f);
    QueryPerformanceCounter(&c0);
    for (i = 0; i < COPIES && hung < 5; i++) {
        mg_rtl_process_info info;
        mg_ntstatus st;
        DWORD code = 0;
        memset(&info, 0, sizeof(info));
        info.length = sizeof(info);
        clone_locks_keep();
        st = nt.clone(MG_CLONE_SUSPENDED | MG_CLONE_INHERIT_HANDLES, NULL, NULL, NULL, &info);
        if (st == MG_STATUS_PROCESS_CLONED) {
            void *b;
            u64 mended = 0;
            u32 offs[1];
            mg_host_probe_copy = 1;
            if (g_probe.shared && ((g_handler_locks[0] && *g_handler_locks[0]) || (g_handler_locks[1] && *g_handler_locks[1])))
                InterlockedIncrement(&g_probe.shared->stress_held);
            clone_locks_mend(g_probe.parent, offs, 1);
            SetUnhandledExceptionFilter(copy_unhandled);
            clone_views_mend(g_probe.parent, 64u << 20, &mended, NULL, 0);
            if (!stress_raise()) nt.terminate(GetCurrentProcess(), 6);
            AddVectoredExceptionHandler(1, stress_child_exception);
            b = malloc(1000);
            HANDLE t = CreateThread(NULL, 0, stress_nothing, NULL, 0, NULL);
            if (t) WaitForSingleObject(t, INFINITE);
            free(b);
            nt.terminate(GetCurrentProcess(), t ? 7 : 8);
        }
        if (st < 0) {
            refused++;
            continue;
        }
        made++;
        nt.resume(info.thread, NULL);
        if (WaitForSingleObjectEx(info.process, 3000, FALSE) != WAIT_OBJECT_0) {
            if (!hung++) at = say_hung(out, size, say(out, size, at, "the first copy under load that hung (number %d):\n", i + 1), info.process, info.thread);
            nt.terminate(info.process, 9);
            WaitForSingleObjectEx(info.process, 5000, FALSE);
        } else if (!GetExitCodeProcess(info.process, &code) || code != 7) {
            if (!other++) first_other = code;
        }
        CloseHandle(info.thread);
        CloseHandle(info.process);
    }
    QueryPerformanceCounter(&c1);
    g_stress_stop = 1;
    for (i = 0; i < THREADS; i++)
        if (churn[i]) {
            WaitForSingleObject(churn[i], INFINITE);
            CloseHandle(churn[i]);
        }
    return say(out, size, at, "copies under load (two threads allocating, freeing, starting threads, two raising exceptions): %d made in %llu ms, "
               "%d hung (waited 3 s), %d ended otherwise (the first with 0x%08lx), %d refused; the handlers' locks at ntdll+0x%x and +0x%x, held in %ld of the copies\n", made,
               (unsigned long long)((c1.QuadPart - c0.QuadPart) * 1000 / f.QuadPart), hung, other, (unsigned long)first_other,
               refused, g_handler_locks[0] ? (unsigned)((mg_addr)g_handler_locks[0] - (mg_addr)nt.ntdll) : 0,
               g_handler_locks[1] ? (unsigned)((mg_addr)g_handler_locks[1] - (mg_addr)nt.ntdll) : 0,
               g_probe.shared ? (long)g_probe.shared->stress_held : -1L);
}

/* ---- one step a copy: which of the system's calls a copy hangs in, and where (probe_steps) ---- */

/* "0x77a01234 (ntdll.dll+0x41234)": an address of a copy's, whose modules are where this process has them. */
static int say_where(char *out, size_t size, int at, mg_addr a)
{
    MEMORY_BASIC_INFORMATION m;
    WCHAR name[MAX_PATH];
    char n8[MAX_PATH];
    at = say(out, size, at, "0x%llx", (unsigned long long)a);
    if (VirtualQuery((LPCVOID)a, &m, sizeof(m)) != sizeof(m) || m.Type != MEM_IMAGE || !m.AllocationBase) return at;
    if (!GetModuleFileNameW((HMODULE)m.AllocationBase, name, MAX_PATH)) return at;
    WideCharToMultiByte(CP_UTF8, 0, name, -1, n8, sizeof(n8), NULL, NULL);
    return say(out, size, at, " (%s+0x%llx)", strrchr(n8, '\\') ? strrchr(n8, '\\') + 1 : n8,
               (unsigned long long)(a - (mg_addr)m.AllocationBase));
}

/* A copy that hangs, as the parent sees it: its thread's registers, what they point at, and the code addresses on its stack. */
static int say_hung(char *out, size_t size, int at, HANDLE process, HANDLE thread)
{
    enum { WORDS = 768 };
    static mg_addr stack[WORDS];
    CONTEXT c;
    mg_addr r[16], pc, lr = 0, sp;
    mg_ntstatus st;
    SIZE_T got = 0;
    int n = 0, i, said = 0;
    memset(&c, 0, sizeof(c));
    c.ContextFlags = CONTEXT_CONTROL | CONTEXT_INTEGER;
    st = nt.get_context ? nt.get_context(thread, &c) : -1;
    if (st < 0) return say(out, size, at, "  its thread's registers: not read, 0x%08lx\n", (unsigned long)st);
#if defined(_M_ARM)
    pc = c.Pc;
    lr = c.Lr;
    sp = c.Sp;
    r[0] = c.R0; r[1] = c.R1; r[2] = c.R2; r[3] = c.R3; r[4] = c.R4; r[5] = c.R5; r[6] = c.R6; r[7] = c.R7;
    r[8] = c.R8; r[9] = c.R9; r[10] = c.R10; r[11] = c.R11; r[12] = c.R12;
    n = 13;
#elif defined(_M_ARM64)
    pc = c.Pc;
    lr = c.Lr;
    sp = c.Sp;
    for (n = 0; n < 8; n++) r[n] = c.X[n];
    for (; n < 16; n++) r[n] = c.X[n + 11];
#elif defined(_M_X64)
    pc = c.Rip;
    sp = c.Rsp;
    r[0] = c.Rcx; r[1] = c.Rdx; r[2] = c.R8; r[3] = c.R9; r[4] = c.R10; r[5] = c.Rbx; r[6] = c.Rsi; r[7] = c.Rdi;
    r[8] = c.R12; r[9] = c.R13; r[10] = c.R14; r[11] = c.R15; r[12] = c.Rbp;
    n = 13;
#else
    pc = c.Eip;
    sp = c.Esp;
    r[0] = c.Ecx; r[1] = c.Edx; r[2] = c.Eax; r[3] = c.Ebx; r[4] = c.Esi; r[5] = c.Edi; r[6] = c.Ebp;
    n = 7;
#endif
    at = say(out, size, at, "  its thread at ");
    at = say_where(out, size, at, pc);
    if (lr) {
        at = say(out, size, at, ", from ");
        at = say_where(out, size, at, lr);
    }
    at = say(out, size, at, ", sp 0x%llx\n", (unsigned long long)sp);
    for (i = 0; i < n; i++) {
        mg_addr w[8];
        int k;
        at = say(out, size, at, "  r[%d] ", i);
        at = say_where(out, size, at, r[i]);
        if (r[i] >= 0x10000 && !(r[i] & 3) && nt.read_vm(process, (PVOID)r[i], w, sizeof(w), &got) >= 0) {
            at = say(out, size, at, " ->");
            for (k = 0; k < 8; k++) at = say(out, size, at, " %llx", (unsigned long long)w[k]);
        }
        at = say(out, size, at, "\n");
    }
    /* (Its stack page by page: the top of it may be nearer than the words asked for.) */
    memset(stack, 0, sizeof(stack));
    for (i = 0; i < WORDS; i += 64)
        if (nt.read_vm(process, (PVOID)(sp + (mg_addr)i * sizeof(mg_addr)), &stack[i], 64 * sizeof(mg_addr), &got) < 0) break;
    at = say(out, size, at, "  code on its stack:\n");
    for (i = 0; i < WORDS && said < 40; i++) {
        MEMORY_BASIC_INFORMATION m;
        if (stack[i] < 0x10000 || VirtualQuery((LPCVOID)stack[i], &m, sizeof(m)) != sizeof(m) || m.Type != MEM_IMAGE ||
            !(m.Protect & (PAGE_EXECUTE | PAGE_EXECUTE_READ | PAGE_EXECUTE_READWRITE | PAGE_EXECUTE_WRITECOPY)))
            continue;
        at = say(out, size, at, "    sp+0x%x ", (unsigned)(i * sizeof(mg_addr)));
        at = say_where(out, size, at, stack[i]);
        at = say(out, size, at, "\n");
        said++;
    }
    return at;
}

static LONG CALLBACK step_handler(EXCEPTION_POINTERS *e)
{
    (void)e;
    return EXCEPTION_CONTINUE_SEARCH;
}

static const char *const g_step_names[] = {
    "nothing", "AddVectoredExceptionHandler", "the same, ntdll's locks and the views left as they are", "the same, the parent's own just before",
    "HeapAlloc and HeapFree of 1000 bytes", "HeapAlloc of 100000 bytes", "malloc", "GetModuleFileNameW", "TlsAlloc", "FlsAlloc",
    "an event", "CreateThread, waited for", "a wait of 5 s, on purpose (what a hung copy looks like)",
};

static void step_child(int step)
{
    struct probe_shared *sh = g_probe.shared;
    u64 mended = 0;
    u32 offs[1];
    void *b;
    WCHAR name[MAX_PATH];
    HANDLE h;
    DWORD slot;
    sh->mark = 1;
    mg_host_probe_copy = 1;
    if (step != 2) clone_locks_mend(g_probe.parent, offs, 1);
    if (step != 2) clone_views_mend(g_probe.parent, 64u << 20, &mended, NULL, 0);
    sh->mark = 2;
    switch (step) {
    case 1:
    case 2:
    case 3: AddVectoredExceptionHandler(1, step_handler); break;
    case 4:
        b = HeapAlloc(GetProcessHeap(), 0, 1000);
        if (b) HeapFree(GetProcessHeap(), 0, b);
        break;
    case 5:
        b = HeapAlloc(GetProcessHeap(), 0, 100000);
        if (b) HeapFree(GetProcessHeap(), 0, b);
        break;
    case 6: free(malloc(1000)); break;
    case 7: GetModuleFileNameW(nt.ntdll, name, MAX_PATH); break;
    case 8:
        slot = TlsAlloc();
        if (slot != TLS_OUT_OF_INDEXES) TlsFree(slot);
        break;
    case 9:
        slot = FlsAlloc(NULL);
        if (slot != FLS_OUT_OF_INDEXES) FlsFree(slot);
        break;
    case 10:
        h = CreateEventExW(NULL, NULL, 0, EVENT_ALL_ACCESS);
        if (h) CloseHandle(h);
        break;
    case 11:
        h = CreateThread(NULL, 0, stress_nothing, NULL, 0, NULL);
        if (h) WaitForSingleObject(h, INFINITE);
        break;
    case 12: probe_sleep_ms(5000); break;
    default: break;
    }
    sh->mark = 3;
    nt.terminate(GetCurrentProcess(), 7);
}

static int probe_steps(char *out, size_t size, int at)
{
    int step;
    at = say(out, size, at, "one step a copy:\n");
    for (step = 0; step < (int)MG_COUNT(g_step_names); step++) {
        mg_rtl_process_info info;
        mg_ntstatus st;
        memset(&info, 0, sizeof(info));
        info.length = sizeof(info);
        g_probe.shared->mark = 0;
        if (step == 3) {
            PVOID v = AddVectoredExceptionHandler(1, step_handler);
            if (v) RemoveVectoredExceptionHandler(v);
        }
        clone_locks_keep();
        st = nt.clone(MG_CLONE_SUSPENDED | MG_CLONE_INHERIT_HANDLES, NULL, NULL, NULL, &info);
        if (st == MG_STATUS_PROCESS_CLONED) {
            SetUnhandledExceptionFilter(copy_unhandled);
            step_child(step);
        }
        if (st < 0) {
            at = say(out, size, at, "%s: no copy, 0x%08lx\n", g_step_names[step], (unsigned long)st);
            continue;
        }
        nt.resume(info.thread, NULL);
        if (WaitForSingleObjectEx(info.process, 1500, FALSE) == WAIT_OBJECT_0) {
            at = say(out, size, at, "%s: ended with 0x%lx, mark %ld\n", g_step_names[step], (unsigned long)process_exit_code(info.process),
                     (long)g_probe.shared->mark);
        } else {
            at = say(out, size, at, "%s: HUNG, mark %ld\n", g_step_names[step], (long)g_probe.shared->mark);
            at = say_hung(out, size, at, info.process, info.thread);
            nt.terminate(info.process, 9);
            WaitForSingleObjectEx(info.process, 5000, FALSE);
        }
        CloseHandle(info.thread);
        CloseHandle(info.process);
    }
    return at;
}

/* The phone's own ntdll.dll copied beside the report, to read what the addresses above are. */
static int save_ntdll(const WCHAR *dir, char *out, size_t size, int at)
{
    WCHAR from[MAX_PATH + 16], to[700];
    HANDLE a, b;
    static u8 buf[65536];
    DWORD n, w;
    u64 all = 0;
    if (!GetModuleFileNameW(nt.ntdll, from, MAX_PATH) || wcslen(dir) + 20 >= MG_COUNT(to)) return at;
    swprintf(to, MG_COUNT(to), L"%s\\ntdll-here.dll", dir);
    a = CreateFile2(from, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_DELETE, OPEN_EXISTING, NULL);
    if (a == INVALID_HANDLE_VALUE) return say(out, size, at, "ntdll.dll: not opened, error %lu\n", GetLastError());
    b = CreateFile2(to, GENERIC_WRITE, 0, CREATE_ALWAYS, NULL);
    if (b == INVALID_HANDLE_VALUE) {
        at = say(out, size, at, "ntdll.dll's copy: not made, error %lu\n", GetLastError());
    } else {
        while (ReadFile(a, buf, sizeof(buf), &n, NULL) && n && WriteFile(b, buf, n, &w, NULL) && w == n) all += n;
        CloseHandle(b);
        at = say(out, size, at, "ntdll.dll copied: %llu bytes, here at %p\n", (unsigned long long)all, (void *)nt.ntdll);
    }
    CloseHandle(a);
    return at;
}

bool mg_host_probe_fork(const char *dir, const char *shared_dir, char *out, size_t size)
{
    struct probe *p = &g_probe;
    HANDLE section = NULL;
    mg_rtl_process_info info;
    mg_ntstatus st;
    int at = 0;
    u64 t0, t1;
    LARGE_INTEGER f, c;
    struct probe_mem before, after, child;
    u64 shared_before = 0, priv_before = 0;
    bool cloned = false;
    SOCKET accepted = INVALID_SOCKET;

    nt_find();
    out[0] = 0;
    QueryPerformanceFrequency(&f);
    at = say(out, size, at, "ntdll: RtlCloneUserProcess %s, RtlPrepareForProcessCloning %s, RtlCreateProcessReflection %s, "
             "NtCreateProcessEx %s; this process %lu\n", nt.clone ? "there" : "NOT there", nt.prepare ? "there" : "not there",
             nt.reflect ? "there" : "not there", nt.create_process_ex ? "there" : "not there", (unsigned long)GetCurrentProcessId());
    if (!nt.clone) return false;

    memset(p, 0, sizeof(*p));
#if MG_UWP
    section = CreateFileMappingFromApp(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, sizeof(struct probe_shared), NULL);
    p->shared = section ? (struct probe_shared *)MapViewOfFileFromApp(section, FILE_MAP_WRITE, 0, sizeof(struct probe_shared)) : NULL;
#else
    section = CreateFileMappingW(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 0, sizeof(struct probe_shared), NULL);
    p->shared = section ? (struct probe_shared *)MapViewOfFile(section, FILE_MAP_WRITE, 0, 0, sizeof(struct probe_shared)) : NULL;
#endif
    if (!p->shared) {
        at = say(out, size, at, "no section for the child's report (error %lu)\n", GetLastError());
        if (section) CloseHandle(section);
        return false;
    }
    /* A second view of it, not to be handed down (ViewUnmap, as mg_host_win32.c maps the views above 4 GB). */
    if (nt.map_view) {
        PVOID base = NULL;
        SIZE_T vs = 0;
        if (nt.map_view(section, GetCurrentProcess(), &base, 0, 0, NULL, &vs, 2, 0, PAGE_READWRITE) >= 0) p->unmap_view = base;
    }
    /* A copy-on-write view, written by the parent before the clone: the page is the parent's own. */
    {
#if MG_UWP
        HANDLE s2 = CreateFileMappingFromApp(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 65536, NULL);
        p->copy_view = s2 ? (volatile LONG *)MapViewOfFileFromApp(s2, FILE_MAP_COPY, 0, 65536) : NULL;
#else
        HANDLE s2 = CreateFileMappingW(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 0, 65536, NULL);
        p->copy_view = s2 ? (volatile LONG *)MapViewOfFile(s2, FILE_MAP_COPY, 0, 0, 65536) : NULL;
#endif
        if (p->copy_view) *p->copy_view = 0xC0DE;
        if (s2) CloseHandle(s2);
    }
#if MG_UWP
    p->private_word = (volatile LONG *)VirtualAllocFromApp(NULL, 65536, MEM_RESERVE | MEM_COMMIT, PAGE_READWRITE);
#else
    p->private_word = (volatile LONG *)VirtualAlloc(NULL, 65536, MEM_RESERVE | MEM_COMMIT, PAGE_READWRITE);
#endif
    if (p->private_word) *p->private_word = 0x1234;
    p->parent_word = 0xBAD;
    p->parent_pid = GetCurrentProcessId();
    p->parent_teb = NtCurrentTeb();
    p->tls_slot = TlsAlloc();
    TlsSetValue(p->tls_slot, (void *)(mg_addr)0xABCD);
    MultiByteToWideChar(CP_UTF8, 0, dir ? dir : "", -1, p->dirs[0], 600);
    MultiByteToWideChar(CP_UTF8, 0, shared_dir ? shared_dir : "", -1, p->dirs[1], 600);
    {
        WCHAR *w;
        int k;
        for (k = 0; k < 2; k++)
            for (w = p->dirs[k]; *w; w++)
                if (*w == L'/') *w = L'\\';
    }
    if (nt.dup) {
        st = nt.dup(GetCurrentProcess(), GetCurrentProcess(), GetCurrentProcess(), &p->parent,
                    PROCESS_VM_READ | PROCESS_VM_WRITE | PROCESS_VM_OPERATION | PROCESS_QUERY_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE,
                    2 /* OBJ_INHERIT */, 0);
        at = say(out, size, at, "an inheritable handle of this process for the child: 0x%08lx\n", (unsigned long)st);
    }
    {
        WSADATA d;
        WSAStartup(MAKEWORD(2, 2), &d);
    }
    /* A connected pair on the loopback: the client's handle inherited, the accepted end read after the child. */
    {
        SOCKET l = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP), cl = INVALID_SOCKET;
        struct sockaddr_in a;
        int alen = sizeof(a);
        memset(&a, 0, sizeof(a));
        a.sin_family = AF_INET;
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        if (l != INVALID_SOCKET && !bind(l, (struct sockaddr *)&a, sizeof(a)) && !listen(l, 1) && !getsockname(l, (struct sockaddr *)&a, &alen)) {
            cl = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
            if (cl != INVALID_SOCKET && !connect(cl, (struct sockaddr *)&a, sizeof(a))) {
                accepted = accept(l, NULL, NULL);
                if (accepted != INVALID_SOCKET && handle_inherit((HANDLE)cl))
                    p->inherited_socket = (HANDLE)cl;
            }
        }
        if (!p->inherited_socket) {
            at = say(out, size, at, "no loopback pair for the child (error %d)\n", WSAGetLastError());
            if (cl != INVALID_SOCKET) closesocket(cl);
        }
        if (l != INVALID_SOCKET) closesocket(l);
    }
    before = process_mem(GetCurrentProcess());
    mg_mem_commit_charge(&priv_before, &shared_before);
    at = say(out, size, at, "before: private commit %llu KB, shared commit %lld KB, app memory %llu MB of %llu MB\n",
             (unsigned long long)before.private_usage >> 10, (long long)(shared_before == (u64)-1 ? -1 : (i64)(shared_before >> 10)),
             (unsigned long long)mg_mem_usage() >> 20, (unsigned long long)mg_mem_limit() >> 20);
    at = say_job(out, size, at, "before");

    memset(&info, 0, sizeof(info));
    info.length = sizeof(info);
    QueryPerformanceCounter(&c);
    t0 = (u64)c.QuadPart;
    clone_locks_keep();
    st = nt.clone(MG_CLONE_SUSPENDED | MG_CLONE_INHERIT_HANDLES, NULL, NULL, NULL, &info);
    if (st == MG_STATUS_PROCESS_CLONED) {
        probe_child();      /* does not come back */
    }
    QueryPerformanceCounter(&c);
    t1 = (u64)c.QuadPart;
    at = say(out, size, at, "RtlCloneUserProcess(suspended, inherit handles): 0x%08lx in %llu us", (unsigned long)st,
             (unsigned long long)((t1 - t0) * 1000000ull / (u64)f.QuadPart));
    if (st >= 0) {
        DWORD pid = (DWORD)(mg_addr)info.client.process;
        at = say(out, size, at, ", the child %lu\n", (unsigned long)pid);
        cloned = true;
    } else {
        at = say(out, size, at, "\n");
    }

    if (!cloned) {
        /* Refused: what RtlCreateProcessReflection (NtCreateUserProcess with this process as the parent, no program) and the
           older NtCreateProcessEx (a parent's address space, no thread) say. Each child, if one is made, ends at once. */
        if (nt.reflect) {
            mg_reflection_info r;
            memset(&r, 0, sizeof(r));
            st = nt.reflect(GetCurrentProcess(), 0x2 /* inherit handles */, (PVOID)reflection_start, NULL, NULL, &r);
            at = say(out, size, at, "RtlCreateProcessReflection: 0x%08lx\n", (unsigned long)st);
            if (st >= 0) {
                if (r.process && nt.terminate) nt.terminate(r.process, 45);
                if (r.process) CloseHandle(r.process);
                if (r.thread) CloseHandle(r.thread);
            }
        }
        if (nt.create_process_ex) {
            HANDLE ph = NULL;
            st = nt.create_process_ex(&ph, PROCESS_ALL_ACCESS, NULL, GetCurrentProcess(), 0x4 /* inherit handles */, NULL, NULL, NULL, 0);
            at = say(out, size, at, "NtCreateProcessEx(this process, no section): 0x%08lx\n", (unsigned long)st);
            if (st >= 0 && ph) {
                child = process_mem(ph);
                at = say(out, size, at, "  its commit: private %llu MB\n", (unsigned long long)child.private_usage >> 10);
                if (nt.terminate) nt.terminate(ph, 46);
                CloseHandle(ph);
            }
        }
    } else {
        HANDLE ph = info.process, th = info.thread;
        DWORD code = 0;
        int i;
        LONG v = 0, w = 0x7777;
        SIZE_T done = 0;
        child = process_mem(ph);
        after = process_mem(GetCurrentProcess());
        at = say(out, size, at, "the child, suspended: private commit %llu KB (the parent's %llu KB now, %llu KB before); "
                 "app memory %llu MB of %llu MB\n", (unsigned long long)child.private_usage >> 10,
                 (unsigned long long)after.private_usage >> 10, (unsigned long long)before.private_usage >> 10,
                 (unsigned long long)mg_mem_usage() >> 20, (unsigned long long)mg_mem_limit() >> 20);
        at = say_job(out, size, at, "with the child");
        st = nt.resume ? nt.resume(th, NULL) : -1;
        at = say(out, size, at, "the child resumed: 0x%08lx\n", (unsigned long)st);
        for (i = 0; i < 1000 && p->shared->phase != 1; i++) {
            if (WaitForSingleObjectEx(ph, 10, FALSE) == WAIT_OBJECT_0) break;
        }
        if (p->shared->phase == 1) {
            mg_ntstatus r1 = nt.read_vm ? nt.read_vm(ph, (PVOID)p->private_word, &v, sizeof(v), &done) : -1;
            mg_ntstatus w1 = nt.write_vm ? nt.write_vm(ph, (PVOID)p->private_word, &w, sizeof(w), &done) : -1;
            at = say(out, size, at, "the child's memory from the parent: read 0x%08lx (0x%lx), written 0x%08lx\n", (unsigned long)r1,
                     (unsigned long)v, (unsigned long)w1);
            p->shared->phase = 2;
        } else {
            at = say(out, size, at, "the child never came to its wait\n");
        }
        if (WaitForSingleObjectEx(ph, 15000, FALSE) != WAIT_OBJECT_0) {
            at = say(out, size, at, "the child did not end in 15 s: ended by the parent\n");
            at = say_hung(out, size, at, ph, th);
            if (nt.terminate) nt.terminate(ph, 99);
            WaitForSingleObjectEx(ph, 2000, FALSE);
        }
        code = process_exit_code(ph);
        at = say(out, size, at, "the child ended with %lu\n", (unsigned long)code);
        CloseHandle(th);
        CloseHandle(ph);
        if (accepted != INVALID_SOCKET) {
            char got[16] = { 0 };
            u_long nb = 1;
            int n;
            ioctlsocket(accepted, FIONBIO, &nb);
            probe_sleep_ms(100);
            n = recv(accepted, got, 15, 0);
            at = say(out, size, at, "the parent's end of the pair the child sent on: %d bytes \"%s\"\n", n, n > 0 ? got : "");
        }
        at = say(out, size, at, "--- the child's lines:\n%s--- end of the child's lines\n", p->shared->text);
        at = say(out, size, at, "the parent: its private memory reads 0x%lx (0x1234: not the child's write), the shared view 0x%lx "
                 "(0xc41d: the child's), its word 0x%lx (0x600d: written by the child)\n",
                 (unsigned long)(p->private_word ? *p->private_word : 0), (unsigned long)p->shared->child_marker, (unsigned long)p->parent_word);
        after = process_mem(GetCurrentProcess());
        at = say(out, size, at, "after: private commit %llu KB, app memory %llu MB of %llu MB\n", (unsigned long long)after.private_usage >> 10,
                 (unsigned long long)mg_mem_usage() >> 20, (unsigned long long)mg_mem_limit() >> 20);
        at = say_job(out, size, at, "after");
        at = probe_steps(out, size, at);
        at = probe_stress(out, size, at);
        at = save_ntdll(p->dirs[0], out, size, at);
    }
    if (accepted != INVALID_SOCKET) closesocket(accepted);
    if (p->inherited_socket) closesocket((SOCKET)p->inherited_socket);
    if (p->parent) CloseHandle(p->parent);
    if (p->unmap_view) UnmapViewOfFile(p->unmap_view);
    if (p->copy_view) UnmapViewOfFile((void *)p->copy_view);
    if (p->private_word) VirtualFree((void *)p->private_word, 0, MEM_RELEASE);
    TlsFree(p->tls_slot);
    UnmapViewOfFile(p->shared);
    CloseHandle(section);
    (void)at;
    return cloned;
}

/* ------------------------------------------------------------- processes */

/* (mg_host_win32.c's, where the structures are.) */
void mg_host_handle_inherit(void *h, bool on);
void mg_host_threads_after_fork(void);

/* The parent's process as a copy has it: an inheritable handle of its own the parent made just before the clone. */
static HANDLE g_parent;

void *mg_shared_alloc(size_t size)
{
    HANDLE s;
    void *v;
#if MG_UWP
    s = CreateFileMappingFromApp(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, (ULONG64)size, NULL);
    v = s ? MapViewOfFileFromApp(s, FILE_MAP_WRITE, 0, size) : NULL;
#else
    s = CreateFileMappingW(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, (DWORD)((u64)size >> 32), (DWORD)size, NULL);
    v = s ? MapViewOfFile(s, FILE_MAP_WRITE, 0, 0, size) : NULL;
#endif
    /* (The view keeps the section; MapViewOfFile's view is ViewShare, the copies' as well.) */
    if (s) CloseHandle(s);
    return v;
}

static HANDLE *g_events;
static int g_nevents;

bool mg_proc_events_make(int n)
{
    SECURITY_ATTRIBUTES sa;
    HANDLE *e;
    int i;
    if (g_events) return n <= g_nevents;
    e = (HANDLE *)calloc((size_t)n, sizeof(HANDLE));
    if (!e) return false;
    memset(&sa, 0, sizeof(sa));
    sa.nLength = sizeof(sa);
    sa.bInheritHandle = TRUE;
    for (i = 0; i < n; i++) {
        e[i] = CreateEventExW(&sa, NULL, 0, EVENT_ALL_ACCESS);
        if (!e[i]) {
            while (i--) CloseHandle(e[i]);
            free(e);
            return false;
        }
    }
    g_events = e;
    g_nevents = n;
    return true;
}

/* (An event that stays set till a wait takes it loses no wake: no sequence is needed here.) */
u32 mg_proc_event_seq(int i)
{
    (void)i;
    return 0;
}

void mg_proc_event_set(int i)
{
    if (g_events && i >= 0 && i < g_nevents) SetEvent(g_events[i]);
}

bool mg_proc_event_wait(int i, u32 seq, u64 timeout_ns)
{
    DWORD ms = (DWORD)((timeout_ns + 999999ull) / 1000000ull);
    (void)seq;
    if (!g_events || i < 0 || i >= g_nevents) {
        Sleep(ms);
        return false;
    }
    return WaitForSingleObjectEx(g_events[i], ms, FALSE) == WAIT_OBJECT_0;
}

/*
 * The copies made that have not said yet they run (mg_host_fork_started, their last step of a fork): one ended before it did
 * hung on its way, and the log says where (fork_say_hung).
 */
enum { FORK_WATCH = 16 };
static struct {
    HANDLE thread;
    DWORD id;                           /* the process's, whichever handle it is ended by */
    volatile LONG started;
} g_watch[FORK_WATCH];
static int g_watch_at = -1;             /* in a copy, its own place there in its parent */
static HANDLE g_watch_parent;

void mg_host_fork_started(void)
{
    LONG one = 1;
    SIZE_T done;
    if (g_watch_at >= 0 && g_watch_parent && nt.write_vm)
        nt.write_vm(g_watch_parent, (PVOID)&g_watch[g_watch_at].started, &one, sizeof(one), &done);
    g_watch_at = -1;
}

static void fork_unwatch(HANDLE p, bool say)
{
    static char text[4096];
    static volatile LONG busy;
    const DWORD id = GetProcessId(p);
    int i;
    for (i = 0; i < FORK_WATCH && id; i++) {
        HANDLE thread = g_watch[i].thread;
        if (g_watch[i].id != id || !thread || InterlockedCompareExchangePointer((PVOID volatile *)&g_watch[i].thread, NULL, thread) != thread) continue;
        if (say && !g_watch[i].started && WaitForSingleObjectEx(p, 0, FALSE) != WAIT_OBJECT_0 && InterlockedExchange(&busy, 1) == 0) {
            char *line = text, *nl;
            text[0] = 0;
            say_hung(text, sizeof(text), 0, p, thread);
            mg_warn("fork: a copy (host process %u) is ended that had not come out of its fork: it hung", (unsigned)id);
            while (*line) {
                nl = strchr(line, '\n');
                if (nl) *nl = 0;
                if (*line) mg_warn("fork: %s", line);
                if (!nl) break;
                line = nl + 1;
            }
            InterlockedExchange(&busy, 0);
        }
        CloseHandle(thread);
        return;
    }
}

int mg_host_fork(mg_hproc *child, u32 *host_id, char *why, size_t size)
{
    mg_rtl_process_info info;
    HANDLE self = NULL;
    mg_ntstatus st;
    int watch;
    nt_find();
    if (!nt.clone || !nt.dup || !nt.resume) {
        snprintf(why, size, "ntdll has no RtlCloneUserProcess");
        return -1;
    }
    st = nt.dup(GetCurrentProcess(), GetCurrentProcess(), GetCurrentProcess(), &self,
                PROCESS_VM_READ | PROCESS_VM_WRITE | PROCESS_VM_OPERATION | PROCESS_QUERY_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE |
                    PROCESS_TERMINATE | PROCESS_DUP_HANDLE,
                2 /* OBJ_INHERIT */, 0);
    if (st < 0) self = NULL;
    memset(&info, 0, sizeof(info));
    info.length = sizeof(info);
    /* (One fork at a time: mg_proc_fork holds the processes' table.) */
    for (watch = 0; watch < FORK_WATCH && g_watch[watch].thread; watch++) {}
    if (watch < FORK_WATCH) g_watch[watch].started = 0;
    clone_locks_keep();
    st = nt.clone(MG_CLONE_SUSPENDED | MG_CLONE_INHERIT_HANDLES, NULL, NULL, NULL, &info);
    if (st == MG_STATUS_PROCESS_CLONED) {
        /* The copy: its parent's handle, handed down by the same value, kept from any copy of its own; the system's views. */
        u64 bytes = 0;
        u32 offs[1];
        int views, locks = clone_locks_mend(self, offs, 1);
        g_parent = self;
        views = clone_views_mend(self, 64u << 20, &bytes, NULL, 0);
        snprintf(why, size, "%d of the parent's views made again (%llu KB), %d of ntdll's locks released", views,
                 (unsigned long long)(bytes >> 10), locks);
        SetUnhandledExceptionFilter(copy_unhandled);
        if (self) mg_host_handle_inherit(self, false);
        mg_host_threads_after_fork();
        memset(g_watch, 0, sizeof(g_watch));
        g_watch_at = watch < FORK_WATCH ? watch : -1;
        g_watch_parent = self;
        return 0;
    }
    if (self) CloseHandle(self);
    if (st < 0) {
        snprintf(why, size, "RtlCloneUserProcess: 0x%08lx", (unsigned long)st);
        return -1;
    }
    if (watch < FORK_WATCH) {
        g_watch[watch].id = (DWORD)(mg_addr)info.client.process;
        g_watch[watch].thread = info.thread;
    }
    nt.resume(info.thread, NULL);
    if (watch >= FORK_WATCH) CloseHandle(info.thread);
    *child = (mg_hproc)(mg_addr)info.process;
    *host_id = (u32)(mg_addr)info.client.process;
    return 1;
}

mg_hproc mg_host_parent(void) { return (mg_hproc)(mg_addr)g_parent; }
u32 mg_host_pid(void) { return (u32)GetCurrentProcessId(); }

bool mg_hproc_read(mg_hproc p, mg_addr at, void *buf, size_t n)
{
    SIZE_T done = 0;
    nt_find();
    return p && nt.read_vm && nt.read_vm((HANDLE)(mg_addr)p, (PVOID)at, buf, n, &done) >= 0 && done == n;
}

bool mg_hproc_write(mg_hproc p, mg_addr at, const void *buf, size_t n)
{
    SIZE_T done = 0;
    nt_find();
    return p && nt.write_vm && nt.write_vm((HANDLE)(mg_addr)p, (PVOID)at, (PVOID)buf, n, &done) >= 0 && done == n;
}

/* A signal's end as a copy's exit code says it (mg_hproc_kill, mg_host_exit_now): 'MG' and the signal. */
#define MG_SIGNAL_CODE 0x4D470000u

bool mg_hproc_ended(mg_hproc p, u64 timeout_ns, int *status)
{
    DWORD code;
    if (!p) return false;
    if (WaitForSingleObjectEx((HANDLE)(mg_addr)p, (DWORD)((timeout_ns + 999999ull) / 1000000ull), FALSE) != WAIT_OBJECT_0) return false;
    code = process_exit_code((HANDLE)(mg_addr)p);
    if ((code & 0xFFFF0000u) == MG_SIGNAL_CODE) *status = (int)(code & 0x7F);
    else if (code < 0x100) *status = (int)(code << 8);
    else if (code == 0xC0000005u || code == 0xC00000FDu) *status = 11;      /* an access violation, a stack overflow: SIGSEGV */
    else if (code == 0xC000001Du || code == 0xC0000096u) *status = 4;       /* an illegal or privileged instruction: SIGILL */
    else if (code == 0x80000002u) *status = 7;                              /* misaligned data: SIGBUS */
    else if (code == 0xC0000094u || code == 0xC0000095u) *status = 8;       /* division by zero, overflow: SIGFPE */
    else if (code == 0xC0000409u) *status = 6;                              /* a fast fail: SIGABRT */
    else if (code == 0x80000003u) *status = 5;                              /* a breakpoint: SIGTRAP */
    else *status = 9;                                                       /* ended from outside: as SIGKILL */
    return true;
}

bool mg_hproc_kill(mg_hproc p, int status)
{
    int sig = (status & 0x7f) ? (status & 0x7f) : 9;
    nt_find();
    if (p) fork_unwatch((HANDLE)(mg_addr)p, true);
    return p && nt.terminate && nt.terminate((HANDLE)(mg_addr)p, (mg_ntstatus)(MG_SIGNAL_CODE | (u32)sig)) >= 0;
}

void mg_hproc_close(mg_hproc p)
{
    if (!p) return;
    fork_unwatch((HANDLE)(mg_addr)p, false);
    CloseHandle((HANDLE)(mg_addr)p);
}

mg_hproc mg_hproc_open(u32 host_id)
{
    HANDLE h = NULL;
    struct {
        ULONG length;
        HANDLE root;
        PVOID name;
        ULONG attributes;
        PVOID sd, qos;
    } oa;
    mg_client_id cid;
    nt_find();
    if (!nt.open_process) return 0;
    memset(&oa, 0, sizeof(oa));
    oa.length = sizeof(oa);
    cid.process = (HANDLE)(mg_addr)host_id;
    cid.thread = NULL;
    if (nt.open_process(&h, PROCESS_VM_READ | PROCESS_VM_WRITE | PROCESS_VM_OPERATION | PROCESS_QUERY_INFORMATION | PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE |
                                PROCESS_TERMINATE,
                        &oa, &cid) < 0)
        return 0;
    return (mg_hproc)(mg_addr)h;
}

void mg_host_exit_now(int status)
{
    u32 code = (status & 0x7f) ? MG_SIGNAL_CODE | (u32)(status & 0x7f) : (u32)((status >> 8) & 0xff);
    nt_find();
    if (nt.terminate) nt.terminate(GetCurrentProcess(), (mg_ntstatus)code);
    for (;;) Sleep(1000);
}

#endif /* _WIN32 */
