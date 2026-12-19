@ What the core needs on iOS that C cannot say (docs/ABI.md).
@
@ Linked into the program like any other object: unlike core/src/arm/mg_stubs.S
@ these are not copied anywhere at run time, so they need no executable memory
@ of their own and are covered by the program's signature.

    .syntax unified
    .text
    .thumb

@ u64 mg_call_aligned(void *fn, void *arg)
@
@ fn(arg) on a stack aligned to 8 bytes, whatever it was. Android code and the
@ core (compiled to AAPCS) take it that sp is a multiple of 8 at every call;
@ iOS keeps it to a multiple of 4 only, so wherever iOS calls into the core --
@ a thread's start, a signal handler, the shell -- the stack is set right
@ first. Without it a 64-bit argument passed through `...` is read from the
@ wrong word (va_arg aligns the address it reads, the caller aligned its
@ offset from sp), and Android code storing NEON registers with an alignment
@ hint faults.
    .globl _mg_call_aligned
    .p2align 2
    .thumb_func _mg_call_aligned
_mg_call_aligned:
    push    {r4, r5, r7, lr}
    add     r7, sp, #8
    mov     r4, sp
    bic     r5, r4, #7
    mov     sp, r5
    mov     r5, r0
    mov     r0, r1
    blx     r5
    mov     sp, r4
    pop     {r4, r5, r7, pc}

@ Entries to the core's functions for Android code.
@
@ Android's procedure call standard says a function keeps r9 as it found it;
@ iOS's says any function may change it. Android code that keeps a value in
@ r9 across a call into the core -- which calls iOS -- would find it gone. So
@ every address of a host function that Android code is given (an import, a
@ JNIEnv's table, OpenSL ES's interfaces, eglGetProcAddress) is one of these
@ stubs instead (mg_host_entry, mg_host_darwin.c). A stub says which
@ function it stands for (its index in mg_thunk_table) and goes to
@ mg_thunk_common, which saves r9 and the return address on a small stack of
@ the thread's own, calls the function with every argument -- registers and
@ stack -- untouched, and restores both on the way back.
@
@ That stack lives just below the guest thread pointer (ld/mg_tls.c): the word
@ at tp - 4 says where it is filled to. The guest thread pointer is in a
@ thread-specific slot of iOS's whose offset from the TSD base
@ (TPIDRURO & ~3) is mg_thunk_tsd_off. A thread with no guest thread pointer
@ is not running Android code: the call is passed on as it is.

    .globl _mg_thunk_common
    .p2align 2
    .thumb_func _mg_thunk_common
_mg_thunk_common:                       @ ip: the stub's index
    push    {r4, r5}
    movw    r4, :lower16:(_mg_thunk_table - (Ltc0 + 4))
    movt    r4, :upper16:(_mg_thunk_table - (Ltc0 + 4))
Ltc0:
    add     r4, pc
    ldr.w   ip, [r4, ip, lsl #2]        @ the host function
    ldr     r5, [r4, #-4]               @ mg_thunk_tsd_off, the word before the table
    cbz     r5, Lplain                  @ 0: the host has not found where the TSD is (no guest code runs then)
    ldr     r4, [r4, #-8]               @ mg_thunk_tp_reg: which register holds the TSD base
    cmp     r4, #2
    ite     eq
    mrceq   p15, 0, r4, c13, c0, 2
    mrcne   p15, 0, r4, c13, c0, 3
    bic     r4, r4, #3
    ldr     r4, [r4, r5]                @ the guest thread pointer
    cbz     r4, Lplain
    ldr     r5, [r4, #-4]               @ how far the saved pairs reach
    stmia   r5!, {r9, lr}
    str     r5, [r4, #-4]
    pop     {r4, r5}
    blx     ip
    @ The result is in r0 and r1; r2, r3 and ip are free.
    movw    r3, :lower16:(_mg_thunk_tsd_off - (Ltc1 + 4))
    movt    r3, :upper16:(_mg_thunk_tsd_off - (Ltc1 + 4))
Ltc1:
    add     r3, pc
    ldr     r2, [r3, #-4]               @ mg_thunk_tp_reg
    ldr     r3, [r3]
    cmp     r2, #2
    ite     eq
    mrceq   p15, 0, r2, c13, c0, 2
    mrcne   p15, 0, r2, c13, c0, 3
    bic     r2, r2, #3
    ldr     r2, [r2, r3]
    ldr     r3, [r2, #-4]
    ldmdb   r3!, {r9, lr}
    str     r3, [r2, #-4]
    bx      lr
Lplain:
    pop     {r4, r5}
    bx      ip

@ The stubs: 8 bytes each, the n-th at mg_thunk_stubs + 8 * n.
    .globl _mg_thunk_stubs
    .p2align 2
_mg_thunk_stubs:
    .set    Lidx, 0
    .rept   8192
    movw    ip, #Lidx
    b.w     _mg_thunk_common
    .set    Lidx, Lidx + 1
    .endr
    .globl _mg_thunk_stubs_end
_mg_thunk_stubs_end:

    .data
    .p2align 2
    .globl _mg_thunk_tp_reg
_mg_thunk_tp_reg:
    .long   3
    .globl _mg_thunk_tsd_off
_mg_thunk_tsd_off:
    .long   0
    .globl _mg_thunk_table
_mg_thunk_table:
    .space  4 * 8192
