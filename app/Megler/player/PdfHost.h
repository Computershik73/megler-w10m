// PDF files for a Java app's android.graphics.pdf.PdfRenderer: the pdf_ functions of megler_gfx_host (core/include/megler.h) over Windows' own
// reader of them (Windows.Data.Pdf, in every Windows 10, a phone's too).
#pragma once

#include "megler.h"

namespace megler::app {

class PdfHost {
public:
    /// The four functions put into the host the core is given.
    static void add(megler_gfx_host& host);
};

} // namespace megler::app
