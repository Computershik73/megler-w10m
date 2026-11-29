/* The ARM syscall and PLT call of a library whose instructions must stay as they are. */
extern int getpid(void);

/* Match DroidGuard's two ELF exports. The fixture has a name of its own. */
void Java_com_google_ccc_abuse_droidguard_DroidGuard_initNative(void) {}
void Java_com_google_ccc_abuse_droidguard_DroidGuard_closeNative(void) {}

__attribute__((naked)) int t_pristine_pid(void)
{
    __asm__("push {r7, lr}\n"
            "mov r7, #20\n"
            "svc #0\n"
            "pop {r7, pc}\n");
}

int t_pristine_libc_pid(void)
{
    return getpid();
}

/*
 * A thread-pointer read whose value is only the base of the load after it (arm/mg_patch.c, "at its use"): where the host
 * has hardware breakpoints the loader leaves it as it is with none on it, the read gives the host's register and the
 * load's fault is answered; elsewhere it is patched as in any other library. Either way the thread pointer's slot 0, the
 * thread pointer itself.
 */
__attribute__((naked)) void *t_pristine_tp_self(void)
{
    __asm__("mrc p15, 0, r0, c13, c0, 3\n"
            "ldr r0, [r0, #0]\n"
            "bx lr\n");
}

/*
 * Such a use as the host leaves it, without the read: r0 a processor's number (2), the load through it at +4 (ARM) or +2
 * (Thumb), which the tests record as a read's use (mg_patch_record_tp_at_use).
 */
__attribute__((naked)) void *t_pristine_tp_use(void)
{
    __asm__("mov r0, #2\n"
            "ldr r0, [r0, #0]\n"
            "bx lr\n");
}

__attribute__((naked, target("thumb"))) void *t_pristine_tp_use_thumb(void)
{
    __asm__("movs r0, #2\n"
            "ldr r0, [r0, #0]\n"
            "bx lr\n");
}
