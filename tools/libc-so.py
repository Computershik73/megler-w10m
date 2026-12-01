"""Writes the sources of Megler's libc.so for one ABI: Android 9's libc as a library file of its own.

    python tools/libc-so.py ABI NDK_STUB OUT_DIR

ABI is armeabi-v7a, arm64-v8a, x86_64 or x86; NDK_STUB the NDK's libc.so for that ABI and API level 28 (its sysroot's
usr/lib/<triple>/28/libc.so, a stub with Android 9's exports and their versions); OUT_DIR gets libc.S and libc.map,
which tools/build-libc.sh assembles and links with the NDK's clang into libc.so.

Every function Android 9's libc exports is a stub of a few instructions in libc.so's text that jumps on through an entry
of libc.so's GOT, the import `__megler_<name>`, which Megler's loader binds to the core's implementation of the function
as it binds any import (ld/mg_ld.c). A stub is a jump, not a call: the return address, the stack and every argument
register are the caller's, as they would be in Android's own function, and only a register the ABI lets a call's veneer
change is used (r12 on ARM, x16 on ARM64, none on x86_64, whose jump is through memory; ecx on x86, which no
function of the C library takes an argument in -- ___tls_get_addr takes its own in eax).

Two stubs an app hooks inline, __openat and ___close, begin with a pad of nops a hook copies as it is (HOOKABLE), and
___close, which Android 9's libc.so has in its .symtab and does not export, is a local function of libc.so's too
(INTERNAL). open() and openat() and their kin, and close(), are not stubs but bionic's own code, in C, which goes on
through those two as bionic's does (tools/libc-calls.c, CALLS): an app's hook there sees every open and close.

Each export keeps its version (LIBC, LIBC_N, LIBC_O, LIBC_P, LIBC_DEPRECATED), as the version script libc.map gives it.
Android's data objects (environ, __sF, __progname, optind...) are not defined here: they stay the core's, and an import
of one is bound to the core's object as before (docs/ARCHITECTURE.md, "The system's libc.so").
"""
import struct
import sys


def elf_exports(path):
    """(name, type, version) of every defined dynamic symbol of a 32- or 64-bit little-endian ELF, through its sections."""
    d = open(path, "rb").read()
    is64 = d[4] == 2
    if is64:
        shoff = struct.unpack_from("<Q", d, 0x28)[0]
        shentsize, shnum = struct.unpack_from("<HH", d, 0x3a)
    else:
        shoff = struct.unpack_from("<I", d, 0x20)[0]
        shentsize, shnum = struct.unpack_from("<HH", d, 0x2e)
    secs = []
    for i in range(shnum):
        o = shoff + i * shentsize
        if is64:
            name, typ, flags, addr, off, size, link, info, align, entsize = struct.unpack_from("<IIQQQQIIQQ", d, o)
        else:
            name, typ, flags, addr, off, size, link, info, align, entsize = struct.unpack_from("<IIIIIIIIII", d, o)
        secs.append((typ, off, size, link, entsize))
    dynsym = next(s for s in secs if s[0] == 11)                 # SHT_DYNSYM
    strtab = secs[dynsym[3]]
    versym = next((s for s in secs if s[0] == 0x6fffffff), None)  # SHT_GNU_versym
    verdef = next((s for s in secs if s[0] == 0x6ffffffd), None)  # SHT_GNU_verdef

    def cstr(off):
        e = d.index(b"\0", strtab[1] + off)
        return d[strtab[1] + off:e].decode()

    versions = {}
    if verdef:
        o = verdef[1]
        while True:
            vd_version, vd_flags, vd_ndx, vd_cnt, vd_hash, vd_aux, vd_next = struct.unpack_from("<HHHHIII", d, o)
            vda_name = struct.unpack_from("<I", d, o + vd_aux)[0]
            versions[vd_ndx] = cstr(vda_name)
            if not vd_next:
                break
            o += vd_next
    out = []
    n = dynsym[2] // dynsym[4]
    for i in range(1, n):
        o = dynsym[1] + i * dynsym[4]
        if is64:
            st_name, st_info, st_other, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", d, o)
        else:
            st_name, st_value, st_size, st_info, st_other, st_shndx = struct.unpack_from("<IIIBBH", d, o)
        if st_shndx == 0:
            continue
        typ = {1: "OBJECT", 2: "FUNC"}.get(st_info & 15, "OTHER")
        ver = versions.get(struct.unpack_from("<H", d, versym[1] + i * 2)[0] & 0x7fff, "LIBC") if versym else "LIBC"
        out.append((cstr(st_name), typ, ver))
    return out


# One function's stub, `%(n)s` its name: a jump through its import's GOT entry.
STUB = {
    "x86_64": "    .globl %(n)s\n    .type %(n)s, @function\n    .p2align 3\n%(n)s:\n    jmpq *__megler_%(n)s@GOTPCREL(%%rip)\n    .size %(n)s, . - %(n)s\n",
    "arm64-v8a": "    .globl %(n)s\n    .type %(n)s, %%function\n    .p2align 2\n%(n)s:\n    adrp x16, :got:__megler_%(n)s\n"
                 "    ldr x16, [x16, :got_lo12:__megler_%(n)s]\n    br x16\n    .size %(n)s, . - %(n)s\n",
    # Thumb-2: r12 is the GOT entry's distance from the word below, the pc added (the word's own address less 4 bytes
    # from the add), the entry read and jumped to in the state its bit 0 says.
    "armeabi-v7a": "    .globl %(n)s\n    .type %(n)s, %%function\n    .p2align 2\n    .thumb_func\n%(n)s:\n    ldr r12, 1f\n"
                   "0:  add r12, pc\n    ldr r12, [r12]\n    bx r12\n    .p2align 2\n1:  .long __megler_%(n)s(GOT_PREL) - ((0b + 4) - 1b)\n"
                   "    .size %(n)s, . - %(n)s\n",
    # x86: ecx the GOT's address (the thunk's), then the entry.
    "x86": "    .globl %(n)s\n    .type %(n)s, @function\n    .p2align 3\n%(n)s:\n    calll __megler_pc_ecx\n"
           "    addl $_GLOBAL_OFFSET_TABLE_, %%ecx\n    jmpl *__megler_%(n)s@GOT(%%ecx)\n    .size %(n)s, . - %(n)s\n",
}

# Functions an app hooks inline where it finds them in libc.so's .symtab: the start of their stubs a pad of nops a hook may
# copy into its trampoline as it is, the jump through the GOT after it (run in place, its pc-relative operands with it), as
# the core's own hookable entries are (core/src/bionic/mg_bionic.c, make_hookable_exports). AppGuard (Ark ReCode's
# protection, libAppGuard.so) reads /system/lib/libc.so's section headers, looks for __openat and ___close (or __open and
# __close) among the FUNCs of its SYMTAB, and hooks them at libc's base from maps plus their value.
HOOKABLE = {"__openat", "___close"}
# bionic's own functions that Android 9's libc.so has in its .symtab and not among its exports (local, as `static` in C
# would make them): ___close, the system call close() makes (SYSCALLS.TXT's `int ___close:close(int) all`), and on the
# 64-bit ABIs __openat, open()'s and openat()'s (`int __openat:openat(int, const char*, int, mode_t) all`), which the
# 32-bit ABIs' libc.so exports. AppGuard's search for ___close in the SYMTAB has no end: with no such name it went on past
# the table, through the string table, and ended in strcmp with a pointer it made of those bytes (0.1.0.844's core under
# qemu). An INTERNAL name that the ABI's libc.so exports is its export.
INTERNAL = ["___close", "__openat"]
# Exports that are functions of tools/libc-calls.c rather than stubs: bionic 9's open.cpp and close.cpp, which make their
# system calls through __openat and ___close. tools/build-libc.sh compiles it and links it with libc.S.
CALLS = {"open", "open64", "__open_2", "openat", "openat64", "__openat_2", "creat", "creat64", "close"}
# What each goes on to: the core's function of the system call's own name (its GOT entry's import), so that no name an app
# could not find on Android -- dlsym("___close") is NULL there -- becomes the core's.
TARGET = {"___close": "close", "__openat": "openat"}
PAD = {
    "x86_64": "    .rept 32\n    nop\n    .endr\n",
    "arm64-v8a": "    .rept 8\n    nop\n    .endr\n",
    "armeabi-v7a": "    .rept 16\n    nop\n    .endr\n",
    "x86": "    .rept 32\n    nop\n    .endr\n",
}


def stub_text(abi, name, local=False):
    """`name`'s stub: STUB's, padded at its start where it is HOOKABLE, hidden where it is INTERNAL, on to its TARGET."""
    s = STUB[abi] % {"n": name}
    if name in TARGET:
        s = s.replace("__megler_%s" % name, "__megler_%s" % TARGET[name])
    if local:
        # (Global and hidden: tools/libc-calls.c calls it, and the linker makes a hidden symbol local in the library -- in
        # its .symtab, not among its exports -- as bionic's own build has it.)
        s = s.replace("    .globl %s\n" % name, "    .globl %s\n    .hidden %s\n" % (name, name))
    if name in HOOKABLE:
        label = "%s:\n" % name
        s = s.replace(label, label + PAD[abi], 1)
    return s


HEAD = {
    "x86_64": "    .text\n",
    "arm64-v8a": "    .text\n",
    "armeabi-v7a": "    .syntax unified\n    .thumb\n    .text\n",
    "x86": "    .text\n    .p2align 4\n    .hidden __megler_pc_ecx\n    .type __megler_pc_ecx, @function\n__megler_pc_ecx:\n"
           "    movl (%esp), %ecx\n    retl\n    .size __megler_pc_ecx, . - __megler_pc_ecx\n",
}


def main():
    abi, stub, out = sys.argv[1], sys.argv[2], sys.argv[3]
    exports = elf_exports(stub)
    funcs = sorted({n for n, t, v in exports if t == "FUNC"})
    by_version = {}
    for n, t, v in exports:
        if t == "FUNC":
            by_version.setdefault(v, set()).add(n)
    with open(out + "/libc.S", "w", newline="\n") as f:
        f.write("/* Made by tools/libc-so.py from the NDK's libc.so of API level 28 (%s): %d functions. */\n" % (abi, len(funcs)))
        f.write(HEAD[abi])
        for n in funcs:
            if n not in CALLS:
                f.write(stub_text(abi, n))
        for n in INTERNAL:
            if n not in funcs:
                f.write(stub_text(abi, n, local=True))
        # The code to the end of its last page: the linker pads an executable segment's last page with traps in the file,
        # which the loader, reading a segment's own bytes and zeroing the rest of its pages, would not have in memory.
        # Padded here, they are the segment's, and its pages in memory are the file's whole.
        f.write("    .p2align 12\n")
        f.write('    .section .note.GNU-stack, "", %progbits\n')
    order = ["LIBC", "LIBC_N", "LIBC_O", "LIBC_P", "LIBC_DEPRECATED"]
    order += sorted(v for v in by_version if v not in order)
    with open(out + "/libc.map", "w", newline="\n") as f:
        prev = None
        for v in order:
            names = sorted(by_version.get(v, ()))
            if not names and v != "LIBC":
                continue
            f.write("%s {\n  global:\n" % v)
            for n in names:
                f.write("    %s;\n" % n)
            if v == "LIBC":
                f.write("  local:\n    *;\n")
            f.write("}%s;\n" % (" " + prev if prev else ""))
            prev = v
    print("libc.so for %s: %d functions in %d versions (%s); %d data objects left to the core" % (
        abi, len(funcs), len([v for v in order if by_version.get(v)]), ", ".join(v for v in order if by_version.get(v)),
        len([1 for n, t, v in exports if t == "OBJECT"])))


main()
