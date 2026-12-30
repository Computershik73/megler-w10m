/*
 * Code of every kind whose meaning is where it lies: the program counter read, literals, tables of branches, IT blocks, calls and returns, system calls and reads
 * of the thread pointer, in Thumb and in ARM. Each function makes a number of its argument and of what its instructions gave: the same from the file's code and
 * from a translation of it (core/src/arm/mg_shadow.c; mg_tests.c, test_shadow).
 */
 .syntax unified
 .text
 .macro FT name
 .balign 4
 .thumb
 .thumb_func
 .globl \name
 .type \name,%function
\name:
 .endm
 .macro FA name
 .balign 4
 .arm
 .globl \name
 .type \name,%function
\name:
 .endm
/* ---- Thumb: each gives a number in r0 made of what the instructions gave */
 FT sh_t_pcs
L_t_pcs:
 push {r4-r7, lr}
 mov r1, pc
 mov r2, pc
 subs r3, r2, r1
 adr r4, 1f
 adr.w r5, L_t_pcs
 subs r4, r4, r5
 adds r0, r3, r4
 movs r6, #0
 add r6, pc
 mov r7, pc
 subs r7, r7, r6
 adds r0, r0, r7, lsl #4
 mov r12, #0x1000
 add r12, pc
 mov r7, pc
 subs r7, r12, r7
 eors r0, r7
 ldr r6, 1f
 eors r0, r6
 ldr.w r6, 1f+4
 adds r0, r6
 ldrb.w r6, 1f+1
 adds r0, r0, r6, lsl #3
 ldrsb.w r6, 1f+3
 adds r0, r0, r6, lsl #5
 ldrh.w r6, 1f+2
 adds r0, r0, r6, lsl #7
 ldrsh.w r6, 1f+2
 eor r0, r0, r6, ror #9
 ldrd r6, r7, 1f
 adds r0, r0, r6
 eors r0, r0, r7
 pld [pc, #8]
 pop {r4-r7, pc}
 .balign 4
1: .word 0x89ABCDEF, 0x01234567
 FT sh_t_adds                          /* flags kept over the adds that stand for add rX, pc */
 movs r0, #0
 mov r3, #0x7fffffff
 adds r3, #1                        /* N and V set, Z and C clear */
 ldr r1, 2f
3: add r1, pc
 it mi
 orrmi r0, r0, #1
 it vs
 orrvs r0, r0, #2
 it cs
 orrcs r0, r0, #4
 it eq
 orreq r0, r0, #8
 ldr r2, [r1]
 adds r0, r2
 bx lr
 .balign 4
2: .word 4f - 3b - 4
4: .word 0x31415900
 FT sh_t_its                           /* IT blocks with what is special in them */
 push {r4, lr}
 movs r4, #0
5: cmp r4, #3
 ittet lt
 ldrlt r1, 6f
 addlt r0, r1
 addge r0, #0x11
 movlt r2, pc
 cmp r4, #1
 ite eq
 adreq r2, 6f
 ldrne r2, 6f+4
 cmp r4, #1
 it ne
 addne r0, r2
 adds r4, #1
 cmp r4, #6
 it lt
 blt 5b
 tst r0, #1
 itt ne
 movne r1, #7
 blne sh_t_leaf
 tst r0, #1
 it eq
 bleq sh_t_leaf
 cmp r0, #0
 itt ne
 addne r0, #1
 popne {r4, pc}
 movs r0, #99
 pop {r4, pc}
 .balign 4
6: .word 0x1111, 0x2222
 FT sh_t_leaf
L_t_leaf:
 add r0, r0, r0, lsl #3
 bx lr
 FT sh_t_tables
 push {r4, lr}
 mov r4, r0
 and r1, r4, #3
 tbb [pc, r1]
7: .byte (8f-7b)/2, (9f-7b)/2, (10f-7b)/2, (11f-7b)/2
8: movs r0, #1
 b 12f
9: movs r0, #20
 b 12f
10: mov r0, #300
 b 12f
11: movw r0, #4000
12: lsrs r1, r4, #2
 and r1, #1
 tbh [pc, r1, lsl #1]
13: .hword (14f-13b)/2, (15f-13b)/2
14: adds r0, #5
 pop {r4, pc}
15: adds r0, #77
 adr r2, 16f
 lsrs r1, r4, #3
 and r1, #1
 tbb [r2, r1]
17: nop
18: adds r0, #1
19: adds r0, #2
 pop {r4, pc}
 .balign 4
16: .byte (18b-17b)/2, (19b-17b)/2
 .balign 2
 FT sh_t_calls                         /* blx rX, blx lr, bl, blx to ARM, bx pc, add pc, mov pc */
 push {r4, r5, lr}
 mov r5, lr
 ldr r3, 20f
21: add r3, pc
 blx r3
 ldr r3, 22f
23: add r3, pc
 mov lr, r3
 blx lr
 bl sh_t_leaf
 blx sh_a_leaf
 bl sh_t_veneer
 movs r1, #4
 add pc, r1
 movs r0, #0
 movs r0, #0
 movs r0, #0
 movs r0, #0
24: adr r1, 25f
 adds r1, #1
 mov pc, r1
 movs r0, #0
 .balign 4
25: cbz r0, 26f
 cbnz r0, 27f
26: movs r0, #55
27: pop {r4, r5, pc}
 .balign 4
20: .word (L_t_leaf - 21b - 4) | 1
22: .word L_a_leaf - 23b - 4
 FT sh_t_veneer
 bx pc
 nop
 .arm
 add r0, r0, #3
 bx lr
 FT sh_t_vfp
 push {lr}
 vldr d0, 28f
 vldr s2, 29f
 cmp r0, #1
 ite eq
 vldreq d2, 28f+8
 vldrne d2, 28f
 vcvt.f64.f32 d3, s2
 vadd.f64 d0, d0, d2
 vmul.f64 d0, d0, d3
 vcvt.s32.f64 s0, d0
 vmov r0, s0
 pop {pc}
 .balign 8
28: .double 1234.5, 99.25
29: .float 3.5
 FT sh_t_svc                           /* getpid by svc, and one under a condition */
 push {r7, lr}
 movs r7, #20
 svc #0
 mov r1, r0
 cmp r1, #0
 it eq
 svceq #0
 it ne
 svcne #0
 subs r0, r0, r1
 pop {r7, pc}
 FT sh_t_junk                          /* metasec's: false svc behind jumps the thread never takes */
 push {r0, r1, r2, r3, r7}
 mov r0, pc
 mov r1, pc
 subs r2, r1, r0
 subs r3, r2, #2
 cmp r3, #0
 bgt.n 40f
 b.n 41f
41: movs r0, #3
 mov r2, pc
 adds r2, r2, r0
 bx r2
 push {r1}
 movs r1, #4
 muls r0, r1
 mov r1, pc
 adds r1, r1, r0
 mov pc, r1
 mov r0, pc
 svc 0
 pop {r0, r1, r2, r3, r7}
 pop {r7, pc}
 bx lr
 pop {r1}
 b.n 42f
40: movs r0, #4
 mov r1, pc
 adds r1, r1, r0
 bx r1
 push {r1}
 svc 0
42: pop {r0, r1, r2}
 pop {r3, r7}
 adds r0, #42
 bx lr
 FT sh_t_lr                            /* the return address a callee sees */
 push {r4, lr}
 bl sh_t_seelr
30: adr r1, 30b
 adds r1, #1
 subs r4, r0, r1
 adr r3, L_t_seelr
 adds r3, #1
 blx r3
31: adr r1, 31b+2
 subs r0, r0, r1
 adds r0, r4
 pop {r4, pc}
 .balign 4
 FT sh_t_seelr
L_t_seelr:
 mov r0, lr
 bx lr
 FT sh_t_keeps                         /* every register and flag over a call through a register and each kind of return, but for the ones that say where */
 push {r4-r11, lr}
 sub sp, #8
 movs r1, #0
 mov r9, r1
 mov r10, r1
 str r0, [sp]
41: ldr r0, [sp]
 adr.w r3, L_t_ways
 add.w r3, r3, r10, lsl #4
 adds r3, #1
 add.w r1, r0, #17
 add.w r2, r1, r0, lsl #3
 eor.w r4, r2, #0x5a00
 add.w r5, r4, r1
 mvn.w r6, r5
 add.w r7, r6, r2, lsl #7
 eor.w r8, r7, r4
 add.w r11, r8, #3
 eor.w r12, r11, r5, ror #5
 cmp r0, #12
 blx r3
 bl L_t_sum
 mov r12, r3
 cmp r0, #5
 blx r12
 sub.w r12, r12, r3
 bl L_t_sum
 add.w r10, r10, #1
 cmp.w r10, #8
 blt 41b
 mov r0, r9
 add sp, #8
 pop {r4-r11, pc}
 .balign 4
 FT sh_t_sum                           /* what all of them are now, into r9 (called by its own label: by its name it is the PLT's, which takes r12) */
 .thumb_func
L_t_sum:
 push {r3, lr}
 mrs lr, apsr
 and.w lr, lr, #0xf0000000
 add.w r9, lr, r9, ror #1
 adr.w lr, L_t_ways
 sub.w r3, r3, lr
 eor.w r9, r9, r0
 add.w r9, r1, r9, ror #3
 eor.w r9, r2, r9, ror #5
 add.w r9, r3, r9, ror #7
 eor.w r9, r4, r9, ror #3
 add.w r9, r5, r9, ror #5
 eor.w r9, r6, r9, ror #7
 add.w r9, r7, r9, ror #3
 eor.w r9, r8, r9, ror #5
 add.w r9, r11, r9, ror #7
 eor.w r9, r12, r9, ror #3
 pop {r3, pc}
 .balign 16
L_t_ways:
 bx lr
 .balign 16
 push {lr}
 pop {pc}
 .balign 16
 push {r4, lr}
 mov.w r4, #1
 pop {r4, pc}
 .balign 16
 push.w {r8, lr}
 mov.w r8, #5
 pop.w {r8, pc}
 .balign 16
 push.w {r4, r8, r11, lr}
 mov.w r11, #7
 pop.w {r4, r8, r11, pc}
 .balign 16
 push {r5, lr}
 it eq
 popeq {r5, pc}
 it ne
 popne {r5, pc}
 .balign 16
 it ge
 bxge lr
 bx lr
 .balign 16
 str.w lr, [sp, #-4]!
 ldr.w pc, [sp], #4
 .balign 16
 FT sh_t_tp
 mrc p15, 0, r1, c13, c0, 3
 push {r9}
 mrc p15, 0, r9, c13, c0, 3
 subs r0, r1, r9
 it eq
 mrceq p15, 0, r0, c13, c0, 3
 pop {r9}
 bx lr
 FT sh_t_wide                          /* branches of 32 bits, forward and back over a page */
 push {lr}
 cmp r0, #5
 bgt.w sh_t_far
33: adds r0, #1
 beq.w sh_t_far
 pop {pc}
 .space 4200
 FT sh_t_far
 subs r0, #5
 bl sh_t_leaf
 cmp r0, #100
 blt.w 33b
 b.w 33b
 .balign 4096
 .space 4096-6
 .thumb
 .thumb_func
 .globl t_split
 .type t_split,%function
t_split:                            /* an instruction of 32 bits across the end of a page */
 adds r0, #1
 nop
 add.w r0, r0, #0x12000
 add.w r0, r0, #0x34
 bx lr
/* ---- ARM */
 FA sh_a_leaf
L_a_leaf:
 add r0, r0, r0, lsl #1
 bx lr
 FA sh_a_pcs
L_a_pcs:
 push {r4-r8, lr}
 mov r1, pc
 mov r2, pc
 sub r3, r2, r1
 adr r4, 34f
 adr r5, L_a_pcs
 sub r4, r4, r5
 add r0, r3, r4
 ldr r6, 35f
36: add r6, pc, r6
 ldr r6, [r6]
 eor r0, r0, r6
 ldr r6, 35f+4
37: ldr r6, [pc, r6]
 add r0, r0, r6
 ldr r6, 35f+8
38: add r6, r6, pc
 ldrb r6, [r6]
 add r0, r0, r6, lsl #4
 ldrh r6, 34f+2
 eor r0, r0, r6, lsl #3
 ldrsh r6, 34f+2
 add r0, r0, r6
 ldrsb r6, 34f+3
 eor r0, r0, r6, ror #5
 ldrb r6, 34f+2
 add r0, r0, r6, lsl #9
 ldrd r6, r7, 34f
 eor r0, r0, r6
 add r0, r0, r7
 sub r6, pc, #0x7f00
 mov r7, pc
 sub r6, r7, r6
 add r0, r0, r6
 rsb r6, r1, pc
 sub r6, r6, #0
 add r0, r0, r6
 subs r6, pc, r1
 addhi r0, r0, #0x1000
 orr r6, pc, #3
 and r6, r6, #7
 add r0, r0, r6
 mov r6, #2
 add r6, pc, r6, lsl #3
 mov r7, pc
 sub r6, r6, r7
 add r0, r0, r6, lsl #12
 cmp r1, pc
 addlo r0, r0, #0x100000
 pop {r4-r8, pc}
34: .word 0x9ABCDEF0, 0x13572468
35: .word 34b - 36b - 8, 34b + 4 - 37b - 8, 34b + 1 - 38b - 8
 FA sh_a_conds
 push {r4, lr}
 cmp r0, #10
 ldrlo r1, 39f
 ldrhs r1, 39f+4
 add r0, r0, r1
 tst r0, #1
 blne sh_a_leaf
 bleq sh_t_leaf_a
 mov lr, pc
 b sh_a_leaf
 cmp r0, #0
 adrne r1, L_a_leaf
 blxne r1
 movne lr, r1
 blxne lr
 cmp r0, #0
 popne {r4, pc}
 mov r0, #7
 pop {r4, pc}
39: .word 0x10001, 0x20002
 FA sh_t_leaf_a
 push {lr}
 blx sh_t_leaf
 pop {pc}
 FA sh_a_tables
 and r1, r0, #3
 ldr pc, [pc, r1, lsl #2]
 nop
50: .word 51f, 52f, 53f, 54f
51: mov r0, #1
 b 55f
52: mov r0, #2
 b 55f
53: mov r0, #3
 b 55f
54: mov r0, #4
55: sub r1, r0, #1
 add pc, pc, r1, lsl #2
 nop
 b 56f
 b 57f
 b 58f
 b 59f
56: add r0, r0, #100
57: add r0, r0, #200
58: add r0, r0, #300
59: add r0, r0, #400
 cmp r0, #500
 addlt pc, pc, #0
 mov r0, r0, lsl #1
 add r0, r0, #1
 ldr pc, 60f
 nop
60: .word L_a_end
 FA sh_a_end
L_a_end:
 bx lr
 FA sh_a_vfp
 vldr d0, 61f
 vldr s2, 62f
 cmp r0, #1
 vldreq d2, 61f+8
 vldrne d2, 61f
 vcvt.f64.f32 d3, s2
 vadd.f64 d0, d0, d2
 vmul.f64 d0, d0, d3
 vcvt.s32.f64 s0, d0
 vmov r0, s0
 bx lr
 .balign 8
61: .double 1234.5, 99.25
62: .float 3.5
 FA sh_a_svc
 push {r7, lr}
 mov r7, #20
 svc #0
 mov r1, r0
 cmp r1, #0
 svceq #0
 svcne #0
 sub r0, r0, r1
 pop {r7, pc}
 FA sh_a_keeps
 push {r4-r11, lr}
 sub sp, sp, #8
 mov r9, #0
 mov r10, #0
 str r0, [sp]
42: ldr r0, [sp]
 adr r3, L_a_ways
 add r3, r3, r10, lsl #5
 add r1, r0, #17
 add r2, r1, r0, lsl #3
 eor r4, r2, #0x5a00
 add r5, r4, r1
 mvn r6, r5
 add r7, r6, r2, lsl #7
 eor r8, r7, r4
 add r11, r8, #3
 eor r12, r11, r5, ror #5
 cmp r0, #12
 blx r3
 bl L_a_sum
 mov r12, r3
 cmp r0, #5
 blxgt r12
 blxle r12
 sub r12, r12, r3
 bl L_a_sum
 add r10, r10, #1
 cmp r10, #7
 blt 42b
 mov r0, r9
 add sp, sp, #8
 pop {r4-r11, pc}
 FA sh_a_sum
L_a_sum:
 push {r3, lr}
 mrs lr, cpsr
 and lr, lr, #0xf0000000
 add r9, lr, r9, ror #1
 adr lr, L_a_ways
 sub r3, r3, lr
 eor r9, r9, r0
 add r9, r1, r9, ror #3
 eor r9, r2, r9, ror #5
 add r9, r3, r9, ror #7
 eor r9, r4, r9, ror #3
 add r9, r5, r9, ror #5
 eor r9, r6, r9, ror #7
 add r9, r7, r9, ror #3
 eor r9, r8, r9, ror #5
 add r9, r11, r9, ror #7
 eor r9, r12, r9, ror #3
 pop {r3, pc}
 .balign 32
L_a_ways:
 bx lr
 .balign 32
 mov pc, lr
 .balign 32
 push {lr}
 pop {pc}
 .balign 32
 push {r4, r12, lr}
 mov r4, #1
 mov r12, #2
 pop {r4, r12, pc}
 .balign 32
 push {r5, lr}
 popeq {r5, pc}
 popne {r5, pc}
 .balign 32
 bxge lr
 bxlt lr
 .balign 32
 push {r4, lr}
 pop {r4, lr}
 bx lr
 .balign 32
 FA sh_a_jumps
 push {r4-r11, lr}
 sub sp, sp, #8
 str r0, [sp]
 mov r9, #0
 mov r10, #0
 and r1, r0, #3
 add r2, r1, r0, lsl #3
 eor r4, r2, #0x5a00
 add r5, r4, r1
 mvn r6, r5
 add r7, r6, r2, lsl #7
 eor r8, r7, r4
 add r11, r8, #3
 eor r12, r11, r5, ror #5
 cmp r0, #12
 adr r3, 70f
 mov r4, #4
 add pc, r3, r4                        /* a state machine's: an offset out of a table */
70: mov r9, #1
 bl L_a_sum
 adr r3, L_a_jt
 ldr pc, [r3, r1, lsl #2]
 mov r9, #2
72: add r10, r10, #1
73: add r10, r10, #1
74: add r10, r10, #1
75: bl L_a_sum
 add r3, r3, #16
 ldr pc, [r3], #4                      /* the register moved on, as an interpreter's */
 mov r9, #3
76: bl L_a_sum
 ldr pc, [r3, #4]!
 mov r9, #4
77: bl L_a_sum
 ldr pc, [r3, #-4]
 mov r9, #5
78: bl L_a_sum
 adr r3, 79f
 add pc, r3, r1, lsl #3
 mov r9, #6
79: add r10, r10, #16
 nop
 add r10, r10, #16
 nop
 add r10, r10, #16
 nop
 bl L_a_sum
 adr r3, 80f+4
 sub pc, r3, #4
 mov r9, #7
80: bl L_a_sum
 adr r3, 81f+3
 bic pc, r3, #3
 mov r9, #8
81: bl L_a_sum
 adr r3, 82f+8
 mov r4, #8
 rsb pc, r4, r3
 mov r9, #9
82: bl L_a_sum
 adr r3, 83f
 mov r12, r3, lsr #2
 mov pc, r12, lsl #2
 mov r9, #10
83: mov r12, #5
 bl L_a_sum
 cmp r1, #2
 ldrls pc, [pc, r1, lsl #2]            /* a table beside the code, under a condition, either way */
 b 87f
 .word 84f, 85f, 86f
84: add r10, r10, #256
85: add r10, r10, #256
86: add r10, r10, #256
87: bl L_a_sum
 cmp r1, #1
 addle pc, pc, r1, lsl #2
 b 88f
 add r10, r10, #0x1000
 add r10, r10, #0x2000
88: bl L_a_sum
 add pc, pc, #0
 mov r9, #11
 bl L_a_sum
 adr r0, L_a_jt+28                     /* the low registers that the instruction names itself */
 ldr pc, [r0, r1, lsl #2]
 mov r9, #12
89: ldr r0, [sp]
 bl L_a_sum
 adr r1, L_a_jt+52
 mov r0, #2
 ldr pc, [r1, -r0, lsl #2]!
 mov r9, #13
71: adr r0, L_a_jt
 sub r1, r1, r0
 bl L_a_sum0
 adr r3, L_a_jt+48                     /* a call by hand, of Thumb code */
 mov lr, pc
 ldr pc, [r3]
 bl L_a_sum0
 add r0, r9, r10
 add sp, sp, #8
 pop {r4-r11, pc}
L_a_sum0:                              /* (r0, an address before, a number again) */
 mov r0, #3
 b L_a_sum
L_a_jt: .word 72b, 73b, 74b, 75b, 76b, 78b, 77b, 89b, 89b, 89b, 89b, 71b, L_t_ways+1, 0
 FA sh_a_bad
 push {r4-r11, lr}
 mov r0, #0
 mov r1, #3
 mov r2, #0x22
 mov r3, #0x33
 mov r4, #0x44
 mov r5, #0x55
 mov r6, #0x66
 mov r7, #0x77
 mov r8, #0x88
 mov r9, #0x99
 mov r10, #0xaa
 mov r11, sp
 mov r12, #0xcc
 cmp r1, #3
 ldreq pc, [r0, r1, lsl #2]
 pop {r4-r11, pc}
 FA sh_a_value                        /* a number that the test writes over, asked for through a register from beside it */
L_a_value:
 mov r0, #1
 bx lr
 FT sh_t_value
L_t_value:
 movs r0, #1
 bx lr
 FA sh_a_asks
 push {r4, lr}
 adr r3, L_a_value
 blx r3
 mov r4, r0
 adr r3, L_a_value
 blx r3
 add r0, r0, r4, lsl #4
 pop {r4, pc}
 FA sh_a_tp
 mrc p15, 0, r1, c13, c0, 3
 push {r9, lr}
 mrc p15, 0, r9, c13, c0, 3
 subs r0, r1, r9
 mrceq p15, 0, r0, c13, c0, 3
 pop {r9, pc}
 FA sh_a_lr
 push {r4, lr}
 bl sh_a_seelr
63: adr r1, 63b
 sub r4, r0, r1
 adr r3, L_a_seelr
 blx r3
64: adr r1, 64b
 sub r0, r0, r1
 add r0, r0, r4
 pop {r4, pc}
 FA sh_a_seelr
L_a_seelr:
 mov r0, lr
 mov pc, lr
 FA sh_a_swp
 sub sp, sp, #8
 str r0, [sp]
 mov r1, #77
 cmp r1, #77
 swpeq r2, r1, [sp]
 ldr r3, [sp]
 add r0, r2, r3, lsl #4
 add sp, sp, #8
 bx lr
/* ---- jumps to what one instruction gave, which wrote it to the pc: every register and flag over each (r3, which says where, as it lies in the library) */
 FT sh_t_jumps
 push {r4-r11, lr}
 sub sp, #8
 str r0, [sp]
 mov.w r9, #0
 mov.w r10, #0
 and r1, r0, #3
 add.w r2, r1, r0, lsl #3
 eor.w r4, r2, #0x5a00
 add.w r5, r4, r1
 mvn.w r6, r5
 add.w r7, r6, r2, lsl #7
 eor.w r8, r7, r4
 add.w r11, r8, #3
 eor.w r12, r11, r5, ror #5
 adr.w r3, L_t_jt
 cmp r0, #12
 mov.w r4, #4
 add pc, r4
 mov.w r9, #1
 nop
 bl L_t_sum
 adr.w r3, 90f
 mov pc, r3                            /* (Thumb code still, the lowest bit clear) */
 mov.w r9, #2
90: bl L_t_sum
 adr.w r3, 91f
 add.w r3, r3, #1
 mov pc, r3
 mov.w r9, #3
91: bl L_t_sum
 adr.w r3, L_t_jt
 ldr.w pc, [r3, r1, lsl #2]
 mov.w r9, #4
92: add.w r10, r10, #1
93: add.w r10, r10, #1
94: add.w r10, r10, #1
95: bl L_t_sum
 add.w r3, r3, #16
 ldr.w pc, [r3], #4                    /* the register moved on, as an interpreter's */
 mov.w r9, #5
96: bl L_t_sum
 ldr.w pc, [r3, #4]!
 mov.w r9, #6
97: bl L_t_sum
 ldr pc, [r3, #-4]
 mov.w r9, #7
98: bl L_t_sum
 ldr.w pc, [r3, #4]
 mov.w r9, #8
99: bl L_t_sum
 adr.w r3, L_t_jb
 tbb [r3, r1]
100: mov.w r9, #9
101: add.w r10, r10, #16
102: add.w r10, r10, #16
103: add.w r10, r10, #16
104: bl L_t_sum
 adr.w r3, L_t_jh
 tbh [r3, r1, lsl #1]
105: mov.w r9, #10
106: add.w r10, r10, #64
107: add.w r10, r10, #64
108: add.w r10, r10, #64
109: bl L_t_sum
 adr.w r3, L_t_jb+4
 cmp r1, #2
 it ls
 tbbls [r3, r1]                        /* under a condition, either way */
110: b.n 114f
111: add.w r10, r10, #256
112: add.w r10, r10, #256
113: add.w r10, r10, #256
114: bl L_t_sum
 adr.w r3, L_t_jt+32
 cmp r1, #1
 it ne
 ldrne.w pc, [r3, r1, lsl #2]
 add.w r10, r10, #1024
115: bl L_t_sum
 adr.w r0, L_t_jt+48                   /* the low registers that the instruction names itself */
 ldr.w pc, [r0, r1, lsl #2]
 mov.w r9, #11
116: ldr r0, [sp]
 bl L_t_sum
 adr.w r1, L_t_jt+64
 mov.w r0, #1
 ldr.w pc, [r1, r0, lsl #2]
 mov.w r9, #12
117: and r1, r0, #3
 bl L_t_sum
 adr.w r3, L_t_jt+72                   /* a call by hand, of ARM code */
 adr.w lr, 118f
 add.w lr, lr, #1
 ldr.w pc, [r3]
118: bl L_t_sum
 add.w r0, r9, r10
 add sp, #8
 pop {r4-r11, pc}
 .balign 4
L_t_jt: .word 92b+1, 93b+1, 94b+1, 95b+1, 96b+1, 98b+1, 97b+1, 99b+1, 115b+1, 115b+1, 115b+1, 115b+1, 116b+1, 116b+1, 116b+1, 116b+1, 0, 117b+1, L_a_ways
L_t_jb: .byte (101b-100b)/2, (102b-100b)/2, (103b-100b)/2, (104b-100b)/2, (111b-110b)/2, (112b-110b)/2, (113b-110b)/2, 0
L_t_jh: .hword (106b-105b)/2, (107b-105b)/2, (108b-105b)/2, (109b-105b)/2
 .balign 4
/* A jump through a table that is not there: what the fault is told with is the library's (mg_tests.c, shadow_told). r11 is sp. */
 .macro BADREGS
 mov.w r0, #0
 mov.w r1, #3
 mov.w r2, #0x22
 mov.w r3, #0x33
 mov.w r4, #0x44
 mov.w r5, #0x55
 mov.w r6, #0x66
 mov.w r7, #0x77
 mov.w r8, #0x88
 mov.w r9, #0x99
 mov.w r10, #0xaa
 mov r11, sp
 mov.w r12, #0xcc
 cmp r1, #3
 .endm
 FT sh_t_bad
 push {r4-r11, lr}
 BADREGS
 ldr.w pc, [r0, r1, lsl #2]
 pop {r4-r11, pc}
 FT sh_t_bad_tbb
 push {r4-r11, lr}
 BADREGS
 it eq
 tbbeq [r0, r1]
 pop {r4-r11, pc}
 FT sh_t_bad_index
 push {r4-r11, lr}
 BADREGS
 tbh [r1, r0, lsl #1]
 pop {r4-r11, pc}
/* ---- from another page, by calls that are led to the blocks of sh_a_value and sh_t_value once */
 .balign 4096
 FA sh_a_links
 push {r4, lr}
 bl L_a_value
 mov r4, r0
 bl L_a_value
 add r0, r0, r4, lsl #4
 pop {r4, pc}
 FT sh_t_links
 push {r4, lr}
 bl L_t_value
 mov r4, r0
 bl L_t_value
 add r0, r0, r4, lsl #4
 pop {r4, pc}
