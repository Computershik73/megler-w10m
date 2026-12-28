/*
 * The test program of the desktop builds (tools/build-desktop.sh tests): Megler.exe's half of the core, a main, and the
 * core's ELF beside it, megler-core.so, in which the tests are (core/tests). The arguments are mg_tests_main.c's.
 *
 * Compiled only into the desktop builds (MG_ELF_HOST).
 */
#if defined(MG_ELF_HOST)

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "mg_core_loader.h"

#if defined(MG_TESTS_SHELL)
/*
 * The shell's own drawing (core/tests/mg_gfx_windows.cpp, app/Megler/player/GfxHost.cpp), in this program where it was built with MEGLER_TESTS_SHELL=1: for the Java
 * apps of the tests as MG_TEST_DRAWN_BY asks -- shell: in memory, by Direct2D's software rasterizer; shell-gpu: on the graphics processor.
 * And its decoders and encoders (core/tests/mg_codec_windows.cpp, app/Megler/player/CodecHost.cpp: Windows' own), where MG_TEST_DECODED_BY=shell asks.
 * Its PDF files (core/tests/mg_pdf_windows.cpp, app/Megler/player/PdfHost.cpp: Windows' own too) come with the drawing.
 */
struct megler_codec_host;
const struct megler_codec_host *mg_codec_windows_host(void);
const struct megler_gfx_host *mg_pdf_windows_host(void);
struct megler_gfx_host;
const struct megler_gfx_host *mg_gfx_windows_host(void (*line)(const char *text, void *user), void *user, int way);
static void shell_line(const char *text, void *user)
{
    (void)user;
    printf("shell: %s\n", text);
}
static void drawn_by_shell(void)
{
    const char *by = getenv("MG_TEST_DRAWN_BY");
    void (*give)(const struct megler_gfx_host *) = (void (*)(const struct megler_gfx_host *))mg_core_sym("mg_tests_drawn_by");
    const char *decoded = getenv("MG_TEST_DECODED_BY");
    void (*decodes)(const struct megler_codec_host *) = (void (*)(const struct megler_codec_host *))mg_core_sym("mg_tests_decoded_by");
    void (*reads)(const struct megler_gfx_host *) = (void (*)(const struct megler_gfx_host *))mg_core_sym("mg_tests_pdf_by");
    if (by && give && (!strcmp(by, "shell") || !strcmp(by, "shell-gpu"))) give(mg_gfx_windows_host(shell_line, NULL, strcmp(by, "shell") ? 0 : 2));
    if (decoded && decodes && !strcmp(decoded, "shell")) decodes(mg_codec_windows_host());
    if (by && reads && (!strcmp(by, "shell") || !strcmp(by, "shell-gpu"))) reads(mg_pdf_windows_host());
}
#endif

int main(int argc, char **argv)
{
    char path[MAX_PATH + 32], err[2048];
    DWORD n = GetModuleFileNameA(NULL, path, MAX_PATH);
    char *slash;
    int (*entry)(int, char **);
    if (!n || n >= MAX_PATH) return 2;
    slash = strrchr(path, '\\');
    strcpy(slash ? slash + 1 : path, "megler-core.so");
    if (!mg_core_load(path, err, sizeof(err))) {
        fprintf(stderr, "mg_tests: %s\n", err);
        return 2;
    }
    entry = (int (*)(int, char **))mg_core_sym("mg_tests_main");
    if (!entry) {
        fprintf(stderr, "mg_tests: the core has no mg_tests_main (was it built with the tests?)\n");
        return 2;
    }
#if defined(MG_TESTS_SHELL)
    drawn_by_shell();
#endif
    return entry(argc, argv);
}

#endif /* MG_ELF_HOST */
