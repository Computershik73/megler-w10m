// The test program's way to the shell's PDF files: the pdf_ functions of megler_gfx_host as app/Megler/player/PdfHost.cpp implements them over
// Windows.Data.Pdf, for mg_tests --pdf-windows (mg_tests_main.c), which has this PC's Windows show a small file of the tests' own.
//
// Only tools/build-tests.sh win builds this file, with PdfHost.cpp itself; the shell's log it writes to is stood in for by mg_storage_windows.cpp.
#include "pch.h"

#include "player/PdfHost.h"

extern "C" {

const megler_gfx_host* mg_pdf_windows_host(void) {
    static megler_gfx_host host;
    megler::app::PdfHost::add(host);
    return &host;
}

} // extern "C"
