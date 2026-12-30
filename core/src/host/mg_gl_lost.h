/*
 * A function of OpenGL ES called by a thread that has no context current.
 *
 * Android's libGLESv2 does nothing then and gives 0, "call to OpenGL ES API with no current context" once in its log. BlackBerry 10's looks for what was meant by what has been made of EGL so far
 * (libEGL.so.1, eglFaultHandler), and calls what it has found: where that is nothing, a null pointer. Telegram 13.4 ended so in its start on a Passport, by a call of its native code on the main thread.
 */
#ifndef MG_GL_LOST_H
#define MG_GL_LOST_H

#include "../mg_base.h"
#include <string.h>

/* Whether a fault at address 0 was such a call: `regs` the thread's, r0 to pc, `module` the name of the file its lr is in, `insn` the instruction lr stands behind, `blx <register>` of one that holds 0. */
static inline bool mg_gl_lost_call(const mg_addr *regs, const char *module, u16 insn)
{
    const unsigned of = insn >> 3 & 15;
    return regs[15] == 0 && (regs[14] & 1) && module && !strncmp(module, "libEGL.so", 9) && (insn & 0xff87u) == 0x4780u && of < 13 && regs[of] == 0;
}

#endif
