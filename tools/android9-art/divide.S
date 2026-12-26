/*
 * A division by the processor's own instruction, where it has one.
 *
 * ART is compiled for every ARMv7 there is, and a Tegra 3 (a Surface RT) has no UDIV and SDIV: each division in it is a call
 * of __aeabi_uidiv, some forty instructions, and a hash table divides at every look. It was a twelfth of what an app's
 * repeated compile executes. The linker has those calls come here (--wrap, tools/android9-art.sh), and go on to the
 * compiler's own only on a processor without them (megler_divides, divides.cc). The quotients and remainders are the same.
 */
    .syntax unified
    .arch   armv7-a
    .arch_extension idiv
    .thumb
    .text

    .macro  DIVISION name
    .p2align 2
    .globl  __wrap_\name
    .hidden __wrap_\name
    .type   __wrap_\name, %function
    .thumb_func
__wrap_\name:
    .fnstart
    ldr     r3, 3f
1:  add     r3, pc
    ldrb    r3, [r3]
    cbz     r3, 2f
    .endm

    .macro  WITHOUT name
2:  b.w     __real_\name
    .p2align 2
3:  .word   megler_divides - (1b + 4)
    .fnend
    .size   __wrap_\name, . - __wrap_\name
    .endm

DIVISION __aeabi_uidiv
    udiv    r0, r0, r1
    bx      lr
WITHOUT __aeabi_uidiv

DIVISION __aeabi_idiv
    sdiv    r0, r0, r1
    bx      lr
WITHOUT __aeabi_idiv

DIVISION __aeabi_uidivmod
    udiv    r2, r0, r1
    mls     r1, r2, r1, r0
    mov     r0, r2
    bx      lr
WITHOUT __aeabi_uidivmod

DIVISION __aeabi_idivmod
    sdiv    r2, r0, r1
    mls     r1, r2, r1, r0
    mov     r0, r2
    bx      lr
WITHOUT __aeabi_idivmod
