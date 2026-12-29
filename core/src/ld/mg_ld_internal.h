/* The linker's own structures, shared with the patcher (arm/mg_patch.c). */
#ifndef MG_LD_INTERNAL_H
#define MG_LD_INTERNAL_H

#include "../elf/mg_elf.h"
#include "mg_ld.h"

typedef struct mg_svc_site {
    mg_addr pc;               /* bit 0: Thumb */
    struct mg_svc_site *next;
    /* Left as the file has it, a hardware breakpoint on it (mg_patch.c, "left as the file has it"): an svc, or a
       thread-pointer read into tp_reg (-1 for an svc, patched or not). */
    bool watched;
    i8 tp_reg;
    /* A thread-pointer read left as the file has it with no breakpoint, answered where its value is first used (mg_patch.c,
       "at its use"): that load's or store's address (bit 0: Thumb) and its offset from the register; 0 for any other site. */
    i32 use_offset;
    mg_addr use;
} mg_svc_site;

/* One of the host allocations a library's addresses are made of, where they are more than its one reservation (mg_ld_text.c). */
typedef struct mg_ld_part {
    u8 *at;
    size_t size;
    bool view;                 /* a view of its text's section (mg_section_unmap), else a reservation (mg_mem_release) */
} mg_ld_part;

/*
 * Where a library's bytes are: a buffer of the whole file, or an APK's stored (not deflated) entry, read where it lies a piece
 * at a time. The WebView's library is 70 MB stored in its APK: read into a buffer first, it needed that much address space
 * again beside its image, and Play Store, with Google Play services hosted, had not both (its sign-in page had no WebView).
 * And what the shared code of libraries (mg_ld_text.c) knows it by: the file it is, or is in, which may be read again for
 * the pages filled as they are touched (`refill`: an APK's stored entry, a file of the Android root's -- neither changes
 * while the app runs); the entry's CRC-32 and size, by which a copy in another scope finds the same bytes (`keyed`).
 *
 * A library that is a file of its own -- the Android root's, or the app's in its data folder, loaded by its path
 * (System.load) or found in a folder of such -- was read whole into a buffer, and its image was a private copy. Facebook
 * loads its libcoldstart.so (35 MB) and libscrollmerged.so (19 MB) so from lib-compressed: a 35 MB buffer of addresses for a
 * moment at every start, and 54 MB of private memory, every page of their code committed and read whether it ran or not
 * (0.1.0.877). Such a file is read where it is now (`fh`), and its pages are filled as they are touched from it again
 * (`refill`), as an APK's stored entry's are: Linux's linker maps it so, and an app that writes over a library it has
 * loaded changes it there too. (A deleted one stays readable through the handle: mg_path_unlink moves a file in use aside.)
 */
typedef struct lib_source {
    const u8 *file;             /* the whole file, or NULL */
    struct mg_file *fh;         /* else the file, read where it is a piece at a time (open_lib_file), or NULL */
    const struct mg_zip *zip;   /* else the APK, */
    u64 at;                     /* and where the entry's bytes begin in it */
    size_t size;
    const char *path;           /* the APK's or the file's path; NULL where not known */
    char *owned_path;           /* that path where the loader made it (a file's): freed with the source */
    char *guest;                /* an app's file's path as the app knows it (a folder of mg_ld_load_file_at's), or NULL: the loader frees it */
    u32 crc;
    u64 stamp;                  /* a file of its own: what tells it from another and from itself written anew (its size, times and number), 0 where not known */
    bool keyed, refill;
} lib_source;
bool mg_ld_src_read(const lib_source *s, u64 off, void *dst, size_t n);

typedef struct mg_ld_text mg_ld_text;

#if MG_ARCH_ARM32 || MG_ARCH_X86
#define MG_LD_SOINFO 1
/*
 * The beginning of the record 32-bit bionic's linker keeps of a library (Android 9's linker/linker_soinfo.h). To an app made
 * for an Android before 7 dlopen gives the record's address as the handle (soinfo::to_handle), as every earlier Android did,
 * and such apps read it: WeChat 6.6.7 (target 23) looks through the symbols of libicuuc.so by its handle, for the number
 * ICU's functions end in on this Android ("u_getVersion_60"), and read our own record so: a null pointer, and the app ended
 * (report #338). The fields as Android 9 has them, down to the last one that is at the same place since Android 4: those it
 * calls unused are 0, and flags do not say that a version of the record and the fields it brings follow (FLAG_NEW_SOINFO).
 */
typedef struct mg_soinfo {
    char old_name[128];         /* its DT_SONAME */
    const ElfW(Phdr) *phdr;     /* 0x80 */
    size_t phnum;
    mg_addr unused0;
    mg_addr base;               /* 0x8c: its first page */
    size_t size;
    u32 unused1;
    const ElfW(Dyn) *dynamic;   /* 0x98 */
    u32 unused2, unused3;
    struct mg_soinfo *next;     /* 0xa4: the library loaded after it */
    u32 flags;
    const char *strtab;         /* 0xac */
    const ElfW(Sym) *symtab;    /* 0xb0 */
    size_t nbucket, nchain;     /* of DT_HASH, 0 where it has none */
    const u32 *bucket, *chain;
    mg_addr **plt_got;          /* 0xc4: 0, as on ARM and x86 */
    const mg_reloc *plt_rel;
    size_t plt_rel_count;
    const mg_reloc *rel;
    size_t rel_count;
    const mg_addr *preinit_array;
    size_t preinit_array_count;
    const mg_addr *init_array;  /* 0xe0 */
    size_t init_array_count;
    const mg_addr *fini_array;
    size_t fini_array_count;
    mg_addr init_func, fini_func;
#if MG_ARCH_ARM32
    const void *exidx;          /* 0xf8 */
    size_t exidx_count;
#endif
    size_t ref_count;
    struct {
        mg_addr l_addr;
        const char *l_name;
        const ElfW(Dyn) *l_ld;
        void *l_next, *l_prev;
    } link_map_head;
    bool constructors_called;
    mg_addr load_bias;          /* ARM's 0x11c */
} mg_soinfo;
#endif

struct mg_lib {
#ifdef MG_LD_SOINFO
    mg_soinfo so;              /* first: the library's handle is this record's address */
#endif
    char *name, *soname;
    u8 *map;                   /* the whole reservation: island, image, island; or, placed, the image and what follows it */
    size_t map_size;
    /*
     * Loaded where the app said (android_dlopen_ext, ANDROID_DLEXT_RESERVED_ADDRESS): the image is in the app's own
     * reservation, which is the app's to keep and give back, and the island below it, if any, is a reservation of its own.
     */
    bool placed;
    u8 *base;                  /* load bias: where vaddr 0 is */
    mg_addr vmin, vmax;        /* the PT_LOADs' span, page-aligned */
    u64 committed;             /* its segments' pages, committed as it was mapped: its part of mg_ld_image_bytes */
    ElfW(Phdr) *phdr;
    int phnum;
    const ElfW(Dyn) *dyn;

    const char *strtab;
    const ElfW(Sym) *symtab;
    u32 nsyms;
    /* The GNU hash table's bloom filter is of words of the class's width; its buckets and chains are 32-bit words in both. */
    const mg_addr *gnu_bloom;
    const u32 *gnu_buckets, *gnu_chain;
    u32 gnu_nbuckets, gnu_symoffset, gnu_bloom_size, gnu_bloom_shift;
    const u32 *sysv_bucket, *sysv_chain;
    u32 sysv_nbucket, sysv_nchain;

    const mg_reloc *rel, *jmprel;     /* REL on the 32-bit ABIs, RELA on the 64-bit ones */
    size_t relsz, pltrelsz;
    const u8 *android_rel;
    size_t android_relsz;
    const mg_addr *relr;
    size_t relrsz;

    mg_addr init_fn;           /* vaddr, 0 for none */
    const mg_addr *init_array;
    u32 init_array_count;

    char **needed_names;
    mg_lib **needed;           /* NULL for a system library */
    int nneeded;
    mg_lib **scope;            /* itself, then its DT_NEEDED closure breadth-first */
    int nscope;

    const void *exidx;
    int exidx_count;

    bool has_tls;
    bool tls_ready;            /* its initial data relocated: threads' blocks are given it (mg_tls_ready) */
    mg_addr tls_offset;        /* of this library's block from the guest thread pointer */
    mg_addr tls_filesz, tls_memsz, tls_align;
    u32 tls_module;
    const u8 *tls_image;
    /* Its block has no place in the static one (ld/mg_tls.c, "dynamic"): each thread's is made at its first __tls_get_addr,
       and tls_dynamic_id tells this library's from one an unloaded library of the same module number left there. */
    bool tls_dynamic;
    u32 tls_dynamic_id;

    /* Code the patcher adds, within a branch's reach of the text: [0] below the image, [1] above it. */
    u8 *island[2];
    u8 *island_host;           /* a placed library's [0]: the host's reservation it is in, of island_size[0] bytes */
    u8 *lent, *lent_end;       /* a placed library's: what mg_mmap_lend took out of the app's mapping for it */
    size_t island_size[2], island_used[2], island_committed[2];

    bool relocated, sealed, inited, initing;
    bool gone;                 /* its process has ended and its image with it (mg_ld_unload_scope): nothing is to be looked for in it */
    bool debug_listed;         /* in the linker's list of libraries (mg_ld_debug.c) */
    int service_scope;         /* service loader namespace; zero for the client and boot */
    bool runtime;              /* one of Android's own (mg_ld_load_runtime), not the app's: the two never see each other */
    char *android_path;        /* its path as Android's has it, /system/lib64/<name> or the app's file (mg_ld_lib_path), made once */
    const char *absent;        /* a library of the app's it needs that no APK or folder has: what loading it says it lacks (mg_ld_absent_needed) */
    bool go;                   /* one of Go's: its build ID note (mg_ld_lib_is_go) */
    /*
     * In the global group, as bionic's linker has it: opened by dlopen with RTLD_GLOBAL (it and the libraries that call
     * loaded with it), or marked DF_1_GLOBAL. Every import of a library of its kind is looked up there first (mg_ld.c,
     * resolve).
     */
    bool global;
    mg_ld_stats stats;
    /* Its imports nothing provides, each once (stats.unresolved of them): their names in its string table, for the log. */
    const char **unresolved;
    u32 unresolved_cap;
    /* Its weak imports nothing provides, 0 (stats.weak_absent of them), likewise. */
    const char **weak_absent;
    u32 weak_absent_cap;
    mg_svc_site *svc_sites;    /* immutable once executable; only our registered traps may resume */
    /*
     * Its executable sections (.text, .plt...), [start, end) by address, from the file's section headers when they agree
     * with its segments: where the patcher looks for instructions. Read-only data shares the executable segment (gold's
     * layout, lld's with --no-rosegment), and a table in libmetasec_ov.so's .rodata holds the word of an ARM svc 0. None
     * known (ncode 0): the executable segments, whole.
     */
    mg_addr code[8][2];
    int ncode;
    /*
     * ARM64: spans of data among that code, [start, end) by address in ascending order, from the mapping symbols of the
     * library's symbol table where it has one (mg_ld.c, read_data_spans): hand-written assembly's constants. Words there
     * are not counted as instructions that write x18 (arm64/mg_patch_arm64.c). None known: none left out.
     */
    mg_addr (*data)[2];
    int ndata;
    /*
     * x86_64, x86: its code's pages, a bit each by address from base, whose bytes were as even as enciphered ones when it
     * was loaded (x86/mg_patch_x86.c: code it unpacks as it runs, not walked then); 32-bit ARM: those of the code its init
     * function unpacks, a packer's (arm/mg_patch.c). A bit is cleared as the page is walked once the app has written it and
     * made it executable again (mg_patch_unpacked). NULL where it has none.
     */
    u8 *packed;
    /*
     * Its code and read-only data shared with its copies in other scopes, and filled as it is touched (mg_ld_text.c): the
     * text it maps [tlo, thi) of its image from (by address from base), NULL for a private copy as before; the host
     * allocations its addresses are then made of; per page of that span, whether the loader gave it its access in this
     * copy (seen) and whether the app has taken that over (app: mprotect, an mmap over it).
     */
    mg_ld_text *text;
    bool text_made;            /* the copy that made its text (the others map it) */
    bool text_spanned;         /* its span shown from the file of its patched pages (mg_ld_text.c, span_show; BlackBerry 10) */
    mg_addr tlo, thi;
    mg_addr lead;              /* how far past a view's granule its first page is: as its bytes are in its file, which its text then shows (mg_ld_text.c) */
    mg_ld_part *parts;
    int nparts;
    u8 *text_seen, *text_app;
    /* The patch made where its text was mapped (mg_ld_text_patch), not in seal_text; and what of it a copy takes over. */
    bool patched;
    u8 **abs;                  /* 32-bit ARM: the words the patcher wrote an address of the library's own into (mg_patch_abs) */
    u32 nabs, abs_cap;
    size_t island_patched[2];  /* island_used once patched, before relocation's stubs */
    mg_ld_stats patch_stats;
    mg_lib *next;
};

/*
 * The shared code (mg_ld_text.c), for map_library: the span [tlo, thi) of a library's image its text would hold, set in
 * lib with how far past a granule's edge the image is to begin (false: none of a view's granule); the text of another copy with
 * these very bytes and layout, NULL for none; whether this copy is to make one; its addresses reserved in parts round its text
 * (a scratch reservation of the span for a copy that makes one, else the views of `t`): NULL where they could not be had,
 * the caller reserves them whole as before.
 */
bool mg_ld_text_span(mg_lib *lib, const lib_source *src);
/*
 * How large the library's islands are to be where that is known without counting over its code: by a text of it in the process, or
 * by the record on disk of one an earlier start made -- a text is made of that now, *held: the library's own copy's to map as
 * mg_ld_text_find's, or to let go. 0 where neither is.
 */
size_t mg_ld_text_islands(mg_lib *lib, const lib_source *src, mg_ld_text **held);
/* A copy's hold of a text given up: the text goes with the last. */
void mg_ld_text_let_go(mg_ld_text *t);
mg_ld_text *mg_ld_text_find(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl);
bool mg_ld_text_wanted(mg_lib *lib, const lib_source *src);
u8 *mg_ld_text_reserve(mg_lib *lib, mg_ld_text *t, size_t map_size, size_t below);
/*
 * The same for a library the app placed in a reservation of its own, at lib->map: true when its addresses there are in parts, its island of `below`
 * bytes before the image among them, a copy of *text's or for one of its own to be made (as a private copy, lib->thi 0, where they could not
 * be had again); false where they are the app's memory as before, or, *lost, nobody's any more.
 */
bool mg_ld_text_place(mg_lib *lib, size_t below, mg_ld_text **text, bool *lost);
/* One so placed that did not load after all: its addresses the app's again. */
void mg_ld_text_unplace(mg_lib *lib);
/* (The tests: images from this size on have an island below them too, 0: as they do; and what is left before any big reservation, -1: as it is.) */
void mg_ld_test_below_from(size_t size);
void mg_ld_test_placed_before(i32 bytes);
/* (And placed libraries fail to load once their addresses are taken out of the app's range, as for want of memory.) */
void mg_ld_test_fail_placed(bool on);
/* (And `fn` called in mg_ld_text_place, its addresses given back and not taken again yet; it may call no function of the host's that gives any.) */
void mg_ld_text_test_gap(void (*fn)(void));
/* Whether a text is of this layout (its islands as far from the image). */
bool mg_ld_text_fits(const mg_ld_text *t, size_t map_size, size_t below, size_t isl);
/* How far past a granule's edge the library is to begin for its file to be shown there: its headers read (phdr, phnum, vmin). */
size_t mg_ld_text_lead_of(const mg_lib *lib, const lib_source *src);
/* A copy of `t`'s: whether the segment's pages [lo, hi) (by address from base) outside its text are its own to commit and read. */
void mg_ld_text_own_parts(const mg_lib *lib, mg_addr lo, mg_addr hi, mg_addr out[2][2], int *n);
/* A copy of a text's, its segments read: the pages of its text with addresses of its own, and its code outside the text, as the text's
   are. False where it could not be read, or its file's views were refused their access: it is mapped again. */
bool mg_ld_text_fill_own(mg_lib *lib, const lib_source *src);
/*
 * The first copy: patched where it is mapped, the patch recorded, its text made and its span swapped for its views. False
 * only where its span was taken by another allocation in the moment it was given back for the views, or the views of its file were
 * refused the access its code is to have: the library is then mapped again, at other addresses (map_library's caller).
 */
bool mg_ld_text_make(mg_lib *lib, const lib_source *src, size_t map_size, size_t below, size_t isl);
/* A copy of a text's: its islands, traps and counts as the first copy's patch made them. */
void mg_ld_text_clone(mg_lib *lib);
/* Its addresses back: views unmapped, reservations released; its text let go with its last copy. */
void mg_ld_text_release(mg_lib *lib);
/* The private bytes a copy of a text has committed of its image (its granules of its own; the rest is the text's). */
u64 mg_ld_text_span_committed(const mg_lib *lib);
/* Tests: texts made from now on with their second granule each copy's own, as 32-bit ARM's PLT makes one (any processor). */
void mg_ld_text_test_own(bool on);
/* Tests: libraries shown from their files where they can be (1), or never (0: a section's copy of them); -1: as the flags say. */
void mg_ld_text_test_straight(int on);
/* Tests: texts filled and patched as touched on a host that refuses it for the app's code (x86_64 Windows: the core's own code alone then touches them). */
void mg_ld_text_test_demand(bool on);
/* Tests: the views of libraries' files are refused their access while this is on. */
void mg_ld_text_test_refuse(bool on);
/* Tests: this many times there is no memory for the pages of such a view that the patch writes into. */
void mg_ld_text_test_no_memory(int times);
/* Tests: how many of the pages of a copy's span do not hold what they are to (its file's bytes, the patch's, its own addresses), of *looked; -1 where it has no text or its file is gone. */
int mg_ld_text_test_differs(const mg_lib *lib, int *looked);
/*
 * Tests: the next `times` first copies' spans taken by an allocation of the tests' own in the moment they are given back
 * for their text's views, as another thread's mapping takes one (mg_ld_text_make); mg_ld_text_test_spans_free gives those
 * back. How many were taken so far.
 */
void mg_ld_text_test_take_spans(int times);
/*
 * Tests: records kept of texts of `size` bytes and more (0: as many as ever); every text made anew and compared with its record
 * (the flag ld-check-records); how many agreed so far, and how many did not.
 */
void mg_ld_text_test_record_from(size_t size);
void mg_ld_text_test_records_checked(bool on);
void mg_ld_text_test_records_counted(int *agreed, int *differed);
void mg_ld_text_test_records_clean(void);
/*
 * The libraries the records of an earlier build of Megler's name, the i-th of them (an APK's entry, or a file of its own); false past the
 * last. Gathered by mg_ld_records_note_before, as the folder is named in a process that only compiles (mg_compile_only). And whether
 * the library has a record of this build.
 */
void mg_ld_records_note_before(void);
bool mg_ld_record_before(int i, const char **name, bool *keyed);
bool mg_ld_record_there(const char *name, const lib_source *src);
/* When the patcher and the loader were compiled: a record on disk is good for one build of them. */
const char *mg_patch_build(void);
const char *mg_ld_build(void);
int mg_ld_text_test_spans_taken(void);
void mg_ld_text_test_spans_free(void);
/* 32-bit ARM's patcher: a word at `at` written with an address of the library's own, which another copy's differs in. */
void mg_patch_abs(mg_lib *lib, u8 *at);
/* What makes a patcher's output differ beside the library's bytes: its flags (trap-svc and the like). */
u32 mg_patch_env(const mg_lib *lib);

/*
 * `size` bytes of island within `reach` bytes of `near` (0 reach: anywhere),
 * writable until the library is sealed. NULL when no island is close enough or
 * they are full.
 */
u8 *mg_island_alloc(mg_lib *lib, mg_addr near_addr, size_t size, size_t reach);

/* arm/mg_patch.c: everything done to one executable segment before it is made executable. */
void mg_patch_segment(mg_lib *lib, u8 *seg, size_t size);
#if MG_ARCH_ARM64
/* arm64/mg_patch_arm64.c: whether `at` (from base) is among the data its mapping symbols mark among a library's code. */
bool mg_patch_in_data(const mg_lib *lib, mg_addr at);
/*
 * arm64/mg_x18_arm64.c, the virtual x18: whether it is made (Windows unless no-virtual-x18; elsewhere virtual-x18, or as
 * mg_patch_set_virtual_x18 says). A segment's pass, NULL where it is not made: begun; shown each word of its code that
 * mg_x18_maybe lets through, as the file has it, before the walk patches it (`lo`, `hi` the code range); the count of
 * those that write x18; each one that names x18 rewritten once the walk is done, the guest's thread pointer at
 * `where`/`offset` as mg_patch_segment has it; let go.
 */
typedef struct mg_x18_pass mg_x18_pass;
bool mg_x18_on(void);
mg_x18_pass *mg_x18_begin(mg_lib *lib);
/* (18 in a field a general register can be in, bits 0, 5, 10, 16; or an exclusive load's top bits, of any size.) */
#define mg_x18_maybe(w)                                                                                                \
    (((w) & 31u) == 18u || (((w) >> 5) & 31u) == 18u || (((w) >> 10) & 31u) == 18u || (((w) >> 16) & 31u) == 18u ||   \
     (((w) >> 22) & 0xFFu) == 0x21u)
void mg_x18_see(mg_x18_pass *c, u32 at, u32 w, u32 lo, u32 hi);
u32 mg_x18_writes(const mg_x18_pass *c);
void mg_x18_rewrite(mg_x18_pass *c, u32 where, u32 offset);
void mg_x18_free(mg_x18_pass *c);
#endif
#if MG_ARCH_X86_64 || MG_ARCH_X86 || MG_ARCH_ARM32
/*
 * x86/mg_patch_x86.c, arm/mg_patch.c: the library's packed pages among [p, p + size), written by the app and being made
 * executable, walked now.
 */
void mg_patch_unpacked(mg_lib *lib, u8 *p, size_t size);
/* 32-bit ARM: the same of what a library wrote into its data and makes executable (arm/mg_patch.c). */
void mg_patch_data_run(mg_lib *lib, u8 *p, size_t size);
#endif
#if MG_ARCH_ARM32
/*
 * arm/mg_patch.c: whether the executable PT_LOAD at `vaddr` of a library with these program headers and DT_INIT `init` (0:
 * none) is a packer's bytes, its init function in an executable segment of its own past the library's data, which unpacks
 * them as the library loads (not walked as it loads; mg_patch_unpacked walks them once unpacked). For the tests:
 * mg_patch_set_packed_test makes every executable segment of the library of that name so (NULL: none).
 */
bool mg_patch_packed_by_init(const ElfW(Phdr) *phdr, int phnum, mg_addr init, mg_addr vaddr);
void mg_patch_set_packed_test(const char *name);
/* A defined function of this ELF alone. Does not run an IFUNC resolver. */
bool mg_ld_exports_function(const mg_lib *lib, const char *name);
bool mg_patch_lib_pristine(const mg_lib *lib);
/*
 * One to be so on a host with hardware breakpoints: its sites at breakpoints where one stops a thread, patched where none
 * does, and what needs none (reads answered at their use, its PLT) as the file has it.
 */
bool mg_patch_lib_watched(const mg_lib *lib);
/*
 * The sites of a segment of a library left as the file has it (`seg`, `size` bytes, inside lib's image; lib's code
 * sections say what is code, all of it when it knows none), in the order they are given hardware breakpoints: system
 * calls first, then thread-pointer reads whose value goes elsewhere, then those answered at the fault of their value's
 * first use, which take none. How many there are; the first `cap` of them in `out`.
 */
typedef struct mg_pristine_site {
    u32 at;            /* the site's offset in the segment */
    bool thumb, svc;   /* an svc, else a thread-pointer read */
    i8 reg;            /* a read's register */
    bool at_use;       /* a read answered at its use (no breakpoint): the load or store at `use` faults */
    u32 use;           /* that load's or store's offset in the segment */
    i32 offset;        /* its offset from the register */
} mg_pristine_site;
u32 mg_patch_pristine_sites(const mg_lib *lib, const u8 *seg, size_t size, mg_pristine_site *out, u32 cap);
/*
 * The instructions that put the guest's thread pointer in `reg`, changing nothing else, written at `out` (24 bytes at the
 * most): how many bytes they are, 0 where the host's thread block is not to be read so.
 */
u32 mg_patch_tp_code(u8 *out, bool thumb, int reg);
/* A site answered at its use, recorded as the loader records it (for the tests): `use` with bit 0 set for Thumb. */
void mg_patch_record_tp_at_use(mg_lib *lib, u8 *site, bool thumb, int reg, mg_addr use, i32 offset);
#endif
/* How many thread-pointer reads a file's executable bytes hold, to size the islands before mapping. */
u32 mg_patch_count_tp_reads(const u8 *bytes, size_t size);
/* Tests: where the patcher's walks look next (mg_patch.c): `what` 0 site_next, a walk of halfwords; 1 word_next, of words; 2 plt_next, of a PLT's entries. */
size_t mg_patch_test_next(const u8 *b, size_t i, size_t size, int what);
/* A stub for an import nothing provides: logs the name when called, returns 0. In the library's island. */
mg_addr mg_patch_unresolved_stub(mg_lib *lib, const char *name);

/* The linker's list of libraries, r_debug's (mg_ld_debug.c): a library is added once relocated, and taken out when unloaded. */
void mg_ld_debug_add(mg_lib *lib);
void mg_ld_debug_remove(mg_lib *lib);
/* The libraries loaded, in order, for walking without the list's lock (none is ever unloaded). */
mg_lib *mg_ld_first_lib(void);

/* bionic/: a system symbol by name, and whether a soname is the system's. */
void *mg_bionic_find(const char *name);
char **mg_bionic_initial_argv(void);   /* bionic/mg_libc_misc.c: argv, envp and the auxiliary vector, as init functions get them */
bool mg_bionic_is_system_lib(const char *soname);

/* Guest thread-local storage (ld/mg_tls.c). */
#define MG_TCB_SLOTS 16
/*
 * x86_64, ARM64 and 32-bit ARM: the last of the block's slots, which no bionic has, holds the thread's stack for the system
 * calls of libraries' own led out to the core (x86/mg_patch_x86.c; arm64/mg_patch_arm64.c; arm/mg_patch.c, a library of
 * Go's), once a library has one: every thread's block gets it then (mg_tls_syscall_stacks), the block of a thread made
 * later as it is made.
 * mg_patch_syscall_stack_new makes one (the thread's own stack's bounds where the host's thread block does not say them,
 * NULL where they are not known; the host's thread block, NULL where it is not known), _free gives it back.
 */
#define MG_TCB_SYSCALL 15
/*
 * ARM64 on Windows: the slot before it holds the thread's own TEB, as the thread is given its block -- where the entry of a
 * system call led out finds it to put back into x18 (arm64/mg_patch_arm64.c), which code of before Android 10 may have
 * used as a register of its own. NULL elsewhere. No bionic has a slot 14 either.
 */
#define MG_TCB_HOST 14
/*
 * ARM64: the slot before that holds the thread's virtual x18 -- the value code that uses x18 as a register of its own
 * keeps there once the loader has rewritten it (arm64/mg_x18_arm64.c): on Windows the real x18 is the thread's TEB. No
 * bionic has a slot 13 either; it starts zero, and a guest signal's handler finds it as the code it interrupted left it.
 */
#define MG_TCB_X18 13
void mg_tls_syscall_stacks(void);
void *mg_patch_syscall_stack_new(void *own_lo, void *own_hi, void *host_block);
void mg_patch_syscall_stack_free(void *stack);
/*
 * x86_64 and ARM64: for a signal's handler run inside a call led out (bionic/mg_libc_misc.c, handler_moved; ARM32's block is
 * read there). mg_patch_syscall_stack_inner says whether a call of the thread's is under way (`busy`) and made on the block's
 * stack (`on_block`: `here`, the caller's place, is on it), and makes a block of words for the handler's own calls: below
 * `here` there, right under the block's words otherwise. NULL where none is under way or 32 KB are not left below it.
 * mg_patch_on_stack calls fn(arg) with the stack pointer at `top`, 16 bytes aligned, and comes back on the caller's stack.
 */
void *mg_patch_syscall_stack_inner(void *block, mg_addr here, bool *busy, bool *on_block);
void mg_patch_on_stack(void *arg, void (*fn)(void *), void *top);
#define MG_TLS_STATIC_MAX 16384u
/* A library's block given its place and module number, before relocation, which needs both. */
bool mg_tls_register(mg_lib *lib);
/* Its initial data, now relocated, copied into every thread's block, and into every block made from now on. */
void mg_tls_ready(mg_lib *lib);
/* An unloaded library's: no block made from now on is given its data, and its place in the blocks and its module number
   are free for a library loaded later (its process's threads are stopped for good: mg_ld_unload_scope). */
void mg_tls_forget(mg_lib *lib);
/* The calling thread's guest thread pointer, made on first use. */
void **mg_tls_thread_pointer(void);
void mg_tls_thread_exit(void);
/* The address of a thread-local variable: the module number R_ARM_TLS_DTPMOD32 gave, and an offset in its block. */
void *mg_tls_get_addr(u32 module, mg_addr offset);

#endif
