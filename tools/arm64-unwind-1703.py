#!/usr/bin/env python3
"""Rewrites an ARM64 PE image's unwind data into what Windows 10 Mobile's ARM64 builds understand.

    python tools/arm64-unwind-1703.py FILE...

Windows 10 Mobile's ARM64 builds (15254 on the Lumia 950 and 950 XL, of 2017) unwind with the first ARM64 unwinder,
which knows neither of the two ways later compilers mark a function whose return address is signed (pointer
authentication, ARMv8.3): the packed form's CR == 2, which its RtlpUnwindFunctionCompact refuses (STATUS_UNSUCCESSFUL),
and the unwind code pac_sign_lr (0xFC), which its RtlpUnwindFunctionFull does not take. MSVC 14.44's static C runtime and
C++ library for ARM64 have both (_CxxThrowException, __C_specific_handler, the C++ frame handler, and about two hundred
more in Megler.exe, more in ANGLE's DLLs): no C++ exception thrown on such a Windows can be dispatched past the first of
them, so every one, caught or not, ends the process (C++/WinRT throws on every failed call).

The processors those Windows run on are ARMv8.0 (Snapdragon 808 and 810), where pacibsp and autibsp are hints, NOPs: no
address is signed, and each such function unwinds as if it had a nop where its pacibsp is. So:

- in every function's unwind codes (.xdata), pac_sign_lr becomes nop (0xE3): one code for one instruction, as before;
- every packed entry with CR == 2 is written out in full, as the codes the packed form stands for (the expansion of
  Microsoft's documented packed form, as llvm-readobj prints it), pacibsp's a nop, into a section of its own (.unw1703),
  and its .pdata entry made to point there. A single epilog at the function's end (E = 1), from the codes after set_fp.

Newer Windows unwind the result the same way on any ARM64 processor that has no pointer authentication or does not use
it for user code; on one that does, a signed return address would not be authenticated by the unwinder: the image's
code still signs and checks its own returns. Codes this rewriting does not know (save_any_reg, the reserved ones) and
packed entries it cannot expand (CR == 2 with homed parameters, or a fragment) stop it with an error and leave the file
as it was. A file with nothing to change is left untouched.
"""
import struct
import sys

PE_ARM64 = 0xAA64
NOP, END, END_C, SET_FP, PAC = 0xE3, 0xE4, 0xE5, 0xE1, 0xFC
SECTION = b".unw1703"


class Unsupported(Exception):
    pass


def code_length(b):
    """The length in bytes of the unwind code that starts with byte b, or None for a code this tool does not know."""
    if b < 0xC0:
        return 1  # alloc_s, save_r19r20_x, save_fplr, save_fplr_x
    if b < 0xDF:
        return 2  # alloc_m, save_regp(_x), save_reg(_x), save_lrpair, save_fregp(_x), save_freg(_x)
    if b == 0xE0:
        return 4  # alloc_l
    if b == 0xE2:
        return 2  # add_fp
    if b in (SET_FP, NOP, END, END_C, 0xE6, PAC) or 0xE8 <= b <= 0xEC:
        return 1  # set_fp, nop, end, end_c, save_next, pac_sign_lr; the custom stack cases
    return None


class Image:
    def __init__(self, data):
        self.data = bytearray(data)
        if self.data[:2] != b"MZ":
            raise Unsupported("not a PE image")
        pe = struct.unpack_from("<I", self.data, 0x3C)[0]
        if self.data[pe:pe + 4] != b"PE\0\0":
            raise Unsupported("not a PE image")
        machine, self.nsec, _, _, _, opt_size, _ = struct.unpack_from("<HHIIIHH", self.data, pe + 4)
        if machine != PE_ARM64:
            raise Unsupported("not an ARM64 image (machine 0x%04x)" % machine)
        self.nsec_at = pe + 6
        self.opt = pe + 24
        if struct.unpack_from("<H", self.data, self.opt)[0] != 0x20B:
            raise Unsupported("not a PE32+ image")
        self.sec_table = self.opt + opt_size
        self.sect_align, self.file_align = struct.unpack_from("<II", self.data, self.opt + 32)
        self.size_of_headers = struct.unpack_from("<I", self.data, self.opt + 60)[0]
        self.sections = []
        for i in range(self.nsec):
            at = self.sec_table + 40 * i
            name, vsize, va, rawsize, rawptr = struct.unpack_from("<8sIIII", self.data, at)
            self.sections.append((name.rstrip(b"\0"), vsize, va, rawsize, rawptr))
        self.pdata_rva, self.pdata_size = struct.unpack_from("<II", self.data, self.opt + 112 + 3 * 8)

    def off(self, rva):
        for name, vsize, va, rawsize, rawptr in self.sections:
            if va <= rva < va + max(vsize, rawsize):
                if rva - va >= rawsize:
                    raise Unsupported("RVA 0x%x is past the raw data of %s" % (rva, name.decode()))
                return rawptr + rva - va
        raise Unsupported("RVA 0x%x is in no section" % rva)

    def add_section(self, name, payload):
        """Appends a read-only data section holding payload; returns its RVA."""
        at = self.sec_table + 40 * self.nsec
        first_raw = min(s[4] for s in self.sections if s[4])
        if at + 40 > self.size_of_headers or at + 40 > first_raw:
            raise Unsupported("no room for another section header")
        if any(self.data[at:at + 40]):
            raise Unsupported("the space after the section table is not empty")
        last_va_end = max(va + max(vsize, rawsize) for _, vsize, va, rawsize, _ in self.sections)
        va = (last_va_end + self.sect_align - 1) // self.sect_align * self.sect_align
        raw_end = max(rawptr + rawsize for _, _, _, rawsize, rawptr in self.sections)
        if raw_end != len(self.data):
            raise Unsupported("the file has data after its last section (%d bytes)" % (len(self.data) - raw_end))
        rawptr = (raw_end + self.file_align - 1) // self.file_align * self.file_align
        rawsize = (len(payload) + self.file_align - 1) // self.file_align * self.file_align
        self.data.extend(b"\0" * (rawptr - len(self.data)))
        self.data.extend(payload)
        self.data.extend(b"\0" * (rawptr + rawsize - len(self.data)))
        # IMAGE_SCN_CNT_INITIALIZED_DATA | IMAGE_SCN_MEM_READ
        struct.pack_into("<8sIIIIIIHHI", self.data, at, name, len(payload), va, rawsize, rawptr, 0, 0, 0, 0, 0x40000040)
        self.nsec += 1
        struct.pack_into("<H", self.data, self.nsec_at, self.nsec)
        self.sections.append((name, len(payload), va, rawsize, rawptr))
        size_of_image = (va + len(payload) + self.sect_align - 1) // self.sect_align * self.sect_align
        struct.pack_into("<I", self.data, self.opt + 56, size_of_image)
        init = struct.unpack_from("<I", self.data, self.opt + 8)[0]
        struct.pack_into("<I", self.data, self.opt + 8, init + rawsize)
        return va

    def fix_checksum(self):
        at = self.opt + 64
        struct.pack_into("<I", self.data, at, 0)
        total = 0
        data = bytes(self.data) + b"\0" * (len(self.data) & 1)
        for (word,) in struct.iter_unpack("<H", data):
            total += word
            total = (total & 0xFFFF) + (total >> 16)
        total = (total & 0xFFFF) + (total >> 16)
        struct.pack_into("<I", self.data, at, (total + len(self.data)) & 0xFFFFFFFF)


def patch_codes(img, xdata_rva, where):
    """pac_sign_lr -> nop in the unwind codes of the .xdata record at xdata_rva; returns how many."""
    at = img.off(xdata_rva)
    w0 = struct.unpack_from("<I", img.data, at)[0]
    if (w0 >> 18) & 3:
        raise Unsupported("%s: .xdata version %d" % (where, (w0 >> 18) & 3))
    e = (w0 >> 21) & 1
    epilogs = (w0 >> 22) & 0x1F
    words = (w0 >> 27) & 0x1F
    head = 4
    if epilogs == 0 and words == 0:
        w1 = struct.unpack_from("<I", img.data, at + 4)[0]
        epilogs, words = w1 & 0xFFFF, (w1 >> 16) & 0xFF
        head = 8
    codes = at + head + (0 if e else 4 * epilogs)
    end = codes + 4 * words
    i, changed = codes, 0
    while i < end:
        b = img.data[i]
        n = code_length(b)
        if n is None:
            raise Unsupported("%s: unwind code 0x%02x at byte %d of its codes" % (where, b, i - codes))
        if b == PAC:
            img.data[i] = NOP
            changed += 1
        i += n
    return changed


def enc_alloc(n):
    if n % 16 or n <= 0:
        raise Unsupported("allocation of %d bytes" % n)
    x = n // 16
    if x < 32:
        return [x]
    if x < 2048:
        return [0xC0 | (x >> 8), x & 0xFF]
    return [0xE0, (x >> 16) & 0xFF, (x >> 8) & 0xFF, x & 0xFF]


def z8(off, bits, minus_one=False):
    if off % 8:
        raise Unsupported("offset %d" % off)
    z = off // 8 - (1 if minus_one else 0)
    if not 0 <= z < (1 << bits):
        raise Unsupported("offset %d out of range" % off)
    return z


def enc_reg_pair(base, reg, off, minus_one):  # save_regp (0xC8) / save_regp_x (0xCC): 4-bit register x19 + x
    x = reg - 19
    return [base | (x >> 2), ((x & 3) << 6) | z8(off, 6, minus_one)]


def enc_reg(reg, off):  # save_reg: 110100xx'xxzzzzzz
    x = reg - 19
    return [0xD0 | (x >> 2), ((x & 3) << 6) | z8(off, 6)]


def enc_reg_x(reg, size):  # save_reg_x: 1101010x'xxxzzzzz
    x = reg - 19
    return [0xD4 | (x >> 3), ((x & 7) << 5) | z8(size, 5, True)]


def enc_lrpair(reg, off):  # save_lrpair: 1101011x'xxzzzzzz, register x19 + 2x
    x = (reg - 19) // 2
    return [0xD6 | (x >> 2), ((x & 3) << 6) | z8(off, 6)]


def enc_freg(base, reg, off, minus_one=False):  # save_fregp 0xD8, save_fregp_x 0xDA, save_freg 0xDC: d8 + x
    x = reg - 8
    return [base | (x >> 2), ((x & 3) << 6) | z8(off, 6, minus_one)]


def expand_packed(w, where):
    """The unwind codes a packed .pdata word stands for (CR == 2's pacibsp as a nop), and the epilog's first code."""
    flag = w & 3
    regf, regi = (w >> 13) & 7, (w >> 16) & 0xF
    h, cr, frame = (w >> 20) & 1, (w >> 21) & 3, (w >> 23) & 0x1FF
    if flag != 1:
        raise Unsupported("%s: a packed fragment (flag %d)" % (where, flag))
    if h:
        raise Unsupported("%s: packed, CR %d, with homed parameters" % (where, cr))
    intsz = 8 * regi + (8 if cr == 1 else 0)
    fpsz = 8 * regf + (8 if regf else 0)
    savsz = (intsz + fpsz + 0xF) & ~0xF
    locsz = frame * 16 - savsz
    if locsz < 0:
        raise Unsupported("%s: packed frame smaller than its saved registers" % where)
    codes = []
    chained = cr in (2, 3)
    if chained:
        codes.append(SET_FP)  # mov x29, sp
        if locsz <= 512:
            codes.append(0x80 | z8(locsz, 6, True))  # save_fplr_x: stp x29, lr, [sp, #-locsz]!
        else:
            codes.append(0x40)  # save_fplr: stp x29, lr, [sp, #0]
    if locsz > 4080:
        codes += enc_alloc(locsz - 4080) + enc_alloc(4080)
    elif (not chained and locsz > 0) or locsz > 512:
        codes += enc_alloc(locsz)
    fregs = regf + 1 if regf else 0
    for i in range((fregs + 1) // 2 - 1, -1, -1):
        if i == (fregs + 1) // 2 - 1 and fregs % 2 == 1:
            codes += enc_freg(0xDC, 8 + 2 * i, intsz + 16 * i)  # str d, [sp, #off]
        elif i == 0 and regi == 0 and cr != 1:
            codes += enc_freg(0xDA, 8 + 2 * i, savsz, True)  # stp d, d, [sp, #-savsz]!
        else:
            codes += enc_freg(0xD8, 8 + 2 * i, intsz + 16 * i)  # stp d, d, [sp, #off]
    if cr == 1 and regi % 2 == 0:
        codes += enc_reg_x(30, savsz) if regi == 0 else enc_reg(30, intsz - 8)  # str lr
    for i in range((regi + 1) // 2 - 1, -1, -1):
        if i == (regi + 1) // 2 - 1 and regi % 2 == 1:
            if cr == 1:
                if i == 0:
                    raise Unsupported("%s: packed CR 1 with RegI 1" % where)
                codes += enc_lrpair(19 + 2 * i, 16 * i)  # stp xN, lr, [sp, #off]
            elif i == 0:
                codes += enc_reg_x(19, savsz)  # str x19, [sp, #-savsz]!
            else:
                codes += enc_reg(19 + 2 * i, 16 * i)  # str xN, [sp, #off]
        elif i == 0:
            if savsz <= 248:
                codes.append(0x20 | (savsz // 8))  # save_r19r20_x: stp x19, x20, [sp, #-savsz]!
            else:
                codes += enc_reg_pair(0xCC, 19, savsz, True)
        else:
            codes += enc_reg_pair(0xC8, 19 + 2 * i, 16 * i, False)  # stp xN, xN+1, [sp, #off]
    if cr == 2:
        codes.append(NOP)  # pacibsp: a NOP on the processors these Windows run on
    codes.append(END)
    return codes, (1 if chained else 0)


def rewrite(path):
    with open(path, "rb") as f:
        img = Image(f.read())
    if not img.pdata_size:
        return "no .pdata"
    pdata = img.off(img.pdata_rva)
    seen, codes_changed, expanded = set(), 0, []
    for n in range(img.pdata_size // 8):
        begin, unwind = struct.unpack_from("<II", img.data, pdata + 8 * n)
        where = "%s: function at RVA 0x%x" % (path, begin)
        flag = unwind & 3
        if flag == 0:
            if unwind not in seen:
                seen.add(unwind)
                codes_changed += patch_codes(img, unwind, where)
        elif flag in (1, 2) and (unwind >> 21) & 3 == 2:
            codes, epilog = expand_packed(unwind, where)
            expanded.append((n, (unwind >> 2) & 0x7FF, codes, epilog))
    if not codes_changed and not expanded:
        return "nothing to change"
    if expanded:
        blob = bytearray()
        offsets = []
        for n, length, codes, epilog in expanded:
            body = bytes(codes) + bytes([NOP]) * (-len(codes) % 4)
            words = len(body) // 4
            if words > 31 or epilog > 31:
                raise Unsupported("%s: %d code words" % (path, words))
            # FunctionLength (18 bits), version 0, X 0, E 1, epilog's first code, code words.
            offsets.append(len(blob))
            blob += struct.pack("<I", length | (1 << 21) | (epilog << 22) | (words << 27)) + body
        base = img.add_section(SECTION, bytes(blob))
        for (n, _, _, _), at in zip(expanded, offsets):
            struct.pack_into("<I", img.data, pdata + 8 * n + 4, base + at)
    img.fix_checksum()
    with open(path, "wb") as f:
        f.write(img.data)
    return "%d pac_sign_lr made nop, %d packed CR 2 entries written out in %s" % (codes_changed, len(expanded), SECTION.decode())


def main(paths):
    if not paths:
        print(__doc__.strip().splitlines()[0])
        return 2
    status = 0
    for path in paths:
        try:
            print("%s: %s" % (path, rewrite(path)))
        except Unsupported as e:
            print("%s: NOT rewritten: %s" % (path, e), file=sys.stderr)
            status = 1
    return status


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
