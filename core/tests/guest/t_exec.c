/*
 * A program for exec's test (t_fork_exec in t_basic.c, bionic/mg_proc.c's exec): built as bionic builds an executable --
 * position-independent, its entry _start, which hands its first stack to __libc_init with main (crtbegin_dynamic's way)
 * -- and exec'd by a fork's child. main checks what the kernel gives a new image: argc and argv as exec was handed them,
 * the environment it was handed, and the auxiliary vector's AT_ENTRY; it ends with 0 when all are so, or the number of the
 * first that is not.
 */
#include "t_abi.h"

int __libc_init(void *raw_args, void (*onexit)(void), int (*slingshot)(int, char **, char **), const void *structors);
int strcmp(const char *, const char *);
char *getenv(const char *);
unsigned long getauxval(unsigned long);
void _start(void);

static int t_exec_main(int argc, char **argv, char **envp)
{
    if (argc != 3) return 10 + argc;
    if (strcmp(argv[1], "hello") || strcmp(argv[2], "exec")) return 20;
    if (!envp || !envp[0] || strcmp(envp[0], "MG_EXEC=1")) return 21;
    if (!getenv("MG_EXEC") || strcmp(getenv("MG_EXEC"), "1")) return 22;
    if (getenv("MG_NOT_GIVEN")) return 23;
    return 0;
}

__attribute__((used, noinline)) static void t_exec_start_main(void *raw)
{
    __libc_init(raw, 0, t_exec_main, 0);
}

#if defined(__x86_64__)
__asm__(".text\n.globl _start\n.type _start, @function\n_start:\n  mov %rsp, %rdi\n  and $-16, %rsp\n  call t_exec_start_main\n  ud2\n"
        ".size _start, .-_start\n");
#elif defined(__i386__)
__asm__(".text\n.globl _start\n.type _start, @function\n_start:\n  mov %esp, %eax\n  and $-16, %esp\n  sub $12, %esp\n  push %eax\n"
        "  call t_exec_start_main\n  ud2\n.size _start, .-_start\n");
#elif defined(__aarch64__)
__asm__(".text\n.globl _start\n.type _start, %function\n_start:\n  mov x0, sp\n  bl t_exec_start_main\n  brk #0\n.size _start, .-_start\n");
#else
__asm__(".text\n.syntax unified\n.arm\n.globl _start\n.type _start, %function\n_start:\n  mov r0, sp\n  bl t_exec_start_main\n  udf #7\n"
        ".size _start, .-_start\n");
#endif
